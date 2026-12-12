package com.pedronveloso.logviewer

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Every field of an exit, labelled; the sheet shows them and "Share details" writes them out. The
 * sheet header already carries when, why and where, so it asks for [includeSummary] = false.
 */
internal fun ProcessExit.detailRows(
  resources: Resources,
  includeSummary: Boolean = true,
): List<Pair<String, String>> = buildList {
  fun label(@StringRes id: Int) = resources.getString(id)
  if (includeSummary) add(label(R.string.pnv_detail_when) to formatSessionDate(timestampMillis))
  add(
    label(R.string.pnv_detail_reason) to
      resources.getString(
        R.string.pnv_detail_reason_value,
        resources.getString(reason.labelRes),
        reasonCode,
      ),
  )
  if (includeSummary) {
    add(label(R.string.pnv_detail_meaning) to resources.getString(reason.explanationRes))
    add(label(R.string.pnv_detail_where) to whereText(resources))
  }
  description
    ?.takeIf { it.isNotBlank() }
    ?.let { add(label(R.string.pnv_detail_system_description) to it) }
  statusText(resources)?.let { add(label(R.string.pnv_detail_status) to it) }
  listOfNotNull(
      pssKb
        .takeIf { it > 0 }
        ?.let { resources.getString(R.string.pnv_detail_pss, formatKilobytes(it)) },
      rssKb
        .takeIf { it > 0 }
        ?.let { resources.getString(R.string.pnv_detail_rss, formatKilobytes(it)) },
    )
    .takeIf { it.isNotEmpty() }
    ?.let { add(label(R.string.pnv_detail_memory) to it.joinToString(" • ")) }
  add(
    label(R.string.pnv_detail_process) to
      resources.getString(R.string.pnv_detail_process_value, processName, pid),
  )
  anr?.let {
    add(label(R.string.pnv_detail_anr_type) to it.typeLabel(resources))
    add(label(R.string.pnv_detail_anr_timeout) to formatTimeout(resources, it.timeoutMillis))
    add(
      label(R.string.pnv_detail_user_perceptible) to
        label(if (it.userPerceptible) R.string.pnv_yes else R.string.pnv_no),
    )
    add(label(R.string.pnv_detail_anr_id) to it.anrId.toString())
  }
  sessionId?.let { add(label(R.string.pnv_detail_log_session) to it) }
  appNote?.let { add(label(R.string.pnv_detail_app_note) to it) }
  stateSummary?.let { add(label(R.string.pnv_detail_app_state) to it) }
  add(
    label(R.string.pnv_detail_trace) to label(traceKind?.labelRes ?: R.string.pnv_trace_none),
  )
}

/** The shared text: exit fields, an optional raw ANR dump, then optional session logs. */
internal fun ProcessExit.detailsText(
  resources: Resources,
  trace: String?,
  sessionLogs: String? = null,
): String = buildString {
  appendLine(resources.getString(R.string.pnv_exit_text_title))
  detailRows(resources).forEach { (label, value) ->
    appendLine(resources.getString(R.string.pnv_label_value, label, value))
  }
  if (trace != null) {
    appendLine()
    appendLine(resources.getString(R.string.pnv_exit_text_trace))
    append(trace)
  }
  if (sessionLogs != null) {
    appendLine()
    appendLine()
    appendLine(resources.getString(R.string.pnv_exit_text_logs))
    append(sessionLogs)
  }
}

/** `anr-20261112-193655.txt`: sortable, and safe on any file system it lands on. */
internal fun ProcessExit.exportFileName(prefix: String, extension: String): String =
  "$prefix-" +
    SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(timestampMillis)) +
    ".$extension"

internal fun relativeTime(resources: Resources, millis: Long, now: Long): String {
  val minutes = ((now - millis) / 60_000).toInt()
  return when {
    minutes < 1 -> resources.getString(R.string.pnv_time_just_now)
    minutes < 60 -> resources.getString(R.string.pnv_time_minutes_ago, minutes)
    minutes < 48 * 60 -> resources.getString(R.string.pnv_time_hours_ago, minutes / 60)
    else -> {
      val days = minutes / (24 * 60)
      resources.getQuantityString(R.plurals.pnv_time_days_ago, days, days)
    }
  }
}

