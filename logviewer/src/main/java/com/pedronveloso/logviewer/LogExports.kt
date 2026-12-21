package com.pedronveloso.logviewer

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal const val LOG_EXPORT_MIME_TYPE = "text/plain"

internal fun logExportName(): String = "logs-${System.currentTimeMillis()}.txt"

internal fun logExportDirectory(context: Context): File =
  File(context.cacheDir, "pnv-logviewer-exports")

internal suspend fun prepareLogExportFile(context: Context, entries: List<LogEntry>): File =
  withContext(Dispatchers.IO) { writeLogExportFile(context, entries) }

internal suspend fun prepareLogExport(context: Context, entries: List<LogEntry>): LogExport =
  withContext(Dispatchers.IO) {
    val file = writeLogExportFile(context, entries)
    LogExport(
      file,
      FileProvider.getUriForFile(context, "${context.packageName}.pnvlogviewer.fileprovider", file),
    )
  }

private fun writeLogExportFile(context: Context, entries: List<LogEntry>): File {
  val text = formatLogEntries(entries)
  return exportFile(context, logExportName()) { it.write(text.toByteArray(Charsets.UTF_8)) }
}

internal fun shareLogs(context: Context, text: String) {
  val file = exportFile(context, logExportName()) { it.write(text.toByteArray()) }
  launchShare(
    context,
    file,
    LOG_EXPORT_MIME_TYPE,
    "logs",
    context.getString(R.string.pnv_share_logs_chooser),
  )
}

/**
 * Writes an export into the FileProvider's cache folder, dropping exports older than a day. The
 * same folder serves logs, exit traces and exit details.
 */
internal fun exportFile(context: Context, name: String, write: (OutputStream) -> Unit): File {
  val directory = logExportDirectory(context)
  check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) {
    context.getString(R.string.pnv_error_prepare_export)
  }
  val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
  directory.listFiles()?.filter { it.lastModified() < cutoff }?.forEach(File::delete)
  val file =
    File.createTempFile(
      name.substringBeforeLast('.') + "-",
      "." + name.substringAfterLast('.'),
      directory,
    )
  try {
    file.outputStream().use(write)
    return file
  } catch (failure: Throwable) {
    file.delete()
    throw failure
  }
}

internal fun launchShare(
  context: Context,
  file: File,
  mimeType: String,
  label: String,
  chooserTitle: String,
) {
  val uri =
    FileProvider.getUriForFile(context, "${context.packageName}.pnvlogviewer.fileprovider", file)
  val intent =
    Intent(Intent.ACTION_SEND).apply {
      type = mimeType
      putExtra(Intent.EXTRA_STREAM, uri)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      clipData = ClipData.newRawUri(label, uri)
    }
  context.startActivity(Intent.createChooser(intent, chooserTitle))
}

/** A tombstone is binary protobuf, so it goes out as a file to read on a computer. */
internal suspend fun shareExitTrace(
  context: Context,
  history: ProcessExitHistory,
  exit: ProcessExit,
) {
  val tombstone = exit.traceKind == TraceKind.Tombstone
  val file =
    withContext(Dispatchers.IO) {
      val trace =
        checkNotNull(history.openTrace(exit)) {
          context.getString(R.string.pnv_error_trace_unavailable)
        }
      trace.use { input ->
        exportFile(
          context,
          exit.exportFileName(
            if (tombstone) "tombstone" else "anr",
            if (tombstone) "pb" else "txt",
          ),
        ) {
          input.copyTo(it)
        }
      }
    }
  currentCoroutineContext().ensureActive()
  launchShare(
    context,
    file,
    if (tombstone) "application/octet-stream" else "text/plain",
    "trace",
    context.getString(R.string.pnv_share_trace_chooser),
  )
}

internal suspend fun shareExitDetails(
  context: Context,
  history: ProcessExitHistory,
  exit: ProcessExit,
  sessionLogsSource: LogSource? = null,
) {
  val file =
    withContext(Dispatchers.IO) {
      // An ANR dump is text and reads well after the fields; a tombstone stays a separate file.
      val trace =
        if (exit.traceKind == TraceKind.AnrDump) {
          history.openTrace(exit)?.use { it.readBytes().decodeToString() }
        } else {
          null
        }
      val logs = sessionLogsSource?.let { source ->
        val sessionId =
          checkNotNull(exit.sessionId) { context.getString(R.string.pnv_error_no_linked_session) }
        formatLogEntries(source.entries(sessionId)).ifEmpty {
          context.getString(R.string.pnv_no_retained_logs)
        }
      }
      exportFile(context, exit.exportFileName("exit", "txt")) {
        it.write(exit.detailsText(context.resources, trace, logs).toByteArray())
      }
    }
  currentCoroutineContext().ensureActive()
  launchShare(
    context,
    file,
    "text/plain",
    "exit",
    context.getString(R.string.pnv_share_exit_chooser),
  )
}

internal val ProcessExit.key: String
  get() = "$timestampMillis:$pid"
