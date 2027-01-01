package com.pedronveloso.logviewer

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import com.pedronveloso.logviewer.core.R
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A UTF-8 text export of log entries. [file] is app-private cache storage; copy it if it must
 * outlive cache eviction. Exports older than a day are removed on the next export. [uri] is a
 * FileProvider content URI; grant read access when passing it to another app. Caller-provided log
 * content is exported as supplied.
 */
public class LogExport
@InternalLogViewerApi
constructor(
  public val file: File,
  public val uri: Uri,
) {
  public val mimeType: String = LOG_EXPORT_MIME_TYPE
}

@InternalLogViewerApi public const val LOG_EXPORT_MIME_TYPE: String = "text/plain"

@InternalLogViewerApi public fun logExportName(): String = "logs-${System.currentTimeMillis()}.txt"

@InternalLogViewerApi
public fun logExportDirectory(context: Context): File =
  File(context.cacheDir, "pnv-logviewer-exports")

@InternalLogViewerApi
public suspend fun prepareLogExportFile(context: Context, entries: List<LogEntry>): File =
  withContext(Dispatchers.IO) { writeLogExportFile(context, entries) }

@InternalLogViewerApi
public suspend fun prepareLogExport(context: Context, entries: List<LogEntry>): LogExport =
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

/**
 * Writes an export into the FileProvider's cache folder, dropping exports older than a day. The
 * same folder serves logs, exit traces and exit details.
 */
@InternalLogViewerApi
public fun exportFile(context: Context, name: String, write: (OutputStream) -> Unit): File {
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

/** Render only the selected entries, appending a separately stored throwable once. */
@InternalLogViewerApi
public fun formatLogEntries(entries: List<LogEntry>): String {
  val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
  return entries.joinToString("\n\n") { entry ->
    buildString {
      append(date.format(Date(entry.timestampMillis)))
      append(' ')
      append(shortLevelLabel(entry.priority))
      entry.tag?.takeIf(String::isNotBlank)?.let {
        append('/')
        append(it)
      }
      append('\n')
      append(entry.message)
      entry.throwableStackTrace?.let {
        if (entry.message.isNotEmpty()) append('\n')
        append(it)
      }
    }
  }
}

private fun shortLevelLabel(priority: Int): String =
  when (priority) {
    Log.VERBOSE -> "V"
    Log.INFO -> "I"
    Log.WARN -> "W"
    Log.ERROR -> "E"
    Log.ASSERT -> "A"
    else -> "D"
  }
