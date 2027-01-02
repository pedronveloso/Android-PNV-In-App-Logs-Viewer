# In-app log viewer

This is a library for viewing your Android app's [Timber](https://github.com/JakeWharton/timber) logs
on the device and getting them from your users, built with Compose and Material 3. With it you can:

- Browse, search, filter and share logs on the device
- Let users review their logs and send them to you
- [Keep logs across crashes](#capture-logs)
- [See why your app's processes ended](#process-exits) (Android 11+)
- [Redact](#redaction) tokens, email addresses and other sensitive values

| End-user report | Developer viewer: logs | Developer viewer: status |
| :---: | :---: | :---: |
| <img src="docs/images/report-light.png" alt="Send a report screen listing redacted log entries above a Send report button" width="240"> | <img src="docs/images/viewer-logs.png" alt="Developer viewer with search, severity filters and a list of log entries" width="240"> | <img src="docs/images/viewer-status.png" alt="Status tab with capture health and previous app exits" width="240"> |

## Modules

| Module | For | Add with | Ships in release? |
| --- | --- | --- | --- |
| `logviewer` | The developer viewer | `debugImplementation` | No |
| `logviewer-report` | The end-user report screen | `implementation` | Yes |
| `logviewer-core` | Capture and redaction only, or your own UI | `implementation` | Yes |

Both screens also accept [your own `LogSource`](#custom-log-sources). Nothing is collected until you
call `install()`, and the library never uses the network.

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

Both include `logviewer-core` and Timber, so add `logviewer-core` yourself only to use it alone. Keep
all versions the same.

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

Then log with Timber as usual, and keep `capture` where your screens can reach it. If you only use
the developer viewer, all of this belongs in `src/debug/` (see
[Keeping the viewer out of release](#keeping-the-viewer-out-of-release)).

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

Users see exactly which entries will be sent, can describe the problem, and press Send report.

| Light theme | Dark theme | Your colors |
| :---: | :---: | :---: |
| <img src="docs/images/report-light.png" alt="Report screen in a light theme" width="240"> | <img src="docs/images/report-dark.png" alt="Report screen in a dark theme" width="240"> | <img src="docs/images/report-brand.png" alt="Report screen using a teal app color scheme" width="240"> |

`onSend` is a `suspend` function on the main thread, so move blocking work to `Dispatchers.IO`.
Returning marks the report as sent, and throwing offers a retry. Leaving the screen cancels a send.

`LogReport` has the `entries`, a UTF-8 text `file` of them with its FileProvider `uri`, and the
`userNote` (up to 4,000 characters). The note isn't in the file and isn't redacted.

By default the report covers the current and previous sessions, read when the screen opens, and is
redacted with `StandardLogRedactor`. It never includes process exit history or platform traces.

| To change | Use | Default |
| --- | --- | --- |
| Colors, typography, shapes | The surrounding `MaterialTheme` | Inherited |
| Wording and translations | `pnv_report_` string resources | English |
| Intro area, for example a privacy link | `header` | `LogReportDefaults.Header()` |
| Title bar, or `{}` if the app has its own | `topBar` | `LogReportDefaults.TopBar(onBack)` |
| Note field | `showNoteField` | Shown |
| Sessions included | `sessions` | `ReportSessions.CurrentAndPrevious` |
| Redaction before display and send | `redact` | `StandardLogRedactor::redact` |

The screen uses your `MaterialTheme`, not XML themes. A View-based app can host it in a `ComposeView`
inside a [Compose theme](https://developer.android.com/develop/ui/compose/designsystems/views-to-compose).
With R8 obfuscation, tags inferred from class names are obfuscated and stack traces need the mapping
file. Tags set with `Timber.tag()` are unaffected.

## Developer viewer

Search, filter by severity, follow new entries, read exception traces, and share or save logs.

<img src="docs/images/viewer-tablet.png" alt="Developer viewer on a tablet, with the log list beside the details of an error" width="720">

```kotlin
LogViewer(source = capture, onBack = onBack)
```

### Toolbar actions

Share, Save and Clear are shown by default. Save uses Android's Save As picker, needs no storage
permission, and requires an AndroidX host such as `ComponentActivity`. Read-only sources have no
Clear button.

Use `LogViewerOptions.Builder` to hide buttons or add your own export action:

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

Every export contains the selected session's entries after search and level filters. The custom
callback is a suspend function on the UI coroutine, and leaving the viewer cancels it. Its file is in
private cache and deleted after a day, so copy it if you need it longer. When sending `uri` to another
app, set `FLAG_GRANT_READ_URI_PERMISSION` and include it in `ClipData` and `EXTRA_STREAM`.

The debug sample has a working example that sends logs to [LocalSend](https://localsend.org/) when
it's installed.

### Adaptive layout

The layout follows the width of the viewer, including in split screen:

| Width | Severity filters | Entry details |
| --- | --- | --- |
| Below 600 dp | Initial letters | Bottom sheet |
| 600 to 839 dp | Full names | Bottom sheet |
| 840 dp and up | Full names | Side pane |

Selecting an entry pauses Follow. Resuming it scrolls to new logs and keeps your selection open.

### Localization

UI strings are prefixed with `pnv_`. Add `values-xx/strings.xml` to translate them, or override them
in your own `values/`. Log content is never translated.

### Keeping the viewer out of release

With only `debugImplementation`, keep every reference to the library in `src/debug/`. If production
code needs to open a debug menu, use an interface with a no-op implementation in `src/release/`.
Release builds then contain none of the library, or with `logviewer-report`, only core and the report
screen. The [`:sample`](sample) app shows this setup.

## Capture logs

Memory holds the newest 1,000 entries. With `persistAcrossCrashes`, capture also writes to the app's
private, non-backed-up storage: up to two 1 MiB segments for each of the three newest process
sessions. This survives process crashes, not power loss.

- Storage starts in the background when you build the capture, with no disk I/O on the calling
  thread. Early entries are buffered (up to 2 MiB), so a crash before startup finishes can lose them.
- After that, each entry is written before Timber returns. Only Error and above are `fsync`ed; change
  this with `.journalSync(JournalSyncPolicy.EVERY_ENTRY)` or `NEVER`.
- Messages and traces are each truncated at 12,000 characters.
- Dropped entries and disk errors show on the Status tab.

### Redaction

`StandardLogRedactor` covers URLs, common credential fields, cookies, Bearer and Basic values, email
addresses and UUIDs. The report screen applies it by default, but capture only does if you pass it to
`.redact()`.

Redaction runs on messages, stack traces and tags before they reach memory or disk. Patterns can't
catch everything, so don't log secrets. A custom callback should be fast and must not log through
Timber. If it throws, the field becomes `<redaction failed>`.

Without a callback, the Status tab warns that redaction isn't configured. Use
`.redact(RedactionOption.NO_REDACTION)` to opt out without the warning. The last `redact` call wins.

## Process exits

From Android 11 (API 30), the Status tab lists the app's recorded exits (`ApplicationExitInfo`):
when and why each process ended, where the app was, Android's description and the sampled memory.
Memory-limit kills, crashes, native crashes and ANRs are flagged until you dismiss them.

Tracking is on by default and only queries the system. Descriptions go through the capture's `redact`
callback. To configure it or turn it off:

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

`capture.warnings` is a `StateFlow<LogWarnings>` that counts pending exits. Each `LogWarning` has a
`type` and `count`; handle unknown types, since more may be added.
`capture.processExits?.acknowledge()` clears them, and `capture.processExits?.state` exposes the full
history.

### Exit details

Tap an exit to see its description, status or signal, memory, process, ANR information (Android 17+)
and the linked log session.

- Share trace sends an ANR thread dump, or a native tombstone (Android 12+) as a protobuf you can read
  with `pbtombstone` or [`tombstone.proto`](https://android.googlesource.com/platform/system/core/+/refs/heads/main/debuggerd/proto/tombstone.proto).
- Share details sends every field, any ANR dump, and optionally the session's logs.

Traces are raw platform data and are not redacted, whether you get them from these buttons or from
`processExits.openTrace(exit)`.

To link exits to log sessions, `install()` uses `ActivityManager.setProcessStateSummary`. Add a short
note with `capture.setExitNote("model: Voz")`. It's redacted, limited to 128 bytes and throttled by
Android, so don't put personal data in it. If your app writes its own summary, call
`.linkExitsToSessions(false)`.

With your own `LogSource`, build a history with `ProcessExitHistory.Builder(context)` and pass it as
`LogViewer(source, onBack, processExits = history)`.

### Testing memory-limit kills

Android 17 reports these as `REASON_OTHER` with a `MemoryLimiter:` description, or as reason 17. Both
count as `ExitReason.MemoryLimit`. To trigger one, check that
`adb shell am memory-limiter status` reports `enabled` (a Google APIs AVD works), then cap your app
and use it until it's killed:

```sh
adb shell am memory-limiter manual -p $(adb shell pidof com.example.app) 300MB
```

Lower the cap if nothing happens. `adb shell logcat -s MemoryLimiter` shows the kill.

## Custom log sources

Implement `LogSource` to use your own log store:

- Return immutable snapshots of sessions and entries, with `LogEntry.id` unique and increasing within
  a session.
- Provide `capabilities` and `health` state flows, and a `changes` flow (`null` for manual refresh
  only).
- Set `canClear = false` if it's read-only.
- Put exception details in `throwableStackTrace` rather than `message`.

The Status tab shows persistence and redaction as your `capabilities` declare them.

### Check your implementation

Check it from a unit test with `LogSourceContract`. It needs no test framework and throws an
`AssertionError` naming the broken rule.

```kotlin
LogSourceContract.verify(source = MyLogSource(store), emitEntry = { store.add(entry("new")) })
```

## Try the sample

Run `./gradlew :sample:assembleDebug` and install the APK. It lets you generate logs, crash the app
to test recovery, and try both screens. The release variant has only the report screen. For R8
coverage, see [Testing the optimized sample](docs/r8-testing.md).

To develop against a local checkout, add this to your app's `settings.gradle.kts`:

```kotlin
includeBuild("../pnv-in-app-logs-viewer")
```

## Upgrading

### To 0.17.0

- The library is now `logviewer-core`, `logviewer` and `logviewer-report`. Existing dependencies and
  imports keep working.
- `TimberLogCapture.Builder.viewerOptions(...)` is gone. Pass `options` to `LogViewer`.
- `LogExport` moved to `logviewer-core`, which no longer brings Compose.

### To 0.14.0

Apps that include the viewer must compile against Android API 37.1 or later.

### To 0.13.0

- Create captures with `TimberLogCapture.Builder(context)…build()`. The clock override is internal.
- For badges, replace `state.pendingExits.isNotEmpty()` with `capture.warnings`. For the list, use
  `(state as? ProcessExitState.Loaded)?.pending.orEmpty()`.
- Viewer-only types and helpers (`LogLevel`, `LogFilter`, `matches`, `formatLogEntries`,
  `StatusMessage`, `statusMessages`, exit labels) and the default alert set are internal.

## Versioning

The library uses [Semantic Versioning](https://semver.org/spec/v2.0.0.html). Every change set bumps
`PNV_VERSION` in `gradle.properties`, shared by all three artifacts, and updates the dependency
examples above. Before 1.0, bump MINOR for features or breaking changes and PATCH for fixes, docs or
tooling. From 1.0, breaking changes bump MAJOR and features MINOR. Use the highest bump that applies.

Library modules use Kotlin's [explicit API mode](https://kotlinlang.org/docs/whatsnew14.html#explicit-api-mode-for-library-authors)
(`kotlin { explicitApi() }`), so every public declaration needs an explicit visibility modifier.

The project builds with AGP 9.5.3, Kotlin 2.5.0, Compose BOM 2026.12.00 and Java 17 bytecode.

## Publish a release

Follow the step-by-step [Maven Central release guide](docs/release.md). Only the three library
release AARs are published. The project is licensed under [Apache 2.0](LICENSE).
