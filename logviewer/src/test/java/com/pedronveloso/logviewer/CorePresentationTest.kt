package com.pedronveloso.logviewer

import android.content.Context
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How the viewer words what logviewer-core reports. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CorePresentationTest {
  private val context: Context = ApplicationProvider.getApplicationContext()
  private val resources: Resources = context.resources

  @Test
  fun whereTextNamesWhereTheAppWas() {
    fun where(importance: Int) =
      ProcessExit(0, 1, ExitReason.Crash, 4, null, importance, 0, 0, "app")
    assertThat(where(100).whereText(resources)).isEqualTo("It was on screen.")
    assertThat(where(125).whereText(resources)).isEqualTo("It was running a foreground service.")
    assertThat(where(200).whereText(resources)).isEqualTo("It was visible.")
    assertThat(where(400).whereText(resources)).isEqualTo("It was in the background.")
  }

  @Test
  fun statusMessageExplainsTheExit() {
    val exit =
      ProcessExit(0, 1, ExitReason.MemoryLimit, 17, "[KILL PID] kill", 100, 1_480_000, 0, "app")
    val message = exit.statusMessage(resources, isProblem = true)
    assertThat(message.title).startsWith("Memory limit • ")
    // The card stays short; the description and memory live in the details sheet.
    assertThat(message.detail)
      .isEqualTo("${resources.getString(ExitReason.MemoryLimit.explanationRes)} It was on screen.")
  }

  @Test
  fun missingRedactionIsReportedUnlessTheAppOptedOut() {
    fun titles(option: RedactionOption): List<String> {
      val capture = TimberLogCapture.Builder(context).redact(option).build()
      return statusMessages(resources, capture.capabilities.value, capture.health.value).map {
        it.title
      }
    }
    assertThat(titles(RedactionOption.NOT_SPECIFIED)).contains("Redaction is not configured")
    assertThat(titles(RedactionOption.NO_REDACTION)).doesNotContain("Redaction is not configured")
  }
}
