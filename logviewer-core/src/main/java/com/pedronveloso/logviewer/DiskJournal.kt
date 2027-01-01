package com.pedronveloso.logviewer

import android.content.Context
import android.util.Log
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.CRC32

/** Two bounded segments per session. A checksum and length discard an interrupted last record. */
internal interface Journal {
  fun write(entry: LogEntry)

  fun read(sessionId: String): List<LogEntry>

  fun sessions(): List<LogSession>

  fun clear(sessionId: String)
}

/**
 * Keeps one handle to the current segment open. Each record reaches the operating system in a
 * single write, so it survives the death of the process; [syncPolicy] only decides when the data is
 * also forced to storage, which protects against power loss rather than crashes.
 */
internal class DiskJournal(
  context: Context,
  private val currentId: String,
  private val syncPolicy: JournalSyncPolicy = JournalSyncPolicy.ERRORS,
  private val sync: (RandomAccessFile) -> Unit = { it.fd.sync() },
) : Journal, Closeable {
  private var output: RandomAccessFile? = null
  private var outputLength = 0L
  private val directory = File(context.noBackupFilesDir, "pnv-logviewer")

  init {
    check(directory.isDirectory || directory.mkdirs()) { "Could not create log directory" }
    check(file(currentId, 0).exists() || file(currentId, 0).createNewFile()) {
      "Could not create log file"
    }
    prune()
  }

  @Synchronized
  override fun write(entry: LogEntry) {
    val payload = encode(entry)
    check(payload.size <= MAX_RECORD_BYTES) { "Log entry exceeds the disk record limit" }
    val record = ByteBuffer.allocate(HEADER_BYTES + payload.size)
    record.putInt(payload.size)
    record.putInt(CRC32().apply { update(payload) }.value.toInt())
    record.put(payload)
    try {
      var segment = openCurrent()
      if (outputLength + record.capacity() > SEGMENT_BYTES) {
        closeOutput()
        file(currentId, 1).delete()
        check(file(currentId, 0).renameTo(file(currentId, 1))) { "Could not rotate log file" }
        segment = openCurrent()
      }
      segment.write(record.array())
      outputLength += record.capacity()
      if (shouldSync(entry)) sync(segment)
    } catch (failure: Exception) {
      // A stale handle must not be reused; the next write reopens the file.
      closeOutput()
      throw failure
    }
  }

  private fun shouldSync(entry: LogEntry): Boolean =
    when (syncPolicy) {
      JournalSyncPolicy.EVERY_ENTRY -> true
      JournalSyncPolicy.ERRORS -> entry.priority >= Log.ERROR
      JournalSyncPolicy.NEVER -> false
    }

  private fun openCurrent(): RandomAccessFile =
    output
      ?: RandomAccessFile(file(currentId, 0), "rw").also {
        // Drop a torn tail, or new records would sit behind it where readers stop.
        val valid = scan(it).second
        if (valid < it.length()) it.setLength(valid)
        it.seek(valid)
        outputLength = valid
        output = it
      }

  private fun closeOutput() {
    runCatching { output?.close() }
    output = null
    outputLength = 0L
  }

  @Synchronized override fun close() = closeOutput()

  @Synchronized
  override fun read(sessionId: String): List<LogEntry> =
    if (VALID_ID.matches(sessionId))
      listOf(file(sessionId, 1), file(sessionId, 0)).flatMap { readFile(it, sessionId) }
    else emptyList()

  override fun sessions(): List<LogSession> {
    val ids =
      directory
        .listFiles()
        .orEmpty()
        .mapNotNull { SESSION_FILE.matchEntire(it.name)?.groupValues?.get(1) }
        .distinct()
        .sortedDescending()
    return ids.mapNotNull { id ->
      id.substringBefore('-').toLongOrNull()?.let { LogSession(id, it, id == currentId) }
    }
  }

  @Synchronized
  override fun clear(sessionId: String) {
    require(VALID_ID.matches(sessionId)) { "Invalid session ID" }
    if (sessionId == currentId) closeOutput()
    listOf(file(sessionId, 0), file(sessionId, 1)).forEach {
      check(!it.exists() || it.delete()) { "Could not delete log file" }
    }
  }

  private fun prune() {
    sessions().drop(MAX_SESSIONS).forEach { clear(it.id) }
  }

  private fun file(id: String, segment: Int) = File(directory, "s-$id.$segment")

  private fun readFile(file: File, sessionId: String): List<LogEntry> {
    if (!file.isFile) return emptyList()
    return RandomAccessFile(file, "r").use { scan(it, sessionId).first }
  }

  /** Reads records from the start; returns them and the length of the valid prefix. */
  private fun scan(
    input: RandomAccessFile,
    sessionId: String = currentId,
  ): Pair<List<LogEntry>, Long> {
    val entries = ArrayList<LogEntry>()
    var valid = 0L
    input.seek(0)
    while (input.filePointer + HEADER_BYTES <= input.length()) {
      val size = input.readInt()
      val checksum = input.readInt()
      if (size !in 1..MAX_RECORD_BYTES || input.filePointer + size > input.length()) break
      val payload = ByteArray(size)
      input.readFully(payload)
      if (CRC32().apply { update(payload) }.value.toInt() != checksum) break
      val decoded = runCatching { decode(payload, sessionId) }.getOrNull() ?: break
      entries.add(decoded)
      valid = input.filePointer
    }
    return entries to valid
  }

  private fun decode(payload: ByteArray, sessionId: String): LogEntry {
    val parts = String(payload, StandardCharsets.UTF_8).split('\t')
    require(parts.size == 5 || parts.size == 6)
    fun field(value: String) = String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8)
    val tag = field(parts[3]).ifBlank { null }
    return LogEntry(
      parts[0].toLong(),
      sessionId,
      parts[1].toLong(),
      parts[2].toInt(),
      tag,
      field(parts[4]),
      parts.getOrNull(5)?.let(::field)?.ifBlank { null },
    )
  }

  companion object {
    internal fun encodedRecordSize(entry: LogEntry): Int {
      fun fieldSize(value: String): Int =
        ((value.toByteArray(StandardCharsets.UTF_8).size + 2) / 3) * 4
      return HEADER_BYTES +
        entry.id.toString().length +
        entry.timestampMillis.toString().length +
        entry.priority.toString().length +
        fieldSize(entry.tag.orEmpty()) +
        fieldSize(entry.message) +
        fieldSize(entry.throwableStackTrace.orEmpty()) +
        5 // tab separators
    }

    private fun encode(entry: LogEntry): ByteArray {
      val encoder = Base64.getEncoder()
      fun field(value: String) = encoder.encodeToString(value.toByteArray(StandardCharsets.UTF_8))
      return listOf(
          entry.id,
          entry.timestampMillis,
          entry.priority,
          field(entry.tag.orEmpty()),
          field(entry.message),
          field(entry.throwableStackTrace.orEmpty()),
        )
        .joinToString("\t")
        .toByteArray(StandardCharsets.UTF_8)
    }

    private val VALID_ID = Regex("\\d{13}-[0-9a-f]{8}")
    private val SESSION_FILE = Regex("s-(\\d{13}-[0-9a-f]{8})\\.[01]")
    private const val HEADER_BYTES = 8
    private const val MAX_RECORD_BYTES = 128 * 1024
    private const val SEGMENT_BYTES = 1024 * 1024
    private const val MAX_SESSIONS = 3
  }
}
