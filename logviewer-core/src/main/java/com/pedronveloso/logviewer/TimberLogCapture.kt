package com.pedronveloso.logviewer

import android.content.Context
import android.util.Log
import com.pedronveloso.logviewer.core.R
import java.io.PrintWriter
import java.io.StringWriter
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * How often persisted log entries are forced to storage with `fsync`. Every entry is always handed
 * to the operating system before Timber returns, so entries survive the app process crashing or
 * being killed under any policy. Forcing them to storage only matters if the device loses power or
 * the kernel crashes, and costs milliseconds per call on many devices.
 */
public enum class JournalSyncPolicy {
  /** Force every entry to storage. Safest and slowest. */
  EVERY_ENTRY,
  /**
   * Force entries at Error priority and above, which are the ones most likely to precede a crash.
   */
  ERRORS,
  /** Never force entries to storage; rely on the operating system to flush them. */
  NEVER,
}

/**
 * Opt-in Timber capture, made with [Builder]. Call [install] once from the host Application. With
 * persistence enabled, construction starts one background journal initialization, even before
 * [install]. Startup emissions are buffered until disk storage is ready. Later emissions are
 * written to disk before Timber returns, which adds some latency on the calling thread; see
 * [JournalSyncPolicy] for how often the data is also forced to storage.
 */
