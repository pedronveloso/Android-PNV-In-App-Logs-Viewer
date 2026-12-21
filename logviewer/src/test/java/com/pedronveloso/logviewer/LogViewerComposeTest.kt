package com.pedronveloso.logviewer

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val UI_WAIT_TIMEOUT_MILLIS = 5_000L

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LogViewerComposeTest {
  @get:Rule val compose = createComposeRule()

  @Before
  fun resetProviderPaths() {
    // FileProvider retains paths by authority; Robolectric gives each test a new cacheDir.
    val cache = FileProvider::class.java.getDeclaredField("sCache")
    cache.isAccessible = true
    (cache.get(null) as MutableMap<*, *>).clear()
  }

  @Test
  fun detailsSheetShowsSeparateTrace() {
    val source = FakeSource(canClear = true)
    compose.setContent { MaterialTheme { LogViewer(source, onBack = {}) } }
    compose.waitUntil(UI_WAIT_TIMEOUT_MILLIS) {
      compose.onAllNodesWithText("Failed").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithContentDescription("Has exception details").assertExists()
    compose.onNodeWithTag("log_entry_0").performClick()
    compose.onNodeWithTag("log_details_sheet").assertExists()
    compose.onNodeWithText("IllegalStateException: boom").assertExists()
  }

  @Test
  fun wrapToggleDefaultsOffAndPersists() {
    val prefs = prefs()
    prefs.edit(commit = true) { clear() }
    openDetails()
    compose.onNodeWithTag("wrap_lines_toggle").assertIsOff()
    compose.onNodeWithTag("wrap_lines_toggle").performClick()
    compose.onNodeWithTag("wrap_lines_toggle").assertIsOn()
    assertThat(prefs.getBoolean(LogViewerPreferences.KEY_WRAP, false)).isTrue()
  }

  @Test
  fun storedWrapPreferenceIsRestored() {
    prefs().edit().putBoolean(LogViewerPreferences.KEY_WRAP, true).commit()
    openDetails()
    compose.waitUntil(UI_WAIT_TIMEOUT_MILLIS) {
      compose.onAllNodesWithTag("wrap_lines_toggle").fetchSemanticsNodes().any {
        SemanticsProperties.ToggleableState in it.config &&
          it.config[SemanticsProperties.ToggleableState] == ToggleableState.On
      }
    }
  }

  private fun prefs() =
    ApplicationProvider.getApplicationContext<Context>()
      .getSharedPreferences(LogViewerPreferences.FILE, Context.MODE_PRIVATE)

  private fun openDetails() {
    compose.setContent { MaterialTheme { LogViewer(FakeSource(canClear = true), onBack = {}) } }
    compose.waitUntil(UI_WAIT_TIMEOUT_MILLIS) {
      compose.onAllNodesWithText("Failed").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithTag("log_entry_0").performClick()
  }

  @Test
  fun readOnlySourceHidesClearControl() {
    val source = FakeSource(canClear = false)
    compose.setContent { MaterialTheme { LogViewer(source, onBack = {}) } }
    compose.waitUntil(UI_WAIT_TIMEOUT_MILLIS) {
      compose.onAllNodesWithText("Failed").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithContentDescription("Clear logs in selected session").assertDoesNotExist()
  }

  @Test
  fun toolbarBuilderHidesBuiltInButtonsAndUsesCaptureDefaults() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val capture =
      TimberLogCapture.Builder(context)
        .processExits(false)
        .viewerOptions(
          LogViewerOptions.Builder()
            .showShareButton(false)
            .showSaveButton(false)
            .showClearButton(false)
            .build(),
        )
        .build()
    compose.setContent { MaterialTheme { LogViewer(capture, onBack = {}) } }
    compose.waitForIdle()
    compose.onNodeWithContentDescription("Share visible logs").assertDoesNotExist()
    compose.onNodeWithContentDescription("Save visible logs").assertDoesNotExist()
    compose.onNodeWithContentDescription("Clear logs in selected session").assertDoesNotExist()
  }

  @Test
  fun saveIsVisibleByDefaultIndependentlyOfShareAndOnlyOnLogsTab() {
    val source = FakeSource(canClear = true)
    val options = LogViewerOptions.Builder().showShareButton(false).build()
    compose.setContent {
      MaterialTheme {
        Box(Modifier.width(320.dp)) { LogViewer(source, onBack = {}, options = options) }
      }
    }
    compose.onNodeWithContentDescription("Share visible logs").assertDoesNotExist()
    compose.onNodeWithContentDescription("Save visible logs").assertIsDisplayed()
    compose.onNodeWithText("Status").performClick()
    compose.onNodeWithContentDescription("Save visible logs").assertDoesNotExist()
  }

  @Test
  fun saveRestoresPendingPickerAndWritesTheOriginalFilteredSnapshot() {
    val picker = DocumentPicker()
    val restoration = StateRestorationTester(compose)
    val visible = LogEntry(0, "current", 0, Log.ERROR, "Worker", "Failed ✓", "A trace")
    val source =
      FakeSource(
        canClear = true,
        records = listOf(visible, LogEntry(1, "current", 0, Log.INFO, "Worker", "Done")),
      )
    val options =
      LogViewerOptions.Builder()
        .exportAction("Send to support", { androidx.compose.material3.Text("S") }) {}
        .build()
    restoration.setContent {
      CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
        MaterialTheme {
          Box(Modifier.width(320.dp)) { LogViewer(source, onBack = {}, options = options) }
        }
      }
    }
    awaitText("Failed ✓")
    compose.onNodeWithContentDescription("Save visible logs").assertIsDisplayed()
    compose.onNodeWithContentDescription("Send to support").assertIsDisplayed()
    compose.onNodeWithTag("log_search").performTextInput("Failed")
    openDocumentPicker(picker)
    val intent = checkNotNull(picker.intent.get())
    assertThat(intent.action).isEqualTo(Intent.ACTION_CREATE_DOCUMENT)
    assertThat(intent.type).isEqualTo("text/plain")
    assertThat(intent.getStringExtra(Intent.EXTRA_TITLE)).matches("logs-[0-9]+\\.txt")
    compose.onNodeWithContentDescription("Share visible logs").assertIsNotEnabled()
    compose.onNodeWithContentDescription("Save visible logs").assertIsNotEnabled()
    compose.onNodeWithContentDescription("Send to support").assertIsNotEnabled()

    source.records = listOf(visible.copy(message = "Failed after the picker opened"))
    restoration.emulateSavedInstanceStateRestore()
    awaitText("Failed after the picker opened")
    compose.onNodeWithContentDescription("Save visible logs").assertIsNotEnabled()
    val output = File(picker.exportDirectory, "user-selected.txt")
    compose.runOnIdle { picker.finish(picker.uriFor(output)) }
    awaitText("Logs saved")
    assertThat(output.readBytes()).isEqualTo(formatLogEntries(listOf(visible)).toByteArray())
    assertThat(picker.exportDirectory.list()).asList().containsExactly(output.name)
    compose.onNodeWithContentDescription("Save visible logs").assertIsEnabled()
  }

  @Test
  fun saveCancellationAndWriteFailureAllowAnotherAttempt() {
    val picker = DocumentPicker()
    val source = FakeSource(canClear = true)
    compose.setContent {
      CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
        MaterialTheme { LogViewer(source, onBack = {}) }
      }
    }
    awaitText("Failed")
    openDocumentPicker(picker)
    compose.runOnIdle { picker.finish(null) }
    compose.waitUntil(UI_WAIT_TIMEOUT_MILLIS) {
      picker.exportDirectory.list().orEmpty().isEmpty()
    }
    compose.onNodeWithText("Could not save logs").assertDoesNotExist()
    compose.onNodeWithText("Logs saved").assertDoesNotExist()

    openDocumentPicker(picker)
    val unwritable = File(picker.exportDirectory, "unwritable.txt")
    check(unwritable.mkdir())
    compose.runOnIdle { picker.finish(picker.uriFor(unwritable)) }
    awaitText("Could not save logs")
    compose.onNodeWithContentDescription("Save visible logs").assertIsEnabled()
    assertThat(picker.exportDirectory.list()).asList().containsExactly(unwritable.name)

    openDocumentPicker(picker)
    val output = File(picker.exportDirectory, "retry.txt")
    compose.runOnIdle { picker.finish(picker.uriFor(output)) }
    awaitText("Logs saved")
    assertThat(output.readText()).contains("IllegalStateException: boom")
  }

  @Test
  fun saveWithoutAnExplicitWriteGrantLeavesTheDestinationUntouched() {
    val picker = DocumentPicker()
    val source = FakeSource(canClear = true)
    val deniedContext =
      object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
        override fun getApplicationContext(): Context = this

        override fun checkUriPermission(uri: Uri, pid: Int, uid: Int, modeFlags: Int): Int =
          PackageManager.PERMISSION_DENIED
      }
    compose.setContent {
      CompositionLocalProvider(
        LocalActivityResultRegistryOwner provides picker,
        LocalContext provides deniedContext,
      ) {
        MaterialTheme { LogViewer(source, onBack = {}) }
      }
    }
    awaitText("Failed")
    openDocumentPicker(picker)
    val output = File(picker.exportDirectory, "existing.txt").apply { writeText("Keep this file") }
    compose.runOnIdle { picker.finish(picker.uriFor(output), grantWrite = false) }
    awaitText("Could not save logs")
    assertThat(output.readText()).isEqualTo("Keep this file")
    assertThat(picker.exportDirectory.list()).asList().containsExactly(output.name)
  }

  @Test
  fun confirmedSaveCompletesAfterTheViewerIsDisposed() {
    val picker = DocumentPicker()
    val source = FakeSource(canClear = true)
    lateinit var viewer: ComposeView
    compose.setContent {
      AndroidView(
        factory = { context ->
          ComposeView(context).also {
            viewer = it
            it.setContent {
              CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                MaterialTheme { LogViewer(source, onBack = {}) }
              }
            }
          }
        },
      )
    }
    awaitText("Failed")
    openDocumentPicker(picker)
    val output = File(picker.exportDirectory, "after-disposal.txt")
    compose.runOnIdle {
      picker.finish(picker.uriFor(output))
      viewer.disposeComposition()
    }
    compose.waitUntil(UI_WAIT_TIMEOUT_MILLIS) {
      picker.exportDirectory.list()?.toList() == listOf(output.name)
    }
    assertThat(output.readText()).contains("IllegalStateException: boom")
  }

  private fun awaitText(text: String) {
    compose.waitUntil(UI_WAIT_TIMEOUT_MILLIS) {
      compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }
  }

  private fun openDocumentPicker(picker: DocumentPicker) {
    compose.onNodeWithContentDescription("Save visible logs").performClick()
    compose.waitUntil(UI_WAIT_TIMEOUT_MILLIS) { picker.intent.get() != null }
  }

  @Test
  fun customExportGetsFilteredFileAndDisablesRepeatedTapsWhileSuspended() {
    val source = FakeSource(canClear = true)
    val exported = AtomicReference<Pair<String, String>?>()
    val release = CompletableDeferred<Unit>()
    val options =
      LogViewerOptions.Builder()
        .exportAction("Send to support", { androidx.compose.material3.Text("S") }) { export ->
          withContext(Dispatchers.IO) {
            exported.set(export.file.readText() to export.mimeType)
          }
          release.await()
        }
        .build()
    compose.setContent { MaterialTheme { LogViewer(source, onBack = {}, options = options) } }
    compose.waitUntil(UI_WAIT_TIMEOUT_MILLIS) {
      compose.onAllNodesWithText("Failed").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithTag("log_search").performTextInput("missing")
    compose.onNodeWithContentDescription("Send to support").performClick()
    compose.waitUntil(UI_WAIT_TIMEOUT_MILLIS) { exported.get() != null }
    assertThat(exported.get()).isEqualTo("" to "text/plain")
    compose.onNodeWithContentDescription("Send to support").assertIsNotEnabled()
    compose.onNodeWithContentDescription("Share visible logs").assertIsNotEnabled()
    compose.onNodeWithContentDescription("Save visible logs").assertIsNotEnabled()
    release.complete(Unit)
    compose.waitForIdle()
  }

  @Test
  fun customExportFailureAppearsInViewerAndCanBeRetried() {
    val source = FakeSource(true)
    var attempts = 0
    val options =
      LogViewerOptions.Builder()
        .exportAction("Upload logs", { androidx.compose.material3.Text("U") }) {
          attempts++
          error("Upload unavailable")
        }
        .build()
    compose.setContent {
      MaterialTheme { LogViewer(source, onBack = {}, options = options) }
    }
    compose.waitUntil(UI_WAIT_TIMEOUT_MILLIS) {
      compose.onAllNodesWithText("Failed").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithContentDescription("Upload logs").performClick()
    compose.waitUntil(UI_WAIT_TIMEOUT_MILLIS) {
      compose.onAllNodesWithText("Upload unavailable").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithContentDescription("Upload logs").performClick()
    compose.waitUntil(UI_WAIT_TIMEOUT_MILLIS) { attempts == 2 }
    compose.onNodeWithText("Status").performClick()
    compose.onNodeWithContentDescription("Upload logs").assertDoesNotExist()
  }

  private class FakeSource(
    canClear: Boolean,
    var records: List<LogEntry> =
      listOf(
        LogEntry(0, "current", 0, Log.ERROR, "Worker", "Failed", "IllegalStateException: boom"),
      ),
  ) : LogSource {
    override val changes: Flow<Unit>? = null
    override val capabilities: StateFlow<LogCapabilities> =
      MutableStateFlow(LogCapabilities(true, false, false, true, canClear = canClear))
    override val health: StateFlow<LogHealth> = MutableStateFlow(LogHealth())

    override suspend fun sessions() = listOf(LogSession("current", 0, true))

    override suspend fun entries(sessionId: String) = records

    override suspend fun clear(sessionId: String) = Unit
  }

  private class DocumentPicker : ActivityResultRegistryOwner {
    private val context: Context = ApplicationProvider.getApplicationContext()
    val exportDirectory = File(context.cacheDir, "pnv-logviewer-exports")
    val intent = AtomicReference<Intent?>()
    private var requestCode = 0
    override val activityResultRegistry =
      object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(
          requestCode: Int,
          contract: ActivityResultContract<I, O>,
          input: I,
          options: ActivityOptionsCompat?,
        ) {
          this@DocumentPicker.requestCode = requestCode
          intent.set(contract.createIntent(context, input))
        }
      }

    fun uriFor(file: File): Uri =
      FileProvider.getUriForFile(context, "${context.packageName}.pnvlogviewer.fileprovider", file)

    fun finish(destination: Uri?, grantWrite: Boolean = true) {
      intent.set(null)
      val result = if (destination == null) Activity.RESULT_CANCELED else Activity.RESULT_OK
      if (destination != null && grantWrite) {
        context.grantUriPermission(
          context.packageName,
          destination,
          Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
      }
      check(
        activityResultRegistry.dispatchResult(requestCode, result, Intent().setData(destination)),
      )
    }
  }
}
