package com.pedronveloso.logviewer.report

import android.util.Log
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pedronveloso.logviewer.LogEntry
import com.pedronveloso.logviewer.LogSource
import com.pedronveloso.logviewer.StandardLogRedactor
import java.text.DateFormat
import java.util.Date
import java.util.UUID

private val ContentMaxWidth = 640.dp
private const val COLLAPSED_LINES = 4
private const val MAX_NOTE_CHARS = 4_000

/**
 * Lets an end user review their logs, describe the problem and send both. The screen only collects
 * and shows; [onSend] delivers the report wherever the app wants.
 *
 * It takes colors, typography and shapes from the surrounding [MaterialTheme], so call it inside
 * the app's own theme. Text comes from `pnv_report_` string resources, which the app can override.
 *
 * The logs are read and redacted once, when the screen opens, so a [redact] that changes while it
 * is open has no effect. [source] should be a stable instance, such as the app's
 * `TimberLogCapture`; a new instance reloads. Show one report screen at a time.
 *
 * @param onSend delivers the report. It runs on the main thread, so move blocking work elsewhere.
 *   Returning means sent; throwing shows a retry. Leaving the screen cancels it, while rotation
 *   does not, so don't rely on the calling activity still being alive.
 * @param onBack called by the default top bar, and by Done after a report is sent.
 * @param showNoteField whether the user can describe the problem.
 * @param sessions which of the source's sessions are included.
 * @param redact applied to every tag, message and trace before it is shown or sent, on top of any
 *   redaction done at capture. Pass `{ it }` to send the source's text unchanged.
 * @param topBar replace with `{}` when the app already shows its own title bar.
 * @param header shown above the note field, for example to add a privacy policy link.
 */
@Composable
public fun LogReportScreen(
  source: LogSource,
  onSend: suspend (LogReport) -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  showNoteField: Boolean = true,
  sessions: ReportSessions = ReportSessions.CurrentAndPrevious,
  redact: (String) -> String = StandardLogRedactor::redact,
  topBar: @Composable () -> Unit = { LogReportDefaults.TopBar(onBack) },
  header: @Composable () -> Unit = { LogReportDefaults.Header() },
) {
  // The model is internal, so it can't be a default parameter of this public function.
  @Suppress("ComposeViewModelInjection")
  val model = viewModel(key = "pnv-log-report") { LogReportViewModel() }
  val activity = LocalActivity.current
  val context = LocalContext.current
  var note by rememberSaveable { mutableStateOf("") }
  val visit = rememberSaveable { UUID.randomUUID().toString() }
  LaunchedEffect(model, source, sessions) { model.load(visit, source, sessions, redact) }
  // A restored screen must not offer to send the same description again.
  LaunchedEffect(model.sendState) { if (model.sendState == SendState.Sent) note = "" }
  DisposableEffect(model) {
    onDispose { if (activity?.isChangingConfigurations != true) model.reset() }
  }

  val content = model.content
  val sendState = model.sendState
  Scaffold(
    modifier = modifier,
    topBar = topBar,
    bottomBar = {
      if (content is ReportContent.Loaded && sendState != SendState.Sent) {
        val userNote = note.trim().takeIf { showNoteField && it.isNotEmpty() }
        SendBar(
          sendState = sendState,
          enabled = content.entries.isNotEmpty() || userNote != null,
          onSend = { model.send(context, userNote, onSend) },
        )
      }
    },
  ) { padding ->
    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
      when {
        sendState == SendState.Sent -> SentContent(onBack)
        content is ReportContent.Loading -> LoadingContent()
        content is ReportContent.Failed ->
          LoadFailedContent(onRetry = { model.retryLoad(source, sessions, redact) })
        content is ReportContent.Loaded ->
          ReviewContent(
            content = content,
            sendState = sendState,
            note = note,
            onNoteChange = { note = it.take(MAX_NOTE_CHARS) },
            showNoteField = showNoteField,
            header = header,
          )
      }
    }
  }
}

