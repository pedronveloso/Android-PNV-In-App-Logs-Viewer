package com.pedronveloso.logviewer.report

import android.net.Uri
import com.pedronveloso.logviewer.LOG_EXPORT_MIME_TYPE
import com.pedronveloso.logviewer.LogEntry
import java.io.File

/**
 * What the user reviewed and chose to send.
 *
 * [entries] are oldest first, already redacted, and exactly what the screen listed. [file] holds
 * the same entries as UTF-8 text, without [userNote]. It lives in app-private cache storage, so
 * copy it if it must outlive the send; exports older than a day are removed on a later export.
 * [uri] is a FileProvider content URI for [file]; grant read access when passing it to another app.
 * [userNote] is what the user typed, trimmed and not redacted, or null.
 */
public class LogReport
internal constructor(
  public val entries: List<LogEntry>,
  public val userNote: String?,
  public val file: File,
  public val uri: Uri,
) {
  public val mimeType: String = LOG_EXPORT_MIME_TYPE
}

/** Which of the source's log sessions go into a report. */
public enum class ReportSessions {
  /** Only the running process. */
  CurrentOnly,
  /** The running process and the one before it, which is where a crash usually is. */
  CurrentAndPrevious,
  /** Every session the source still keeps. */
  AllRetained,
}