public class TimberLogCapture
internal constructor(
  context: Context,
  private val capacity: Int,
  private val persistAcrossCrashes: Boolean,
  private val redact: ((String) -> String)?,
  private val clock: () -> Long,
  private val ioDispatcher: CoroutineDispatcher,
  private val maxPendingBytes: Int,
  redactionOption: RedactionOption = RedactionOption.NOT_SPECIFIED,
  private val createJournal: suspend (Context, String) -> Journal,
) : LogSource {
  /** Internal convenience constructor for capture tests. Host apps use [Builder]. */
  internal constructor(
    context: Context,
    capacity: Int = DEFAULT_CAPACITY,
    persistAcrossCrashes: Boolean = false,
    redact: ((String) -> String)? = null,
    clock: () -> Long = System::currentTimeMillis,
  ) : this(
    context,
    capacity,
    persistAcrossCrashes,
    redact,
    clock,
    Dispatchers.IO,
    MAX_PENDING_BYTES,
    createJournal = { appContext, id -> DiskJournal(appContext, id) },
  ) {
    processExits = ProcessExitHistory.Builder(context).redact(redact).build()
  }

  /** The app's exit history, shown on the Status tab; null when [Builder.processExits] is off. */
  public var processExits: ProcessExitHistory? = null
    private set

  /** Non-null reactive warning summary, empty when process-exit tracking is disabled. */
  public val warnings: StateFlow<LogWarnings> by lazy {
    processExits?.warnings ?: MutableStateFlow(NoLogWarnings).asStateFlow()
  }

  // Set once by the builder, before the capture can be installed.
  private var minimumPriority = Log.VERBOSE

  // Only the public builder opts in to writing process summaries.
  internal var linkExitsToSessions = false
  internal var summaryWriter: (Context, ByteArray) -> Unit = ::writeStateSummary
  private var exitNote: String? = null

  /**
   * A short note Android keeps with this process's exit record, such as the feature in use, so a
   * later crash or memory-limit kill says what the app was doing. It is redacted, cut to fit
   * Android's 128-byte limit next to the session ID, and needs [Builder.linkExitsToSessions]. Saved
   * notes retain the writer's redaction policy; reading history does not redact them again. Android
   * throttles these writes, so set it when the state changes, not on every frame. Keep personal
   * data out of it.
   */
  public fun setExitNote(note: String?) {
    val redactedNote = note?.let(::safeRedact)
    val planted =
      synchronized(lock) {
        exitNote = redactedNote
        this.planted
      }
    if (planted) writeExitTag()
  }

  private fun safeRedact(value: String): String = runCatching {
    redact?.invoke(value) ?: value
  }
    .getOrDefault("<redaction failed>")

  private fun writeExitTag() {
    if (!linkExitsToSessions) return
    val note = synchronized(lock) { exitNote }
    // A nicety: a throttled or unsupported write must not read as a capture failure on Status.
    runCatching { summaryWriter(appContext, encodeStateSummary(sessionId, note)) }
  }

  /**
   * Configures a capture. Every option has a default, so `Builder(context).build()` is a valid,
   * memory-only capture with process exit tracking on.
   */
  public class Builder(context: Context) {
    private val context = context.applicationContext
    private var capacity = DEFAULT_CAPACITY
    private var persistAcrossCrashes = false
    private var redact: ((String) -> String)? = null
    private var redactionOption = RedactionOption.NOT_SPECIFIED
    private var clock: () -> Long = System::currentTimeMillis
    private var processExitsEnabled = true
    private var configureProcessExits: ProcessExitHistory.Builder.() -> Unit = {}
    private var linkExitsToSessions = true
    private var minimumPriority = Log.VERBOSE
    private var journalSync = JournalSyncPolicy.ERRORS

    /** How many entries the current session keeps in memory. */
    public fun capacity(capacity: Int): Builder = apply {
      require(capacity > 0) { "capacity must be positive" }
      this.capacity = capacity
    }

    /**
     * Drops entries below this priority, one of the `android.util.Log` constants, before they are
     * redacted or stored. Defaults to [Log.VERBOSE], which keeps everything. Release builds that
     * capture for end-user reports usually want [Log.INFO].
     */
    public fun minimumPriority(priority: Int): Builder = apply {
      require(priority in Log.VERBOSE..Log.ASSERT) { "priority must be a Log priority" }
      minimumPriority = priority
    }

    /** Also writes each session to disk, so the one that crashed can be read after a relaunch. */
    public fun persistAcrossCrashes(enabled: Boolean): Builder = apply {
      persistAcrossCrashes = enabled
    }

    /**
     * When persisted entries are also forced to storage. Defaults to [JournalSyncPolicy.ERRORS].
     * Has no effect unless [persistAcrossCrashes] is on.
     */
    public fun journalSync(policy: JournalSyncPolicy): Builder = apply { journalSync = policy }

    /**
     * Applied to captured messages, tags and exception traces before storage, and to exit
     * descriptions and foreign summaries. App notes are redacted once, when written. Platform
     * process-exit traces (ANR dumps and tombstones) are raw, including in shared details.
     */
    public fun redact(redact: ((String) -> String)?): Builder = apply {
      this.redact = redact
      redactionOption = RedactionOption.NOT_SPECIFIED
    }

    /**
     * Leaves captured text unchanged. [RedactionOption.NO_REDACTION] explicitly opts out and
     * suppresses the Status redaction warning; [RedactionOption.NOT_SPECIFIED] keeps the warning.
     * Replaces any previous callback. The last call to either [redact] overload wins.
     */
    public fun redact(option: RedactionOption): Builder = apply {
      redact = null
      redactionOption = option
    }

    internal fun clock(clock: () -> Long): Builder = apply { this.clock = clock }

    /**
     * Reads the exits Android recorded for the app and shows them on the Status tab, warning about
     * the reasons in [ProcessExitHistory.Builder.alertOn]. On by default; it only queries the
     * system. Disabling this also disables session linking, regardless of builder-call order.
     * [configure] runs after the capture's redactor is applied, so it can replace it.
     */
    public fun processExits(
      enabled: Boolean = true,
      configure: ProcessExitHistory.Builder.() -> Unit = {},
    ): Builder = apply {
      processExitsEnabled = enabled
      configureProcessExits = configure
    }

    /**
     * Tags the process with this capture's session ID through `setProcessStateSummary`, so an exit
     * opens the logs of the session that died. On by default. Turn it off if the app writes its own
     * process state summary, which Android keeps only one of; the Status tab shows its text or hex
     * through the history redactor. Only effective when process exits are enabled.
     */
    public fun linkExitsToSessions(enabled: Boolean = true): Builder = apply {
      linkExitsToSessions = enabled
    }

    public fun build(): TimberLogCapture =
      TimberLogCapture(
          context,
          capacity,
          persistAcrossCrashes,
          redact,
          clock,
          Dispatchers.IO,
          MAX_PENDING_BYTES,
          redactionOption = redactionOption,
        ) { appContext, id ->
          DiskJournal(appContext, id, journalSync)
        }
        .also { capture ->
          capture.minimumPriority = minimumPriority
          if (processExitsEnabled) {
            capture.processExits =
              ProcessExitHistory.Builder(context)
                .redact(redact)
                .apply(configureProcessExits)
                .build()
            capture.linkExitsToSessions = linkExitsToSessions
          }
        }
  }

  init {
    require(capacity > 0) { "capacity must be positive" }
    require(maxPendingBytes > 0) { "maxPendingBytes must be positive" }
  }

  private val appContext = context.applicationContext
  private val lock = Any()
  private val startedAt = clock()
  private val sessionId =
    String.format(Locale.US, "%013d", startedAt) + "-" + UUID.randomUUID().toString().take(8)
  private val memory = ArrayDeque<LogEntry>(capacity)
  private val pending = ArrayDeque<PendingEntry>()
  private var pendingBytes = 0
  private var nextId = 0L
  private var planted = false
  private var journal: Journal? = null
  private var diskWritable = true
  private val initialization = CompletableDeferred<Unit>()
  private val revision = MutableStateFlow(0L)
  override val changes: Flow<Unit> = revision.map {}
  private val mutableCapabilities =
    MutableStateFlow(
      LogCapabilities(
        true,
        persistAcrossCrashes,
        true,
        redact != null,
        isLibraryCapture = true,
        redactionOption = redactionOption,
      ),
    )
  override val capabilities: StateFlow<LogCapabilities> = mutableCapabilities.asStateFlow()
  private val mutableHealth = MutableStateFlow(LogHealth(installed = false))
  override val health: StateFlow<LogHealth> = mutableHealth.asStateFlow()

  private val tree =
    object : Timber.DebugTree() {
      override fun isLoggable(tag: String?, priority: Int): Boolean = priority >= minimumPriority

      override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        append(priority, tag, message, t)
      }
    }

  init {
    if (persistAcrossCrashes) {
      CoroutineScope(SupervisorJob() + ioDispatcher).launch { initializeJournal() }
    } else {
      initialization.complete(Unit)
    }
  }

  /** Plant only this tree; unrelated Timber trees remain the host app's responsibility. */
  public fun install() {
    val newlyPlanted =
      synchronized(lock) {
        if (planted) return@synchronized false
        Timber.plant(tree)
        planted = true
        mutableHealth.value = mutableHealth.value.copy(installed = true)
        true
      }
    if (newlyPlanted) writeExitTag()
  }

  public fun uninstall(): Unit =
    synchronized(lock) {
      if (planted) {
        Timber.uproot(tree)
        planted = false
        mutableHealth.value = mutableHealth.value.copy(installed = false)
      }
    }

  override suspend fun sessions(): List<LogSession> {
    initialization.await()
    return withContext(ioDispatcher) {
      synchronized(lock) {
        val current = LogSession(sessionId, startedAt, true)
        val diskSessions = runCatching {
          journal?.sessions().orEmpty()
        }
          .getOrElse {
            mutableHealth.value =
              mutableHealth.value.copy(
                readError = it.message ?: appContext.getString(R.string.pnv_error_list_sessions),
              )
            emptyList()
          }
        listOf(current) + diskSessions.filterNot { it.id == sessionId }
      }
    }
  }

  override suspend fun entries(sessionId: String): List<LogEntry> {
    initialization.await()
    return withContext(ioDispatcher) {
      synchronized(lock) {
        val diskEntries = runCatching {
          journal?.read(sessionId).orEmpty()
        }
          .getOrElse {
            mutableHealth.value =
              mutableHealth.value.copy(
                readError = it.message ?: appContext.getString(R.string.pnv_error_read_logs),
              )
            emptyList()
          }
        if (sessionId != this@TimberLogCapture.sessionId) diskEntries
        else (diskEntries + memory).associateBy(LogEntry::id).values.sortedBy(LogEntry::id)
      }
    }
  }

  override suspend fun clear(sessionId: String) {
    initialization.await()
    withContext(ioDispatcher) {
      synchronized(lock) {
        if (sessionId == this@TimberLogCapture.sessionId) memory.clear()
        runCatching { journal?.clear(sessionId) }
          .onFailure {
            mutableHealth.value =
              mutableHealth.value.copy(
                writeError = it.message ?: appContext.getString(R.string.pnv_error_clear_logs),
              )
          }
        revision.value += 1
      }
    }
  }

  private suspend fun initializeJournal() {
    val initialized =
      try {
        createJournal(appContext, sessionId)
      } catch (failure: Exception) {
        synchronized(lock) {
          pending.clear()
          pendingBytes = 0
          mutableHealth.value =
            mutableHealth.value.copy(
              writeError = failure.message ?: appContext.getString(R.string.pnv_error_prepare_logs),
            )
          initialization.complete(Unit)
        }
        return
      }
    synchronized(lock) { journal = initialized }
    while (true) {
      val next =
        synchronized(lock) {
          if (pending.isEmpty()) {
            initialization.complete(Unit)
            null
          } else {
            pending.removeFirst().also { pendingBytes -= it.bytes }
          }
        } ?: return
      try {
        initialized.write(next.entry)
      } catch (failure: Exception) {
        synchronized(lock) {
          pending.clear()
          pendingBytes = 0
          diskWritable = false
          mutableHealth.value =
            mutableHealth.value.copy(
              writeError = failure.message ?: appContext.getString(R.string.pnv_error_write_logs),
            )
          initialization.complete(Unit)
        }
        return
      }
      synchronized(lock) {
        mutableHealth.value =
          mutableHealth.value.copy(lastDiskWriteMillis = next.entry.timestampMillis)
      }
    }
  }

  private fun append(priority: Int, tag: String?, message: String, throwable: Throwable?) {
    fun safeRedact(value: String): String = runCatching {
      (redact?.invoke(value) ?: value)
    }
      .getOrDefault("<redaction failed>")
    fun truncate(value: String): String =
      if (value.length > MAX_MESSAGE_CHARS) value.take(MAX_MESSAGE_CHARS) + "\n<truncated>"
      else value
    val stackTrace = throwable?.let {
      StringWriter(256).also { writer -> it.printStackTrace(PrintWriter(writer)) }.toString()
    }
    val hasExactSuffix =
      stackTrace != null &&
        message.length > stackTrace.length &&
        message[message.length - stackTrace.length - 1] == '\n' &&
        message.regionMatches(message.length - stackTrace.length, stackTrace, 0, stackTrace.length)
    val plainMessage =
      when {
        message == stackTrace -> ""
        hasExactSuffix -> message.substring(0, message.length - stackTrace.length - 1)
        else -> message
      }
    val entryMessage = truncate(safeRedact(plainMessage))
    val entryTag = tag?.let(::safeRedact)?.take(MAX_TAG_CHARS)
    val entryStackTrace = stackTrace?.let(::safeRedact)?.trimEnd()?.let(::truncate)
    synchronized(lock) {
      val entry =
        LogEntry(nextId++, sessionId, clock(), priority, entryTag, entryMessage, entryStackTrace)
      if (memory.size == capacity) memory.removeFirst()
      memory.addLast(entry)
      val activeJournal = journal
      if (activeJournal != null && initialization.isCompleted && diskWritable) {
        runCatching { activeJournal.write(entry) }
          .onSuccess {
            mutableHealth.value =
              mutableHealth.value.copy(lastDiskWriteMillis = entry.timestampMillis)
          }
          .onFailure {
            diskWritable = false
            mutableHealth.value =
              mutableHealth.value.copy(
                writeError = it.message ?: appContext.getString(R.string.pnv_error_write_logs),
              )
          }
      } else if (persistAcrossCrashes && !initialization.isCompleted) {
        val bytes = DiskJournal.encodedRecordSize(entry)
        pending.addLast(PendingEntry(entry, bytes))
        pendingBytes += bytes
        var discarded = false
        while (pendingBytes > maxPendingBytes) {
          pendingBytes -= pending.removeFirst().bytes
          discarded = true
        }
        if (discarded) {
          mutableHealth.value = mutableHealth.value.copy(startupEntriesDropped = true)
        }
      }
      revision.value += 1
    }
  }

  private companion object {
    const val DEFAULT_CAPACITY = 1000
    const val MAX_PENDING_BYTES = 2 * 1024 * 1024
    const val MAX_MESSAGE_CHARS = 12_000
    const val MAX_TAG_CHARS = 256
  }

  private data class PendingEntry(val entry: LogEntry, val bytes: Int)
}
