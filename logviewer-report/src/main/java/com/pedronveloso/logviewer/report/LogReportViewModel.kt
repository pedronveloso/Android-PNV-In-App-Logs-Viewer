package com.pedronveloso.logviewer.report

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pedronveloso.logviewer.LogEntry
import com.pedronveloso.logviewer.LogSource
import com.pedronveloso.logviewer.prepareLogExport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

internal sealed interface ReportContent {
  data object Loading : ReportContent

  data object Failed : ReportContent

  /** A fixed snapshot: what is listed is what gets sent. */
  data class Loaded(val entries: List<LogEntry>, val sessionCount: Int) : ReportContent
}

internal enum class SendState {
  Idle,
  Sending,
  Failed,
  Sent,
}

/** Keeps the snapshot and an in-flight send across configuration changes. */
internal class LogReportViewModel : ViewModel() {
  var content by mutableStateOf<ReportContent>(ReportContent.Loading)
    private set

  var sendState by mutableStateOf(SendState.Idle)
    private set

  private var visit: String? = null
  private var request: Pair<LogSource, ReportSessions>? = null
  private var loadJob: Job? = null
  private var sendJob: Job? = null

  /** [visit] identifies one showing of the screen, and stays the same across rotation. */
  fun load(
    visit: String,
    source: LogSource,
    sessions: ReportSessions,
    redact: (String) -> String,
  ) {
    // The model can outlive a screen that never came back after a configuration change.
    if (this.visit != visit) {
      reset()
      this.visit = visit
    }
    if (request == source to sessions) return
    // A report on its way, or already sent, must keep showing what it carried.
    if (sendState == SendState.Sending || sendState == SendState.Sent) return
    request = source to sessions
    sendState = SendState.Idle
    content = ReportContent.Loading
    loadJob?.cancel()
    loadJob = viewModelScope.launch {
      content =
        try {
          withContext(Dispatchers.IO) { snapshot(source, sessions, redact) }
        } catch (cancelled: CancellationException) {
          currentCoroutineContext().ensureActive()
          failed(cancelled)
        } catch (failure: Exception) {
          failed(failure)
        }
    }
  }

  fun retryLoad(source: LogSource, sessions: ReportSessions, redact: (String) -> String) {
    val current = visit ?: return
    request = null
    load(current, source, sessions, redact)
  }

  fun send(context: Context, note: String?, onSend: suspend (LogReport) -> Unit) {
    val loaded = content as? ReportContent.Loaded ?: return
    if (sendState == SendState.Sending || sendState == SendState.Sent) return
    sendState = SendState.Sending
    val appContext = context.applicationContext
    sendJob = viewModelScope.launch {
      sendState =
        try {
          val export = prepareLogExport(appContext, loaded.entries)
          onSend(LogReport(loaded.entries, note, export.file, export.uri))
          // onSend may have swallowed the cancellation, which is not a sent report.
          currentCoroutineContext().ensureActive()
          SendState.Sent
        } catch (cancelled: CancellationException) {
          // A timeout inside onSend is a failed send; only leaving the screen cancels.
          currentCoroutineContext().ensureActive()
          sendFailed(cancelled)
        } catch (failure: Exception) {
          sendFailed(failure)
        }
    }
  }

  /** The user left the screen: cancel, and start over next time. */
  fun reset() {
    loadJob?.cancel()
    sendJob?.cancel()
    request = null
    content = ReportContent.Loading
    sendState = SendState.Idle
  }

  private fun failed(failure: Exception): ReportContent {
    // The class only: messages can carry URLs, tokens or what the user typed.
    Timber.tag(LOG_TAG).w("Could not read logs for the report: %s", failure.javaClass.name)
    return ReportContent.Failed
  }

  private fun sendFailed(failure: Exception): SendState {
    Timber.tag(LOG_TAG).w("Could not send the report: %s", failure.javaClass.name)
    return SendState.Failed
  }

  private companion object {
    const val LOG_TAG = "LogReport"
  }
}

private suspend fun snapshot(
  source: LogSource,
  sessions: ReportSessions,
  redact: (String) -> String,
): ReportContent.Loaded {
  val available = source.sessions().sortedByDescending { it.startedAtMillis }
  val current = available.firstOrNull { it.isCurrent } ?: available.firstOrNull()
  fun safeRedact(value: String): String = runCatching {
    redact(value)
  }
    .getOrDefault("<redaction failed>")
  val chosen =
    when (sessions) {
      ReportSessions.CurrentOnly,
      ReportSessions.CurrentAndPrevious -> listOfNotNull(current)
      ReportSessions.AllRetained -> available
    }
  val read = chosen.map { it to source.entries(it.id) }.toMutableList()
  if (sessions == ReportSessions.CurrentAndPrevious && current != null) {
    // A start that logged nothing must not stand in for the one before it, which may have crashed.
    for (earlier in available) {
      if (earlier.id == current.id || earlier.startedAtMillis > current.startedAtMillis) continue
      val entries = source.entries(earlier.id)
      if (entries.isNotEmpty()) {
        read += earlier to entries
        break
      }
    }
  }
  val sessionCount = read.count { (_, entries) -> entries.isNotEmpty() }
  val entries =
    read
      .sortedBy { (session, _) -> session.startedAtMillis }
      .flatMap { (_, entries) -> entries }
      .map {
        it.copy(
          tag = it.tag?.let(::safeRedact),
          message = safeRedact(it.message),
          throwableStackTrace = it.throwableStackTrace?.let(::safeRedact),
        )
      }
  return ReportContent.Loaded(entries, sessionCount)
}