private fun formatTimeout(resources: Resources, millis: Long): String =
  if (millis % 1000 == 0L) resources.getString(R.string.pnv_timeout_seconds, millis / 1000)
  else resources.getString(R.string.pnv_timeout_ms, millis)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExitDetailsSheet(
  exit: ProcessExit,
  sessionKept: Boolean,
  onOpenSession: () -> Unit,
  onShareTrace: () -> Unit,
  onShareDetails: () -> Unit,
  onDismiss: () -> Unit,
) {
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    modifier = Modifier.testTag("exit_details_sheet"),
  ) {
    ExitDetailsContent(exit, sessionKept, onOpenSession, onShareTrace, onShareDetails)
  }
}

@Composable
private fun ExitDetailsContent(
  exit: ProcessExit,
  sessionKept: Boolean,
  onOpenSession: () -> Unit,
  onShareTrace: () -> Unit,
  onShareDetails: () -> Unit,
  modifier: Modifier = Modifier,
  now: Long = System.currentTimeMillis(),
) {
  val resources = LocalResources.current
  Column(
    modifier
      .fillMaxWidth()
      .verticalScroll(rememberScrollState())
      .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(stringResource(exit.reason.labelRes), style = MaterialTheme.typography.headlineSmall)
    Text(
      stringResource(
        R.string.pnv_time_when_relative,
        formatSessionDate(exit.timestampMillis),
        relativeTime(resources, exit.timestampMillis, now),
      ),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      stringResource(
        R.string.pnv_exit_summary_detail,
        stringResource(exit.reason.explanationRes),
        exit.whereText(resources),
      ),
      style = MaterialTheme.typography.bodyLarge,
    )
    // The header already says when, why and where; the rows carry the rest.
    exit.detailRows(resources, includeSummary = false).forEach { (label, value) ->
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          label,
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SelectionContainer { Text(value, style = MaterialTheme.typography.bodyMedium) }
      }
    }
    if (exit.sessionId != null) {
      if (sessionKept) {
        OutlinedButton(onClick = onOpenSession, modifier = Modifier.testTag("open_exit_session")) {
          Text(stringResource(R.string.pnv_open_session_logs))
        }
      } else {
        Text(
          stringResource(R.string.pnv_session_logs_gone),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      if (exit.hasTrace) {
        ShareButton(
          stringResource(R.string.pnv_share_trace),
          onShareTrace,
          Modifier.testTag("share_exit_trace"),
        )
      }
      ShareButton(
        stringResource(R.string.pnv_share_details),
        onShareDetails,
        Modifier.testTag("share_exit_details"),
      )
    }
  }
}

@Composable
private fun ShareButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
  OutlinedButton(onClick = onClick, modifier = modifier) {
    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
    Text(label)
  }
}

@Composable
private fun ExitPreviewTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(),
  ) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) { content() }
  }
}

private const val PREVIEW_NOW = 1_790_407_200_000

@PreviewLightDark
@Composable
private fun MemoryLimitExitPreview() {
  ExitPreviewTheme {
    ExitDetailsContent(
      ProcessExit(
        1_790_400_000_000,
        10969,
        ExitReason.MemoryLimit,
        17,
        "[KILL PID] kill",
        100,
        0,
        0,
        "com.example.app",
        status = 9,
        sessionId = "1790399000000-3f2a9c1b",
        appNote = "model: Voz",
      ),
      sessionKept = true,
      onOpenSession = {},
      onShareTrace = {},
      onShareDetails = {},
      now = PREVIEW_NOW,
    )
  }
}

@PreviewLightDark
@Composable
private fun AnrExitPreview() {
  ExitPreviewTheme {
    ExitDetailsContent(
      ProcessExit(
        1_790_400_000_000,
        8120,
        ExitReason.Anr,
        6,
        "Input dispatching timed out",
        100,
        310_000,
        420_000,
        "com.example.app",
        hasTrace = true,
        traceKind = TraceKind.AnrDump,
        anr = AnrDetails(type = 2, timeoutMillis = 5_000, userPerceptible = true, anrId = 41),
        sessionId = "1790399000000-3f2a9c1b",
      ),
      sessionKept = false,
      onOpenSession = {},
      onShareTrace = {},
      onShareDetails = {},
      now = PREVIEW_NOW,
    )
  }
}

@PreviewLightDark
@Composable
private fun NativeCrashExitPreview() {
  ExitPreviewTheme {
    ExitDetailsContent(
      ProcessExit(
        1_790_400_000_000,
        7311,
        ExitReason.NativeCrash,
        5,
        null,
        100,
        0,
        0,
        "com.example.app",
        status = 11,
        hasTrace = true,
        traceKind = TraceKind.Tombstone,
        stateSummary = "level=4;mode=hard",
      ),
      sessionKept = false,
      onOpenSession = {},
      onShareTrace = {},
      onShareDetails = {},
      now = PREVIEW_NOW,
    )
  }
}
