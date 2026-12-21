package com.pedronveloso.logviewer

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ExpandedLayoutMinWidth = 840.dp
private val FullLevelNamesMinWidth = 600.dp
private const val LOG_LIST_PANE_WEIGHT = 0.56f
private const val LOG_DETAILS_PANE_WEIGHT = 0.44f

/**
 * Host-themed, navigation-agnostic log viewer. Pass one source per installation. [processExits]
 * fills the Status tab's exit section; a library capture brings its own, and an app-provided source
 * can pass one built with [ProcessExitHistory.Builder].
 */
@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
public fun LogViewer(
  source: LogSource,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  processExits: ProcessExitHistory? = (source as? TimberLogCapture)?.processExits,
  options: LogViewerOptions =
    (source as? TimberLogCapture)?.viewerOptions ?: LogViewerOptions.Default,
) {
  val capabilities by source.capabilities.collectAsState()
  val exitState = key(processExits) { processExits?.state?.collectAsState()?.value }
  val pendingExits = exitState?.pendingExits.orEmpty()
  val liveUpdates = capabilities.hasLiveUpdates && source.changes != null
  val effectiveCapabilities = capabilities.copy(hasLiveUpdates = liveUpdates)
  val health by source.health.collectAsState()
  val context = LocalContext.current
  val resources = LocalResources.current
  val scope = rememberCoroutineScope()
  var tab by rememberSaveable { mutableIntStateOf(0) }
  var sessions by remember(source) { mutableStateOf<List<LogSession>>(emptyList()) }
  var selectedSession by rememberSaveable(source) { mutableStateOf<String?>(null) }
  var allEntries by remember(source) { mutableStateOf<List<LogEntry>>(emptyList()) }
  var filter by
    rememberSaveable(
      stateSaver =
        listSaver(
          save = { listOf(it.minimumLevel.name, it.query) },
          restore = { LogFilter(LogLevel.valueOf(it[0]), it[1]) },
        ),
    ) {
      mutableStateOf(LogFilter())
    }
  var follow by rememberSaveable(source) { mutableStateOf(true) }
  var refresh by remember { mutableIntStateOf(0) }
  var error by remember { mutableStateOf<String?>(null) }
  var exporting by remember { mutableStateOf(false) }
  // The picker can outlive the activity. Save the cache filename instead of the log contents.
  var pendingSave by rememberSaveable { mutableStateOf<String?>(null) }
  var saving by remember { mutableStateOf(false) }
  val saveFeedback = remember { SnackbarHostState() }
  fun showSaveFeedback(message: Int) {
    scope.launch {
      saveFeedback.currentSnackbarData?.dismiss()
      saveFeedback.showSnackbar(resources.getString(message))
    }
  }
  val saveLauncher =
    if (LocalActivityResultRegistryOwner.current != null) {
      val contract = remember { ActivityResultContracts.CreateDocument(LOG_EXPORT_MIME_TYPE) }
      rememberLauncherForActivityResult(contract) { destination ->
        val fileName = pendingSave ?: return@rememberLauncherForActivityResult
        val completion = completeLogSave(context, fileName, destination)
        pendingSave = null
        saving = true
        scope.launch {
          try {
            completion.await()
            if (destination != null) showSaveFeedback(R.string.pnv_save_complete)
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            showSaveFeedback(R.string.pnv_error_save)
          } finally {
            saving = false
          }
        }
      }
    } else {
      null
    }
  // A key rather than the exit, so the open sheet survives rotation without serializing it.
  var selectedExitKey by rememberSaveable(processExits) { mutableStateOf<String?>(null) }
  val selectedExit =
    (exitState as? ProcessExitState.Loaded)?.exits?.firstOrNull { it.key == selectedExitKey }
  // Save selection identifiers rather than serializing log entries or traces.
  var selectedEntryKey by
    rememberSaveable(
      source,
      stateSaver =
        listSaver<Pair<String, Long>?, Any>(
          save = { key -> key?.let { listOf(it.first, it.second) }.orEmpty() },
          restore = { if (it.isEmpty()) null else it[0] as String to it[1] as Long },
        ),
    ) {
      mutableStateOf<Pair<String, Long>?>(null)
    }
  val selectedEntry = allEntries.firstOrNull { (it.sessionId to it.id) == selectedEntryKey }
  val preferences = remember(context) { LogViewerPreferences(context) }
  var wrapLines by remember { mutableStateOf(false) }
  LaunchedEffect(preferences) {
    wrapLines = withContext(Dispatchers.IO) { preferences.wrapLongLines }
  }
  val listState = rememberLazyListState()
  val isDragged by listState.interactionSource.collectIsDraggedAsState()
  val filtered = remember(allEntries, filter) { allEntries.filter { it.matches(filter) } }
  fun runLogExport(
    onFailure: (Exception) -> Unit = {
      error = it.message ?: resources.getString(R.string.pnv_error_export)
    },
    export: suspend (List<LogEntry>) -> Unit,
  ) {
    if (exporting || pendingSave != null || saving) return
    exporting = true
    val snapshot = filtered.toList()
    scope.launch {
      try {
        export(snapshot)
        error = null
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        onFailure(failure)
      } finally {
        exporting = false
      }
    }
  }
  val saveLogs: (() -> Unit)? =
    if (saveLauncher != null && options.showSaveButton) {
      {
        runLogExport(onFailure = { showSaveFeedback(R.string.pnv_error_save) }) { snapshot ->
          val file = prepareLogExportFile(context, snapshot)
          pendingSave = file.name
          try {
            saveLauncher.launch(logExportName())
          } catch (failure: Exception) {
            pendingSave = null
            completeLogSave(context, file.name, null).await()
            throw failure
          }
        }
      }
    } else {
      null
    }
  val warningCount =
    remember(allEntries) { allEntries.count { it.priority == LogLevel.WARN.priority } }
  val errorCount =
    remember(allEntries) { allEntries.count { it.priority == LogLevel.ERROR.priority } }
  val canFollow =
    liveUpdates && sessions.firstOrNull { it.id == selectedSession }?.isCurrent == true

  LaunchedEffect(source, selectedSession, refresh) {
    suspend fun reload() {
      runCatching {
        withContext(Dispatchers.IO) {
          val available = source.sessions()
          val chosen =
            selectedSession?.takeIf { id -> available.any { it.id == id } }
              ?: available.firstOrNull { it.isCurrent }?.id
              ?: available.firstOrNull()?.id
          Triple(available, chosen, chosen?.let { source.entries(it) }.orEmpty())
        }
      }
        .onSuccess { (available, chosen, entries) ->
          sessions = available
          if (selectedSession != chosen) {
            selectedSession = chosen
            selectedEntryKey = null
          }
          if (entries.none { (it.sessionId to it.id) == selectedEntryKey }) {
            selectedEntryKey = null
          }
          allEntries = entries
          error = null
        }
        .onFailure {
          if (it is CancellationException) throw it
          error = it.message ?: resources.getString(R.string.pnv_error_load)
        }
    }
    reload()
    source.changes?.sample(250.milliseconds)?.collect { reload() }
  }

  LaunchedEffect(listState, isDragged) {
    if (isDragged)
      snapshotFlow { listState.firstVisibleItemIndex }
        .collect {
          val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
          if (lastVisible != null && lastVisible < listState.layoutInfo.totalItemsCount - 2)
            follow = false
        }
  }
  LaunchedEffect(selectedSession, filtered.lastOrNull()?.id, follow, tab) {
    if (tab == 0 && follow && filtered.isNotEmpty()) {
      listState.animateScrollToItem(filtered.lastIndex)
    }
  }

  BoxWithConstraints(modifier) {
    val expanded = maxWidth >= ExpandedLayoutMinWidth
    val fullLevelNames = maxWidth >= FullLevelNamesMinWidth
    val onWrapLinesChange: (Boolean) -> Unit = {
      wrapLines = it
      preferences.wrapLongLines = it
    }
    val onSelectEntry: (LogEntry) -> Unit = {
      val key = it.sessionId to it.id
      if (selectedEntryKey != key) {
        selectedEntryKey = key
        follow = false
      }
    }
    Scaffold(
      snackbarHost = { SnackbarHost(saveFeedback) },
      topBar = {
        LogViewerTopBar(
          showActions = tab == 0,
          canClear = options.showClearButton && capabilities.canClear && selectedSession != null,
          showShare = options.showShareButton,
          exportAction = options.exportAction,
          exporting = exporting || pendingSave != null || saving,
          onCustomExport = {
            options.exportAction?.let { action ->
              runLogExport { action.onExport(prepareLogExport(context, it)) }
            }
          },
          onSave = saveLogs,
          onBack = onBack,
          canRefresh = !liveUpdates,
          onRefresh = { refresh++ },
          onShare = {
            runLogExport { snapshot ->
              val export = prepareLogExport(context, snapshot)
              launchShare(
                context,
                export.file,
                export.mimeType,
                "logs",
                resources.getString(R.string.pnv_share_logs_chooser),
              )
            }
          },
          onClear = {
            selectedSession?.let { sessionId ->
              scope.launch {
                runCatching { source.clear(sessionId) }
                  .onSuccess {
                    if (selectedEntryKey?.first == sessionId) selectedEntryKey = null
                    refresh++
                  }
                  .onFailure { error = it.message ?: resources.getString(R.string.pnv_error_clear) }
              }
            }
          },
          selectedTab = if (expanded) tab else null,
          onSelectTab = { tab = it },
          pendingExits = pendingExits.size,
        )
      },
    ) { padding ->
      Column(Modifier.fillMaxSize().padding(padding)) {
        if (!expanded) {
          LogViewerTabs(
            selectedTab = tab,
            onSelectTab = { tab = it },
            pendingExits = pendingExits.size,
          )
        }
        error?.let {
          Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp))
        }
        if (tab == 1) {
          StatusContent(
            effectiveCapabilities,
            health,
            Modifier.fillMaxSize(),
            exitState = exitState,
            onDismissExits = { processExits?.let { scope.launch { it.acknowledge() } } },
            onSelectExit = { selectedExitKey = it.key },
          )
        } else {
          val onSelectSession: (LogSession) -> Unit = {
            if (selectedSession != it.id) {
              selectedEntryKey = null
              allEntries = emptyList()
            }
            selectedSession = it.id
            follow = it.isCurrent
          }
          if (expanded) {
            Row(
              Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              SessionSelector(
                sessions,
                selectedSession,
                onSelectSession,
                Modifier.widthIn(max = 240.dp),
              )
              LogSearchField(
                filter.query,
                { filter = filter.copy(query = it) },
                Modifier.weight(1f),
              )
              FollowChip(follow, canFollow, { follow = it })
            }
          } else {
            SessionSelector(
              sessions,
              selectedSession,
              onSelectSession,
              Modifier.padding(start = 16.dp, top = 8.dp),
            )
            LogSearchField(
              filter.query,
              { filter = filter.copy(query = it) },
              Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
          }
          LogFilterRow(
            selectedLevel = filter.minimumLevel,
            warningCount = warningCount,
            errorCount = errorCount,
            follow = follow,
            canFollow = canFollow,
            onSelectLevel = { filter = filter.copy(minimumLevel = it) },
            onFollowChange = { follow = it },
            fullLevelNames = fullLevelNames,
            showFollow = !expanded,
          )
          Row(Modifier.fillMaxWidth().weight(1f)) {
            Column(
              if (expanded) Modifier.weight(LOG_LIST_PANE_WEIGHT) else Modifier.fillMaxWidth(),
            ) {
              Text(
                pluralStringResource(
                  R.plurals.pnv_entries_count,
                  allEntries.size,
                  filtered.size,
                  allEntries.size,
                ),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
              )
              LogList(
                entries = filtered,
                noEntries = allEntries.isEmpty(),
                listState = listState,
                compact = expanded,
                selectedEntryKey = selectedEntryKey,
                onSelectEntry = onSelectEntry,
              )
            }
            if (expanded) {
              VerticalDivider()
              val selectedIndex = filtered.indexOfFirst {
                (it.sessionId to it.id) == selectedEntryKey
              }
              LogDetailsPane(
                entry = selectedEntry,
                session = sessions.firstOrNull { it.id == selectedSession },
                previousTimestamp = filtered.getOrNull(selectedIndex - 1)?.timestampMillis,
                hiddenByFilters = selectedEntry != null && selectedIndex < 0,
                wrapLines = wrapLines,
                onWrapLinesChange = onWrapLinesChange,
                onFilterLikeThis = {
                  filter = filter.copy(query = selectedEntry?.tag.orEmpty())
                },
                modifier = Modifier.weight(LOG_DETAILS_PANE_WEIGHT).fillMaxSize(),
              )
            }
          }
        }
      }
    }
    if (tab == 1 && processExits != null) {
      selectedExit?.let { exit ->
        val sessionKept = sessions.any { it.id == exit.sessionId }
        var showIncludeLogs by
          rememberSaveable(source, processExits, exit.key, sessionKept) {
            mutableStateOf(false)
          }
        val shareDetails: (Boolean) -> Unit = { includeLogs ->
          showIncludeLogs = false
          scope.launch {
            runCatching {
              shareExitDetails(context, processExits, exit, source.takeIf { includeLogs })
            }
              .onFailure {
                if (it is CancellationException) throw it
                error = it.message ?: resources.getString(R.string.pnv_error_share_details)
              }
          }
        }
        ExitDetailsSheet(
          exit = exit,
          sessionKept = sessionKept,
          onOpenSession = {
            selectedExitKey = null
            selectedEntryKey = null
            if (selectedSession != exit.sessionId) allEntries = emptyList()
            selectedSession = exit.sessionId
            follow = false
            tab = 0
          },
          onShareTrace = {
            scope.launch {
              runCatching { shareExitTrace(context, processExits, exit) }
                .onFailure {
                  if (it is CancellationException) throw it
                  error = it.message ?: resources.getString(R.string.pnv_error_share_trace)
                }
            }
          },
          onShareDetails = {
            if (sessionKept) showIncludeLogs = true else shareDetails(false)
          },
          onDismiss = { selectedExitKey = null },
        )
        if (showIncludeLogs) {
          AlertDialog(
            onDismissRequest = { showIncludeLogs = false },
            title = { Text(stringResource(R.string.pnv_include_logs_title)) },
            text = { Text(stringResource(R.string.pnv_include_logs_message)) },
            confirmButton = {
              TextButton(onClick = { shareDetails(true) }) {
                Text(stringResource(R.string.pnv_include_logs))
              }
            },
            dismissButton = {
              TextButton(onClick = { shareDetails(false) }) {
                Text(stringResource(R.string.pnv_details_only))
              }
            },
            modifier = Modifier.testTag("include_session_logs_dialog"),
          )
        }
      }
    }
    if (!expanded && tab == 0) {
      selectedEntry?.let { entry ->
        LogDetailsSheet(
          entry = entry,
          wrapLines = wrapLines,
          onWrapLinesChange = onWrapLinesChange,
          onDismiss = { selectedEntryKey = null },
          onFilterLikeThis = {
            filter = filter.copy(query = entry.tag.orEmpty())
            selectedEntryKey = null
          },
        )
      }
    }
  }
}