@Composable
private fun ReviewContent(
  content: ReportContent.Loaded,
  sendState: SendState,
  note: String,
  onNoteChange: (String) -> Unit,
  showNoteField: Boolean,
  header: @Composable () -> Unit,
) {
  val dateFormat = remember {
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
  }
  LazyColumn(
    Modifier.widthIn(max = ContentMaxWidth).fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    item(key = "header") { header() }
    if (sendState == SendState.Failed) {
      item(key = "failure") { FailureBanner() }
    }
    if (showNoteField) {
      item(key = "note") {
        OutlinedTextField(
          value = note,
          onValueChange = onNoteChange,
          modifier = Modifier.fillMaxWidth(),
          enabled = sendState != SendState.Sending,
          label = { Text(stringResource(R.string.pnv_report_note_label)) },
          minLines = 3,
        )
      }
    }
    item(key = "summary") {
      Text(
        summary(content),
        modifier = Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    items(content.entries, key = { "${it.sessionId}:${it.id}" }) { ReportEntry(it, dateFormat) }
  }
}

@Composable
private fun summary(content: ReportContent.Loaded): String {
  val count = content.entries.size
  if (count == 0) return stringResource(R.string.pnv_report_empty)
  val entries = pluralStringResource(R.plurals.pnv_report_entries, count, count)
  if (content.sessionCount < 2) return entries
  return stringResource(
    R.string.pnv_report_summary,
    entries,
    pluralStringResource(
      R.plurals.pnv_report_sessions,
      content.sessionCount,
      content.sessionCount,
    ),
  )
}

@Composable
private fun ReportEntry(entry: LogEntry, dateFormat: DateFormat, modifier: Modifier = Modifier) {
  var expanded by rememberSaveable { mutableStateOf(false) }
  var overflows by remember { mutableStateOf(false) }
  val isError = entry.priority >= Log.ERROR
  val isWarning = entry.priority == Log.WARN
  val level =
    when {
      isError -> stringResource(R.string.pnv_report_error)
      isWarning -> stringResource(R.string.pnv_report_warning)
      else -> null
    }
  val title =
    listOfNotNull(dateFormat.format(Date(entry.timestampMillis)), entry.tag, level)
      .joinToString(" · ")
  val trace = entry.throwableStackTrace
  val body =
    when {
      trace == null -> entry.message
      entry.message.isEmpty() -> trace
      expanded -> entry.message + "\n" + trace
      else -> entry.message
    }
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surfaceContainer,
  ) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
      Text(
        title,
        style = MaterialTheme.typography.labelSmall,
        color =
          when {
            isError -> MaterialTheme.colorScheme.error
            isWarning -> MaterialTheme.colorScheme.tertiary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
          },
      )
      Text(
        body,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = if (expanded) Int.MAX_VALUE else COLLAPSED_LINES,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow },
      )
      if (expanded || overflows || trace != null) {
        TextButton(onClick = { expanded = !expanded }) {
          Text(
            stringResource(
              if (expanded) R.string.pnv_report_hide_details else R.string.pnv_report_show_details,
            ),
          )
        }
      }
    }
  }
}

@Composable
private fun SendBar(
  sendState: SendState,
  enabled: Boolean,
  onSend: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier
      .fillMaxWidth()
      .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
      .padding(16.dp),
    contentAlignment = Alignment.Center,
  ) {
    Button(
      onClick = onSend,
      modifier = Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth(),
      enabled = enabled && sendState != SendState.Sending,
    ) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (sendState == SendState.Sending) {
          CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        }
        Text(
          stringResource(
            when (sendState) {
              SendState.Sending -> R.string.pnv_report_sending
              SendState.Failed -> R.string.pnv_report_retry
              else -> R.string.pnv_report_send
            },
          ),
        )
      }
    }
  }
}

@Composable
private fun FailureBanner(modifier: Modifier = Modifier) {
  Surface(
    modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.errorContainer,
  ) {
    Text(
      stringResource(R.string.pnv_report_send_failed),
      modifier = Modifier.padding(12.dp),
      style = MaterialTheme.typography.bodyMedium,
    )
  }
}

@Composable
private fun LoadingContent(modifier: Modifier = Modifier) {
  Column(
    modifier.fillMaxSize(),
    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    CircularProgressIndicator()
    Text(stringResource(R.string.pnv_report_loading))
  }
}

@Composable
private fun LoadFailedContent(onRetry: () -> Unit, modifier: Modifier = Modifier) {
  Column(
    modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(stringResource(R.string.pnv_report_load_failed), textAlign = TextAlign.Center)
    Button(onClick = onRetry) { Text(stringResource(R.string.pnv_report_retry)) }
  }
}

@Composable
private fun SentContent(onDone: () -> Unit, modifier: Modifier = Modifier) {
  Column(
    modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp).semantics {
      liveRegion = LiveRegionMode.Polite
    },
    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(
      painterResource(R.drawable.pnv_report_ic_sent),
      contentDescription = null,
      modifier = Modifier.size(56.dp),
      tint = MaterialTheme.colorScheme.primary,
    )
    Text(
      stringResource(R.string.pnv_report_sent_title),
      style = MaterialTheme.typography.titleLarge,
    )
    Text(stringResource(R.string.pnv_report_sent_body), textAlign = TextAlign.Center)
    Button(onClick = onDone) { Text(stringResource(R.string.pnv_report_done)) }
  }
}
