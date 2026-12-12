package com.pedronveloso.logviewer

import android.content.res.Resources
import android.util.Log
import androidx.annotation.StringRes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class LogLevel(
  internal val priority: Int,
  internal val shortLabel: String,
  @StringRes internal val nameRes: Int,
) {
  VERBOSE(Log.VERBOSE, "V", R.string.pnv_level_verbose),
  DEBUG(Log.DEBUG, "D", R.string.pnv_level_debug),
  INFO(Log.INFO, "I", R.string.pnv_level_info),
  WARN(Log.WARN, "W", R.string.pnv_level_warning),
  ERROR(Log.ERROR, "E", R.string.pnv_level_error),
  ASSERT(Log.ASSERT, "A", R.string.pnv_level_assert);

  internal companion object {
    internal fun fromPriority(priority: Int): LogLevel =
      entries.firstOrNull { it.priority == priority } ?: DEBUG
  }
}

internal data class LogFilter(
  internal val minimumLevel: LogLevel = LogLevel.VERBOSE,
  internal val query: String = "",
)

internal fun LogEntry.matches(filter: LogFilter): Boolean =
  priority >= filter.minimumLevel.priority &&
    (filter.query.isBlank() ||
      message.contains(filter.query, ignoreCase = true) ||
      tag?.contains(filter.query, ignoreCase = true) == true)

/** Render only the selected entries, appending a separately stored throwable once. */
internal fun formatLogEntries(entries: List<LogEntry>): String {
  val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
  return entries.joinToString("\n\n") { entry ->
    buildString {
      append(date.format(Date(entry.timestampMillis)))
      append(' ')
      append(LogLevel.fromPriority(entry.priority).shortLabel)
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

internal fun formatElapsedTime(
  resources: Resources,
  previousMillis: Long?,
  currentMillis: Long,
): String? {
  if (previousMillis == null || currentMillis < previousMillis) return null
  val elapsed = currentMillis - previousMillis
  return when {
    elapsed < 1_000 -> resources.getString(R.string.pnv_elapsed_ms, elapsed)
    elapsed < 60_000 -> resources.getString(R.string.pnv_elapsed_seconds, elapsed / 1_000)
    elapsed < 3_600_000 -> resources.getString(R.string.pnv_elapsed_minutes, elapsed / 60_000)
    elapsed < 86_400_000 -> resources.getString(R.string.pnv_elapsed_hours, elapsed / 3_600_000)
    else -> resources.getString(R.string.pnv_elapsed_days, elapsed / 86_400_000)
  }
}

internal fun formatSessionDate(timestamp: Long): String =
  SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(timestamp))

internal data class StatusMessage(
  internal val title: String,
  internal val detail: String,
  internal val isProblem: Boolean,
)

/** Pure status rules shared by the UI and tests. */
internal fun statusMessages(
  resources: Resources,
  capabilities: LogCapabilities,
  health: LogHealth,
): List<StatusMessage> = buildList {
  fun problem(@StringRes title: Int, @StringRes detail: Int) =
    add(StatusMessage(resources.getString(title), resources.getString(detail), true))
  if (health.installed == false) {
    problem(R.string.pnv_status_not_installed, R.string.pnv_status_not_installed_detail)
  }
  if (!capabilities.hasInMemoryLogs && !capabilities.persistsAcrossCrashes) {
    problem(R.string.pnv_status_no_source, R.string.pnv_status_no_source_detail)
  }
  if (capabilities.hasInMemoryLogs && !capabilities.persistsAcrossCrashes) {
    problem(R.string.pnv_status_memory_only, R.string.pnv_status_memory_only_detail)
  }
  if (!capabilities.hasLiveUpdates) {
    problem(R.string.pnv_status_no_live_updates, R.string.pnv_status_no_live_updates_detail)
  }
  if (
    !capabilities.redactionConfigured &&
      capabilities.redactionOption == RedactionOption.NOT_SPECIFIED
  ) {
    problem(R.string.pnv_status_no_redaction, R.string.pnv_status_no_redaction_detail)
  }
  health.readError?.let {
    add(StatusMessage(resources.getString(R.string.pnv_status_read_failed), it, true))
  }
  health.writeError?.let {
    add(
      StatusMessage(
        resources.getString(R.string.pnv_status_write_failed),
        resources.getString(R.string.pnv_status_write_failed_detail, it),
        true,
      ),
    )
  }
  if (health.startupEntriesDropped) {
    problem(R.string.pnv_status_startup_dropped, R.string.pnv_status_startup_dropped_detail)
  }
  if (capabilities.persistsAcrossCrashes && health.writeError == null) {
    add(
      StatusMessage(
        resources.getString(R.string.pnv_status_persistence),
        resources.getString(
          if (capabilities.isLibraryCapture) R.string.pnv_status_persistence_library
          else R.string.pnv_status_persistence_app,
        ),
        false,
      ),
    )
  }
  if (capabilities.hasLiveUpdates) {
    add(
      StatusMessage(
        resources.getString(R.string.pnv_status_live_updates),
        resources.getString(R.string.pnv_status_live_updates_detail),
        false,
      ),
    )
  }
}
