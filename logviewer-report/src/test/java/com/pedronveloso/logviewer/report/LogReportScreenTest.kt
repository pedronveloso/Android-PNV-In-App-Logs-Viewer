package com.pedronveloso.logviewer.report

import android.content.Context
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.pedronveloso.logviewer.LogCapabilities
import com.pedronveloso.logviewer.LogEntry
import com.pedronveloso.logviewer.LogHealth
import com.pedronveloso.logviewer.LogSession
import com.pedronveloso.logviewer.LogSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeout
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h2000dp")
class LogReportScreenTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private val source = FakeSource()

  /** FileProvider caches its roots statically, and Robolectric gives each test a new cache dir. */
  @Before
  fun forgetFileProviderRoots() {
    val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
    (cache.get(null) as MutableMap<*, *>).clear()
  }

  private fun show(screen: @androidx.compose.runtime.Composable () -> Unit) {
    compose.setContent { MaterialTheme { screen() } }
  }

  /** For state Compose doesn't see: idling also runs what coroutines posted to the main looper. */
  private fun waitUntilIdle(condition: () -> Boolean) {
    compose.waitUntil(TIMEOUT) {
      compose.waitForIdle()
      condition()
    }
  }

  private fun waitFor(text: String) {
    compose.waitUntil(TIMEOUT) {
      runCatching { compose.onNodeWithText(text, substring = true).assertExists() }.isSuccess
    }
  }

  @Test
  fun sendsTheRedactedCurrentAndPreviousSessionsWithTheNote() {
    var report: LogReport? = null
    var done = false
    show { LogReportScreen(source, onSend = { report = it }, onBack = { done = true }) }
    waitFor("3 log entries · 2 app sessions")
    compose.onNodeWithText("current password=<redacted>", substring = true).assertExists()
    compose.onNodeWithText("oldest", substring = true).assertDoesNotExist()

    compose.onNodeWithText("What went wrong? (optional)").performTextInput("  It froze  ")
    compose.onNodeWithText("Send report").performClick()
    waitFor("Report sent")

    val sent = checkNotNull(report)
    assertThat(sent.userNote).isEqualTo("It froze")
    assertThat(sent.entries.map { it.message })
      .containsExactly("previous", "current password=<redacted>", "boom")
      .inOrder()
    val text = sent.file.readText()
    assertThat(text).contains("current password=<redacted>")
    assertThat(text).doesNotContain("secret")
    assertThat(sent.uri.scheme).isEqualTo("content")

    compose.onNodeWithText("Done").performClick()
    assertThat(done).isTrue()
  }

  @Test
  fun sessionChoiceAndRedactionAreConfigurable() {
    var report: LogReport? = null
    show {
      LogReportScreen(
        source,
        onSend = { report = it },
        onBack = {},
        showNoteField = false,
        sessions = ReportSessions.AllRetained,
        redact = { it },
      )
    }
    waitFor("4 log entries · 3 app sessions")
    compose.onNodeWithText("What went wrong? (optional)").assertDoesNotExist()
    compose.onNodeWithText("Send report").performClick()
    waitFor("Report sent")
    assertThat(report?.userNote).isNull()
    assertThat(report?.entries?.map { it.message }).contains("current password=secret")
  }

  @Test
  fun aFailedSendCanBeRetried() {
    var attempts = 0
    show {
      LogReportScreen(source, onSend = { if (attempts++ == 0) error("offline") }, onBack = {})
    }
    waitFor("3 log entries")
    compose.onNodeWithText("Send report").performClick()
    waitFor("Could not send the report")
    compose.onNodeWithText("Try again").performClick()
    waitFor("Report sent")
    assertThat(attempts).isEqualTo(2)
  }

  @Test
  fun aTimeoutInsideOnSendIsAFailureNotAHang() {
    show {
      LogReportScreen(
        source,
        onSend = { withTimeout(1) { CompletableDeferred<Unit>().await() } },
        onBack = {},
      )
    }
    waitFor("3 log entries")
    compose.onNodeWithText("Send report").performClick()
    waitFor("Could not send the report")
    compose.onNodeWithText("Try again").assertIsEnabled()
  }

  @Test
  fun aSendSurvivesActivityRecreation() {
    val gate = CompletableDeferred<Unit>()
    var attempts = 0
    // One call site for both activities, as an app's onCreate is, so saved state is restored.
    fun ComponentActivity.showReport() = setContent {
      MaterialTheme {
        LogReportScreen(
          source,
          onSend = {
            attempts++
            gate.await()
          },
          onBack = {},
        )
      }
    }
    compose.activityRule.scenario.onActivity { it.showReport() }
    waitFor("3 log entries")
    compose.onNodeWithText("Send report").performClick()
    waitFor("Sending…")

    compose.activityRule.scenario.recreate()
    compose.activityRule.scenario.onActivity { it.showReport() }
    waitFor("Sending…")
    compose.onNodeWithText("Sending…").assertIsNotEnabled()

    gate.complete(Unit)
    waitFor("Report sent")
    assertThat(attempts).isEqualTo(1)
  }

  @Test
  fun leavingCancelsTheSendAndReopeningStartsOver() {
    var visible by mutableStateOf(true)
    var started = false
    var cancelled = false
    show {
      if (visible) {
        LogReportScreen(
          source,
          onSend = {
            started = true
            try {
              CompletableDeferred<Unit>().await()
            } finally {
              cancelled = true
            }
          },
          onBack = {},
        )
      }
    }
    waitFor("3 log entries")
    compose.onNodeWithText("Send report").performClick()
    waitUntilIdle { started }

    compose.runOnIdle { visible = false }
    waitUntilIdle { cancelled }
    compose.runOnIdle { visible = true }
    waitFor("3 log entries")
    compose.onNodeWithText("Send report").assertIsEnabled()
  }

  @Test
  fun aSendThatSwallowsCancellationIsNotReportedAsSent() {
    var visible by mutableStateOf(true)
    var started = false
    var finished = false
    show {
      if (visible) {
        LogReportScreen(
          source,
          onSend = {
            started = true
            runCatching { CompletableDeferred<Unit>().await() }
            finished = true
          },
          onBack = {},
        )
      }
    }
    waitFor("3 log entries")
    compose.onNodeWithText("Send report").performClick()
    waitUntilIdle { started }

    compose.runOnIdle { visible = false }
    waitUntilIdle { finished }
    compose.runOnIdle { visible = true }
    waitFor("3 log entries")
    compose.onNodeWithText("Report sent").assertDoesNotExist()
  }

  @Test
  fun aPreviousStartWithNoLogsDoesNotHideTheOneBeforeIt() {
    show { LogReportScreen(FakeSource(silent = "previous"), onSend = {}, onBack = {}) }
    waitFor("3 log entries · 2 app sessions")
    compose.onNodeWithText("oldest").assertExists()
  }

  @Test
  fun tracesAreHiddenUntilAskedFor() {
    show { LogReportScreen(source, onSend = {}, onBack = {}) }
    waitFor("boom")
    compose.onNodeWithText("at Foo.bar", substring = true).assertDoesNotExist()
    compose.onNodeWithText("Show details").performScrollTo().performClick()
    compose.onNodeWithText("at Foo.bar", substring = true).assertExists()
  }

  @Test
  fun withNoLogsOnlyANoteCanBeSent() {
    var report: LogReport? = null
    show {
      LogReportScreen(FakeSource(empty = true), onSend = { report = it }, onBack = {})
    }
    waitFor("There are no logs to send.")
    compose.onNodeWithText("Send report").assertIsNotEnabled()
    compose.onNodeWithText("What went wrong? (optional)").performTextInput("Crashes")
    compose.onNodeWithText("Send report").assertIsEnabled().performClick()
    waitFor("Report sent")
    assertThat(report?.entries).isEmpty()
  }

  @Test
  fun aReadFailureCanBeRetried() {
    source.failReads = true
    show { LogReportScreen(source, onSend = {}, onBack = {}) }
    waitFor("Could not read the logs.")
    source.failReads = false
    compose.onNodeWithText("Try again").performClick()
    waitFor("3 log entries")
  }

  @Test
  fun stringsCanBeReadFromTheLibrary() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertThat(context.getString(R.string.pnv_report_title)).isEqualTo("Send a report")
  }

  private class FakeSource(
    private val empty: Boolean = false,
    private val silent: String? = null,
  ) : LogSource {
    var failReads = false
    override val changes: Flow<Unit>? = null
    override val capabilities = MutableStateFlow(LogCapabilities(true, true, false, false))
    override val health = MutableStateFlow(LogHealth())

    override suspend fun sessions(): List<LogSession> {
      check(!failReads) { "unreadable" }
      // Deliberately out of order.
      return listOf(
        LogSession("previous", 2, false),
        LogSession("current", 3, true),
        LogSession("oldest", 1, false),
      )
    }

    override suspend fun entries(sessionId: String): List<LogEntry> {
      if (empty || sessionId == silent) return emptyList()
      fun entry(id: Long, message: String, priority: Int = Log.INFO, trace: String? = null) =
        LogEntry(id, sessionId, id, priority, "Tag", message, trace)
      return when (sessionId) {
        "current" ->
          listOf(
            entry(0, "current password=secret"),
            entry(1, "boom", Log.ERROR, "java.lang.Error\n  at Foo.bar"),
          )
        else -> listOf(entry(0, sessionId))
      }
    }

    override suspend fun clear(sessionId: String) = Unit
  }

  private companion object {
    const val TIMEOUT = 10_000L
  }
}
