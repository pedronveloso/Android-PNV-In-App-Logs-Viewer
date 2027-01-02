# In-app log viewer

A library for reading your Android app's [Timber](https://github.com/JakeWharton/timber) logs on the
device, and for getting them from your users. It's built with Compose and Material 3.

It helps when logcat isn't an option:

- A user reports a bug you can't reproduce. They can review a redacted copy of their logs and send it
  to you from inside the app.
- You or a tester hit a problem away from your computer. You can search, filter and share the logs
  right on the phone or tablet.
- The app crashed and took its logs with it. With [persistence](#capture-logs) on, earlier sessions
  are still there, and Android 11+ also tells you [why each process ended](#process-exits).
- Your logs might contain tokens or email addresses. The [built-in redactor](#capture-logs) masks
  common patterns like these.

| End-user report | Developer viewer: logs | Developer viewer: status |
| :---: | :---: | :---: |
| <img src="docs/images/report-light.png" alt="Send a report screen listing redacted log entries above a Send report button" width="240"> | <img src="docs/images/viewer-logs.png" alt="Developer viewer with search, severity filters and a list of log entries" width="240"> | <img src="docs/images/viewer-status.png" alt="Status tab with capture health and previous app exits" width="240"> |

## What you can do

| You want to | Use | Add with | Ships in release? |
| --- | --- | --- | --- |
| Browse, search and share logs while developing or testing | `logviewer` | `debugImplementation` | No |
| Let end users review their logs and send them to you | `logviewer-report` | `implementation` | Yes |
| Only capture, persist and redact logs, or build your own UI | `logviewer-core` | `implementation` | Yes |

A common setup is to ship the report screen in every build and add the developer viewer to debug
builds only. If you already have a log store, both screens accept
[your own `LogSource`](#custom-log-sources).

Adding the dependency collects nothing. There's no automatic initializer, so capture starts only when
you call `install()`. The library never uses the network.

## Quick start

Requires minSdk 26. Artifacts are on Maven Central.

### 1. Add what you need

```kotlin
dependencies {
    // Developer viewer, debug builds only.
    debugImplementation("io.github.pedronveloso:logviewer:0.17.0")
    // End-user report screen, every build.
    implementation("io.github.pedronveloso:logviewer-report:0.17.0")
}
```

Both include `logviewer-core` and Timber. To use core alone, add
`implementation("io.github.pedronveloso:logviewer-core:0.17.0")`. Use the same version for all of
them. If the versions differ, Gradle upgrades the older ones to the newest in use.

### 2. Start capturing

In your `Application`:

```kotlin
val capture =
  TimberLogCapture.Builder(this)
    .persistAcrossCrashes(true)
    .minimumPriority(Log.INFO) // Leave debug noise out of what users send.
    .redact(StandardLogRedactor::redact)
    .build()
capture.install()
```

Then log with Timber as usual. Keep `capture` where your screens can reach it, for example in your
dependency injection graph.

If you only use the developer viewer (`debugImplementation`), this code and every other reference to
the library must live in `src/debug/`. See [Keeping the viewer out of release](#keeping-the-viewer-out-of-release).

### 3. Show a screen

Inside your app's theme and navigation:

```kotlin
// For developers
LogViewer(source = capture, onBack = onBack)

// For end users. You decide how the report is delivered.
LogReportScreen(
  source = capture,
  onSend = { report -> supportApi.upload(report.file, report.userNote) },
  onBack = onBack,
)
```

## End-user report screen

Users see exactly which entries will be sent, can describe the problem, and then press Send report.

| Light theme | Dark theme | Your colors |
| :---: | :---: | :---: |
| <img src="docs/images/report-light.png" alt="Report screen in a light theme" width="240"> | <img src="docs/images/report-dark.png" alt="Report screen in a dark theme" width="240"> | <img src="docs/images/report-brand.png" alt="Report screen using a teal app color scheme" width="240"> |

The library never touches the network. `onSend` is a `suspend` function on the main thread, so move
blocking work to `Dispatchers.IO`. If it returns, the report is marked as sent. If it throws, the
user can retry. A send keeps running through rotation and is cancelled when the user leaves the screen.

`LogReport` carries `entries`, the same entries as a UTF-8 text `file` with its FileProvider `uri`,
and the `userNote` (up to 4,000 characters). The note isn't part of the file and isn't redacted.
`StandardLogRedactor` matches patterns, so it can't recognize every secret. Don't log secrets.

The screen reads the logs once, when it opens. By default it includes the current session and the
one before it, which is usually where the crash is. It runs `StandardLogRedactor` before showing or
sending anything, on top of any redaction done at capture. Reports never include process exit history
or raw platform traces.

| To change | Use | Default |
| --- | --- | --- |
| Colors, typography, shapes | The surrounding `MaterialTheme` | Inherited |
| Wording and translations | `pnv_report_` string resources | English |
| Intro area, for example a privacy link | `header` | `LogReportDefaults.Header()` |
| Title bar, or `{}` if the app has its own | `topBar` | `LogReportDefaults.TopBar(onBack)` |
| Note field | `showNoteField` | Shown |
| Sessions included | `sessions` | `ReportSessions.CurrentAndPrevious` |
| Redaction before display and send | `redact` | `StandardLogRedactor::redact` |

The screen never creates its own theme, so without a `MaterialTheme` it gets the default light one.
It does not read XML themes: a View-based app hosts it in a `ComposeView` inside a
[Compose theme](https://developer.android.com/develop/ui/compose/designsystems/views-to-compose).

When R8 obfuscates the app, tags that Timber infers from class names are obfuscated too, and stack
traces need the mapping file to read. Tags set with `Timber.tag()` are unaffected.

## Developer viewer

In the viewer you can search, filter by severity, follow new entries, read exception traces, and
share or save what you see. On wide screens the list and details sit side by side.

<img src="docs/images/viewer-tablet.png" alt="Developer viewer on a tablet, with the log list beside the details of an error" width="720">

```kotlin
LogViewer(source = capture, onBack = onBack)
```

### Toolbar actions

The Share, Save, and Clear buttons are visible by default. Save opens Android's Save As picker, where
users choose a filename and folder for the text export. It needs no storage permission, but it only
appears if the host provides an AndroidX activity result registry (a `ComponentActivity` does). Once
confirmed, a save finishes even if the viewer closes. Read-only sources have no Clear button.

Use `LogViewerOptions.Builder` to hide individual buttons or add a custom export button that
receives a `LogExport` with a temporary `File`, a FileProvider content `uri`, and `mimeType`.

```kotlin
val options = remember {
  LogViewerOptions.Builder()
    .showShareButton(false)
    .showSaveButton(false)
    .showClearButton(false)
    .exportAction(
      contentDescription = "Send logs to support",
      icon = { Icon(Icons.Outlined.Send, contentDescription = null) },
      onExport = { export ->
        // A suspend callback: use export.file for an upload, or export.uri for another app.
        // Move blocking file/network work to Dispatchers.IO.
        supportUploader.upload(export.file)
      },
    )
    .build()
}
LogViewer(source = capture, onBack = onBack, options = options)
```

Share, Save, and custom export all use the selected session's entries after search and level
filters, including separate exception traces. The viewer writes UTF-8 files off the UI thread and
doesn't alter the log content your source gives it.

The custom callback runs on the UI coroutine and can suspend. Export buttons stay disabled until it
finishes. The viewer shows any exception it throws, and leaving the viewer cancels it. The export
file lives in private cache storage and a later export deletes it once it's more than a day old, so
copy it if you need to keep it. When sending `uri` to another app, set
`FLAG_GRANT_READ_URI_PERMISSION` and include it in `ClipData` and `EXTRA_STREAM`.

These options control the toolbar on the Logs tab, and they work with any external `LogSource` too.

The debug sample shows a custom action with [LocalSend](https://localsend.org/). Install LocalSend,
open the sample's Logs screen, and tap the LocalSend icon to pick a nearby device. The sample sends
the file straight to LocalSend with a temporary read grant.

The button ("Send logs with LocalSend") appears only when LocalSend's text-file share activity is
available. The sample checks on each resume and loads the icon from Android. If you uninstall
LocalSend, the button goes away on the next resume, and if you uninstall it between a resume and a
tap, the viewer reports the error. Detection uses a package-scoped visibility query in debug and R8
builds. The release build has neither the viewer nor the LocalSend integration.

### Adaptive layout

The layout follows the width the host gives the viewer, including in split screen:

| Width | Severity filters | Entry details |
| --- | --- | --- |
| Below 600 dp (phone layout) | Initial letters | Bottom sheet |
| 600 to 839 dp | Full level names, wrapping as needed | Bottom sheet |
| 840 dp and up | Full level names, wrapping as needed | Pane beside a compact log list |

The detail pane starts with "Select a log entry". Selecting an entry pauses Follow, and new entries
never replace the selection. If you resume Follow, the list scrolls to new logs and the entry you're
inspecting stays in the pane. Filtering can hide the selected row without closing its details.
Switching sessions, clearing the session, or removing the entry clears the selection.

Details include the full message, the exception trace, tag filtering, and the "Wrap long lines"
preference, which the pane and the sheet share. The pane also shows the session and the time elapsed
since the previous visible entry. Elapsed times, both there and in the list, are measured between
neighboring visible entries.

### Localization

All viewer UI text lives in `strings.xml` under `pnv_`-prefixed names. To translate it, add a
`values-xx/strings.xml` with the same names to your app. To change the wording, override a string in
your own `values/`. Shared exit details and traces use the device language too. Log content is never
translated, and error details from an exception's message appear as the system reports them.

### Keeping the viewer out of release

If you add only the viewer, with `debugImplementation`, keep every reference to the library in
`src/debug/`. When production code needs to open a debug menu, go through a small interface or a
variant-specific entry point, with a no-op implementation in `src/release/`. Your release build then
has none of the library's classes, manifest provider, or resources.

If you also add `logviewer-report`, release builds contain core and the report screen, and still
nothing from the developer viewer. The [`:sample`](sample) app shows this setup.

## Capture logs

By default, logs stay in memory, which keeps the newest 1,000 entries. Turn on
`persistAcrossCrashes` to also write them to the app's private, non-backed-up storage, where capture
keeps at most two 1 MiB segments for each of the three newest process sessions. If the disk fails, the
in-memory store keeps working and the Status tab shows the error. Persistence covers process crashes,
not a device losing power.

Storage initializes in the background. Building the capture starts this, even before `install()`, and
neither call does disk I/O on the calling thread. Logs written in the meantime are buffered and then
flushed in order, so a crash before initialization finishes can lose them. The buffer holds up to 2
MiB of encoded entries. If it fills, the oldest are dropped and the Status tab says so.

Once storage is ready, each entry is written to the open journal file before Timber returns, which
adds a little latency on the calling thread. By default only Error and higher entries are also forced
to storage (`fsync`). A process crash doesn't need that, because the operating system already has the
data. Use `.journalSync(JournalSyncPolicy.EVERY_ENTRY)` to force every entry, or `NEVER` to skip it.

Messages and throwable traces are each limited to 12,000 characters and marked when truncated. If a
crash leaves a half-written record at the end, it's discarded and the complete records before it stay
readable.

### Redaction

`StandardLogRedactor` covers URLs, common credential fields, cookies, Bearer and Basic values, email
addresses, and UUIDs. The report screen applies it by default. Capture doesn't, so pass
`StandardLogRedactor::redact` to the builder as shown above, or your text is stored unchanged.

Redaction runs on messages, stack traces, and tags before anything reaches memory or disk. Pattern
matching can't catch every sensitive value, so avoid logging secrets, and write your own callback if
your app needs more. Keep it fast, and don't log through Timber from inside it, which would recurse.
If it throws, the affected field becomes `<redaction failed>`.

Share sends the captured entries through an app-private temporary file and a non-exported
`FileProvider`, and only when the user asks.

If you don't set a callback, the choice is `RedactionOption.NOT_SPECIFIED` and the Status tab warns
that redaction isn't configured. To keep log text unchanged without the warning, use
`.redact(RedactionOption.NO_REDACTION)`. Calling `.redact(RedactionOption.NOT_SPECIFIED)` or
`.redact(null)` brings the warning back. The last `redact` call wins, replacing any earlier callback
or opt-out.

The viewer also remembers one UI preference, whether long lines wrap in the entry details, in a
private `SharedPreferences` file named `pnv_logviewer`. It never stores log content there.

## Process exits

From Android 11 (API 30), the Status tab also lists the exits Android recorded for the app
(`ApplicationExitInfo`). For each one you see when and why the process ended, what that reason means,
where the app was (on screen, running a foreground service, or in the background), Android's own
description, and the memory it sampled. A process can't record its own death, so these all belong to
earlier sessions. Read them next to the persisted logs of the session that died. On older Android
versions the section says it's unavailable.

Some exits are flagged. By default these are memory-limit kills, crashes, native crashes and ANRs.
While one is pending, the Status tab title shows a warning icon and the exit gets a card with a
Dismiss button. Dismissing stores the newest reviewed exit's timestamp in the same `pnv_logviewer`
preferences, so it stays dismissed after a restart.

Tracking is on by default. It only queries the system, so it plants no Timber tree and collects nothing.
Descriptions go through the capture's `redact` callback. Configure or turn it off on the builder:

```kotlin
TimberLogCapture.Builder(this)
  .processExits { alertOn(setOf(ExitReason.MemoryLimit)).maxExits(32) }
  .build()

TimberLogCapture.Builder(this).processExits(enabled = false).build()
```

For host badges, collect the non-null `capture.warnings` flow with Compose's lifecycle-aware
collector (add `androidx.lifecycle:lifecycle-runtime-compose` to the host):

```kotlin
val warnings by capture.warnings.collectAsStateWithLifecycle()
BadgedBox(badge = { if (warnings.hasWarnings) Badge { Text("${warnings.totalCount}") } }) {
  Icon(Icons.Outlined.BugReport, contentDescription = "Logs")
}
```

This is a `StateFlow<LogWarnings>` for Compose or ordinary coroutine collectors. `warnings.warnings`
is a list of `LogWarning(type, count)` values with nonzero counts; currently the enum type is
`WarningType.PendingProcessExit`. Future versions may add categories, so handle unknown enum values
with a fallback when presenting them. WARN and ERROR log lines and optional configuration advice
don't count. Neither do disabled tracking, unsupported platforms, or a history that is still loading
or failed to load. Use `capture.processExits?.state` if you need to tell those apart. `processExits.acknowledge()` clears pending warnings and persists that choice. Refreshing
history updates the summary automatically. Apps that bring their own `LogSource` can collect
`ProcessExitHistory.warnings` in the same way.

`capture.processExits` remains available for integrations that need the full history, raw platform
fields or trace streams. Its `state` is a `StateFlow<ProcessExitState>`.

Tap an exit for its details sheet:
- Android's description and the exit status (an exit code, or the signal, such as `Signal 9 (SIGKILL)`).
- The memory sampled at exit, and the process name and PID.
- For ANRs on Android 17 and later, the ANR type, the timeout that was hit, and whether the user could see the hang.
- The log session the process was running, with a button to open its logs while the viewer still keeps them, and the app's note.

Some data is easier to read on a computer, so you share it instead:
- Share trace appears when Android kept a trace. It sends an ANR's thread dump as `anr-<time>-<unique>.txt`, or a native crash tombstone (Android 12+) as `tombstone-<time>-<unique>.pb`. The tombstone is a protobuf following AOSP's [`tombstone.proto`](https://android.googlesource.com/platform/system/core/+/refs/heads/main/debuggerd/proto/tombstone.proto). Read it with AOSP's `pbtombstone`, or with `protoc --decode=Tombstone tombstone.proto < tombstone.pb`. Android keeps traces in a shared buffer, so an older one may already be gone.
- Share details sends every field as `exit-<time>-<unique>.txt`, with an ANR dump appended. If the linked session is still kept, you can include all its retained logs in the same file. Search and level filters do not affect these logs.

ANR dumps and native tombstones are raw platform diagnostics, and the redactor doesn't touch them.
That applies to `openTrace`, Share trace, and the ANR dump appended by Share details, so any of these
can contain sensitive data even with log redaction on.

Both use the same share chooser and app-private export folder as Share for logs.
`processExits.openTrace(exit)` gives host apps the same trace stream.

To link exits to log sessions, `install()` tags the process with the capture's session ID through
`ActivityManager.setProcessStateSummary`. Add a short note with
`capture.setExitNote("model: Voz")`; it is redacted and cut to fit Android's 128-byte limit. Android
throttles these writes, so set the note when the state changes, and keep personal data out of it.
Android keeps one summary per process, so an app that writes its own turns the link off with
`.linkExitsToSessions(false)`; its bytes show as text or hex through the history redactor.
Disabling process-exit tracking also disables session linking, regardless of builder-call order.
App notes are redacted only when written and retain that policy when read in later captures.

Call `refresh()` to read the history again. An app that brings its own `LogSource` builds a
history with `ProcessExitHistory.Builder(context)` and passes it to
`LogViewer(source, onBack, processExits = history)`.

Android 17's memory limiter is documented as `REASON_OTHER` with a description starting
`MemoryLimiter:`, but Android 17 builds record reason 17 ("SYSTEM MEMORY LIMIT EXCEEDED", described
as `[KILL PID] kill`), which the public SDK doesn't define. Both count as `ExitReason.MemoryLimit`;
reason 17 only from Android 17, since it means nothing documented on older releases.

To produce one, check that the device runs the limiter with `adb shell am memory-limiter status`; it
must report `enabled`. Some Android 17 builds ship without its config and report `disabled`, which a
`user` build can't change; use an Android 17 AVD with a Google APIs image instead. Then cap the
app's process and use it until Android stops it:

```sh
adb shell am memory-limiter manual -p $(adb shell pidof com.example.app) 300MB
```

Crossing the cap first only throttles the process; the kill comes once its anonymous memory plus
swap goes well past it, so lower the cap if nothing happens. `adb shell logcat -s MemoryLimiter`
shows the kill. The cap lasts for that process only.

## Custom log sources

Implement `LogSource` to plug in your app's own in-memory or persistent Timber store. Supply immutable
session and entry snapshots, `capabilities` and `health` state flows, and a `changes` flow if new
entries should appear automatically. Return `null` for `changes` if the viewer should offer only
manual refresh. `LogEntry.id` must be unique and increasing within each session so list rows and
Follow remain stable. Set `canClear = false` for a read-only source. Set
`throwableStackTrace` when a source has separate exception details; in that case, keep the trace
out of `message`. Existing sources that include traces in `message` continue to display as supplied.

Status cannot inspect arbitrary Timber trees. For an external source it reports persistence and
redaction as claims made by the host app and displays any read or write errors the adapter exposes.
An external source can declare an intentional opt-out with
`LogCapabilities(redactionConfigured = false, redactionOption = RedactionOption.NO_REDACTION, …)`.
The viewer uses the host's `MaterialTheme` and doesn't depend on Lazulite or AltSea styles.

### Check your implementation

An app that keeps its own log store can implement `LogSource` and check it from a unit test with
`LogSourceContract`. It needs no test-framework dependency and fails with an `AssertionError`
naming the broken rule: unique sessions, entries oldest first with increasing IDs, immutable
snapshots, and either a `changes` emission or a working manual refresh when `changes` is null.

```kotlin
LogSourceContract.verify(source = MyLogSource(store), emitEntry = { store.add(entry("new")) })
```

## Try the sample

Run `./gradlew testDebugUnitTest :sample:assembleDebug :sample:assembleRelease`, then install and
launch the debug sample.

1. On the home screen, toggle Share, Clear logs, LocalSend, and process exit history. The choices
   survive rotation and coming back from the viewer. The LocalSend toggle needs LocalSend installed.
2. Generate some logs, open Logs, and try search, severity chips, Follow, share, and Status.
3. Tap "Crash app to test recovery", relaunch the sample, open Logs, and select the previous session.
4. Tap "Report a problem" to try the end-user screen. It sends nothing.

The sample's release variant has the report screen and no developer viewer.

For R8 integration coverage, see [Testing the optimized sample](docs/r8-testing.md).

For local development against this repository instead of the published artifacts, add a composite
build to the host's `settings.gradle.kts`:

```kotlin
includeBuild("../pnv-in-app-logs-viewer")
```

## Upgrading

### To 0.17.0

- The library is split into `logviewer-core`, `logviewer` and `logviewer-report`. Kotlin packages
  are unchanged, and `logviewer` exposes core, so existing dependencies and imports keep working.
- `TimberLogCapture.Builder.viewerOptions(...)` is gone, so that capture no longer depends on
  Compose. Pass `options` to `LogViewer` instead.
- `LogExport` moved to `logviewer-core`, and core no longer brings Compose with it.

### To 0.14.0

0.14.0 builds with Kotlin 2.5.0 and Compose BOM 2026.12.00. Apps that include the viewer must
compile against Android API 37.1 or later. The viewer's own API is unchanged.

### API changes in 0.13.0

This release narrows the public API, which can still change before 1.0. Replace direct
`TimberLogCapture(...)` construction with `TimberLogCapture.Builder(context)…build()`. The clock
override is now only for internal tests.
For badges, replace `state.pendingExits.isNotEmpty()` with `capture.warnings` as shown above.
Advanced history consumers can read `(state as? ProcessExitState.Loaded)?.pending.orEmpty()`.

Viewer-only types and helpers (`LogLevel`, `LogFilter`, `matches`, `formatLogEntries`, `StatusMessage`,
`statusMessages`, and formatted exit labels/text) are now internal. To get the viewer's text format,
use the custom export callback. For custom UI, use the platform priority constants and raw exit
fields. The default alert set is internal too, so pick reasons with `alertOn(setOf(...))`.
The log-source contract and its data models, redactor, capture lifecycle, process-exit configuration,
history, acknowledgement and trace access remain public for custom integrations.

## Versioning

The library uses [Semantic Versioning](https://semver.org/spec/v2.0.0.html). Every change set
bumps `PNV_VERSION` in `gradle.properties`, which all three artifacts share, and keeps the dependency
examples above in sync. While the API is
pre-1.0, bump MINOR for new features or breaking changes and PATCH for fixes, documentation, or
tooling. From 1.0 onward, bump MAJOR for breaking API changes, MINOR for compatible features, and
PATCH for fixes, documentation, or tooling.
Use the highest applicable bump when a change set contains more than one kind of change.

The library modules build with Kotlin's [explicit API mode](https://kotlinlang.org/docs/whatsnew14.html#explicit-api-mode-for-library-authors)
(`kotlin { explicitApi() }`), so every public declaration must carry an explicit visibility
modifier. Nothing becomes public API by accident, which matters under the versioning policy above.

The project builds with AGP 9.5.3, Kotlin 2.5.0, Compose BOM 2026.12.00 and Java 17 bytecode.

## Publish a release

Follow the step-by-step [Maven Central release guide](docs/release.md). Only the three library
release AARs are published. The project is licensed under [Apache 2.0](LICENSE).
