package com.pedronveloso.logviewer

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp

@Composable
internal fun LogList(
  entries: List<LogEntry>,
  noEntries: Boolean,
  listState: LazyListState,
  compact: Boolean,
  selectedEntryKey: Pair<String, Long>?,
  onSelectEntry: (LogEntry) -> Unit,
) {
  if (entries.isEmpty()) {
    LogEmptyState(noEntries)
  } else {
    BoxWithConstraints(Modifier.fillMaxSize()) {
      val stackMetadata = shouldStackTabletMetadata(maxWidth, LocalDensity.current.fontScale)
      LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().testTag("log_list"),
        contentPadding = PaddingValues(LogListContentPadding),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        itemsIndexed(entries, key = { _, entry -> "${entry.sessionId}:${entry.id}" }) { index, entry
          ->
          val previousTimestamp = entries.getOrNull(index - 1)?.timestampMillis
          if (compact) {
            TabletLogRow(
              entry = entry,
              previousTimestamp = previousTimestamp,
              stackMetadata = stackMetadata,
              selected = (entry.sessionId to entry.id) == selectedEntryKey,
              onClick = { onSelectEntry(entry) },
            )
          } else {
            LogRow(entry, previousTimestamp, onClick = { onSelectEntry(entry) })
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LogViewerTopBar(
  showActions: Boolean,
  canClear: Boolean,
  canRefresh: Boolean,
  onBack: () -> Unit,
  onRefresh: () -> Unit,
  onShare: () -> Unit,
  onClear: () -> Unit,
  showShare: Boolean = true,
  onSave: (() -> Unit)? = null,
  exportAction: ExportAction? = null,
  exporting: Boolean = false,
  onCustomExport: () -> Unit = {},
  selectedTab: Int? = null,
  onSelectTab: (Int) -> Unit = {},
  pendingExits: Int = 0,
) {
  val goBack = stringResource(R.string.pnv_go_back)
  val refreshLogs = stringResource(R.string.pnv_refresh_logs)
  val shareLogs = stringResource(R.string.pnv_share_visible_logs)
  val saveLogs = stringResource(R.string.pnv_save_visible_logs)
  val clearLogs = stringResource(R.string.pnv_clear_logs)
  TopAppBar(
    title = {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.pnv_logs), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (selectedTab != null) {
          LogViewerTabs(
            selectedTab,
            onSelectTab,
            Modifier.padding(start = 24.dp).width(240.dp),
            pendingExits = pendingExits,
          )
        }
      }
    },
    navigationIcon = {
      IconButton(
        onClick = onBack,
        modifier = Modifier.semantics { contentDescription = goBack },
      ) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
      }
    },
    actions = {
      if (showActions) {
        if (canRefresh) {
          IconButton(
            onClick = onRefresh,
            modifier =
              Modifier.testTag("refresh_logs").semantics { contentDescription = refreshLogs },
          ) {
            Icon(Icons.Default.Refresh, contentDescription = null)
          }
        }
        if (showShare) {
          IconButton(
            onClick = onShare,
            enabled = !exporting,
            modifier = Modifier.semantics { contentDescription = shareLogs },
          ) {
            Icon(Icons.Default.Share, contentDescription = null)
          }
        }
        if (onSave != null) {
          IconButton(
            onClick = onSave,
            enabled = !exporting,
            modifier = Modifier.semantics { contentDescription = saveLogs },
          ) {
            Icon(Icons.Default.Save, contentDescription = null)
          }
        }
        if (exportAction != null) {
          IconButton(
            onClick = onCustomExport,
            enabled = !exporting,
            modifier = Modifier.semantics { contentDescription = exportAction.contentDescription },
          ) {
            exportAction.icon()
          }
        }
        if (canClear) {
          IconButton(
            onClick = onClear,
            modifier = Modifier.semantics { contentDescription = clearLogs },
          ) {
            Icon(Icons.Default.DeleteSweep, contentDescription = null)
          }
        }
      }
    },
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LogViewerTabs(
  selectedTab: Int,
  onSelectTab: (Int) -> Unit,
  modifier: Modifier = Modifier,
  pendingExits: Int = 0,
) {
  val showLogs = stringResource(R.string.pnv_show_logs)
  val showStatus =
    if (pendingExits > 0) {
      pluralStringResource(R.plurals.pnv_show_status_with_exits, pendingExits, pendingExits)
    } else {
      stringResource(R.string.pnv_show_status)
    }
  PrimaryTabRow(selectedTabIndex = selectedTab, modifier = modifier) {
    Tab(
      selected = selectedTab == 0,
      onClick = { onSelectTab(0) },
      text = { Text(stringResource(R.string.pnv_logs)) },
      modifier = Modifier.testTag("logs_tab").semantics { contentDescription = showLogs },
    )
    Tab(
      selected = selectedTab == 1,
      onClick = { onSelectTab(1) },
      text = {
        Row(verticalAlignment = Alignment.CenterVertically) {
          if (pendingExits > 0) {
            Icon(
              Icons.Outlined.WarningAmber,
              contentDescription = null,
              tint = problemColor(),
              modifier = Modifier.padding(end = 6.dp).size(18.dp).testTag("status_tab_warning"),
            )
          }
          Text(stringResource(R.string.pnv_status))
        }
      },
      modifier = Modifier.testTag("status_tab").semantics { contentDescription = showStatus },
    )
  }
}

@Composable
internal fun SessionSelector(
  sessions: List<LogSession>,
  selectedSessionId: String?,
  onSelectSession: (LogSession) -> Unit,
  modifier: Modifier = Modifier,
) {
  var sessionMenu by remember { mutableStateOf(false) }
  Box(modifier) {
    val selected = sessions.firstOrNull { it.id == selectedSessionId }
    val selectorDescription =
      when {
        selected == null -> stringResource(R.string.pnv_select_session)
        selected.isCurrent -> stringResource(R.string.pnv_select_session_current)
        else ->
          stringResource(
            R.string.pnv_select_session_previous,
            formatSessionDate(selected.startedAtMillis),
          )
      }
    TextButton(
      onClick = { sessionMenu = true },
      modifier =
        Modifier.testTag("session_selector").semantics {
          contentDescription = selectorDescription
        },
    ) {
      Text(
        if (selected?.isCurrent == true) stringResource(R.string.pnv_session_button_current)
        else
          stringResource(
            R.string.pnv_session_button_previous,
            selected?.startedAtMillis?.let(::formatSessionDate).orEmpty(),
          ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    DropdownMenu(expanded = sessionMenu, onDismissRequest = { sessionMenu = false }) {
      sessions.forEach { session ->
        val itemDescription =
          if (session.isCurrent) stringResource(R.string.pnv_select_current_session)
          else
            stringResource(
              R.string.pnv_select_session_from,
              formatSessionDate(session.startedAtMillis),
            )
        DropdownMenuItem(
          modifier =
            Modifier.testTag("session_${session.id}").semantics {
              contentDescription = itemDescription
            },
          text = {
            Text(
              if (session.isCurrent) stringResource(R.string.pnv_current_session)
              else formatSessionDate(session.startedAtMillis),
            )
          },
          onClick = {
            onSelectSession(session)
            sessionMenu = false
          },
        )
      }
    }
  }
}

@Composable
internal fun LogSearchField(
  query: String,
  onQueryChange: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val clearDescription = stringResource(R.string.pnv_clear_filter_text)
  OutlinedTextField(
    value = query,
    onValueChange = onQueryChange,
    label = { Text(stringResource(R.string.pnv_filter_label)) },
    trailingIcon =
      if (query.isNotEmpty()) {
        {
          TextButton(
            onClick = { onQueryChange("") },
            modifier =
              Modifier.testTag("clear_log_search").semantics {
                contentDescription = clearDescription
              },
          ) {
            Text(stringResource(R.string.pnv_clear))
          }
        }
      } else null,
    singleLine = true,
    modifier = modifier.testTag("log_search"),
  )
}

@Composable
internal fun LogFilterRow(
  selectedLevel: LogLevel,
  warningCount: Int,
  errorCount: Int,
  follow: Boolean,
  canFollow: Boolean,
  onSelectLevel: (LogLevel) -> Unit,
  onFollowChange: (Boolean) -> Unit,
  fullLevelNames: Boolean = false,
  showFollow: Boolean = true,
) {
  val chips: @Composable () -> Unit = {
    LogLevel.entries.forEach { level ->
      LogLevelChip(level, selectedLevel, warningCount, errorCount, fullLevelNames, onSelectLevel)
    }
  }
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (fullLevelNames) {
      FlowRow(
        modifier = Modifier.weight(1f),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = { chips() },
      )
    } else {
      Row(
        Modifier.weight(1f).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        chips()
      }
    }
    if (showFollow) {
      FollowChip(follow, canFollow, onFollowChange, Modifier.padding(start = 8.dp))
    }
  }
}

@Composable
private fun LogLevelChip(
  level: LogLevel,
  selectedLevel: LogLevel,
  warningCount: Int,
  errorCount: Int,
  fullLevelNames: Boolean,
  onSelectLevel: (LogLevel) -> Unit,
) {
  val count =
    when (level) {
      LogLevel.WARN -> warningCount
      LogLevel.ERROR -> errorCount
      else -> null
    }
  val levelName = stringResource(level.nameRes)
  val label = if (fullLevelNames) levelName else level.shortLabel
  val description =
    if (count == null) stringResource(R.string.pnv_filter_level, levelName)
    else
      pluralStringResource(
        R.plurals.pnv_filter_level_with_count,
        count,
        levelName,
        cappedCount(count),
        levelName.lowercase(),
      )
  FilterChip(
    selected = selectedLevel == level,
    onClick = { onSelectLevel(level) },
    label = {
      Text(
        if (count == null) label else "$label ${cappedCount(count)}",
        maxLines = 1,
        softWrap = false,
        color =
          if (level == LogLevel.WARN || level == LogLevel.ERROR) levelColor(level)
          else Color.Unspecified,
      )
    },
    modifier =
      Modifier.testTag("level_${level.name}").semantics { contentDescription = description },
  )
}

@Composable
internal fun FollowChip(
  follow: Boolean,
  canFollow: Boolean,
  onFollowChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  val followDescription = stringResource(R.string.pnv_follow_description)
  val followState =
    stringResource(
      when {
        !canFollow -> R.string.pnv_follow_unavailable
        follow -> R.string.pnv_state_on
        else -> R.string.pnv_state_off
      },
    )
  FilterChip(
    selected = follow,
    onClick = { onFollowChange(!follow) },
    enabled = canFollow,
    label = { Text(stringResource(R.string.pnv_follow)) },
    leadingIcon = { Icon(Icons.Default.VerticalAlignBottom, contentDescription = null) },
    modifier =
      modifier.testTag("follow_logs").semantics {
        contentDescription = followDescription
        stateDescription = followState
      },
  )
}

@Composable
private fun LogEmptyState(noEntries: Boolean) {
  Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Text(
      stringResource(if (noEntries) R.string.pnv_no_entries else R.string.pnv_no_matching_entries),
    )
  }
}

@Composable
internal fun LogViewerPreviewTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(),
  ) {
    Surface(color = MaterialTheme.colorScheme.background) { content() }
  }
}

@PreviewLightDark
@Composable
private fun LogViewerTopBarPreview() {
  LogViewerPreviewTheme {
    Box(Modifier.width(420.dp)) {
      LogViewerTopBar(
        showActions = true,
        canClear = true,
        canRefresh = true,
        onBack = {},
        onRefresh = {},
        onShare = {},
        onSave = {},
        onClear = {},
      )
    }
  }
}

@PreviewLightDark
@Composable
private fun LogViewerTabsPreview() {
  LogViewerPreviewTheme {
    Box(Modifier.width(420.dp)) { LogViewerTabs(selectedTab = 0, onSelectTab = {}) }
  }
}

@PreviewLightDark
@Composable
private fun SessionSelectorPreview() {
  LogViewerPreviewTheme {
    SessionSelector(
      sessions = listOf(LogSession("current", 1_700_000_000_000L, true)),
      selectedSessionId = "current",
      onSelectSession = {},
    )
  }
}

@PreviewLightDark
@Composable
private fun LogSearchFieldPreview() {
  LogViewerPreviewTheme {
    Box(Modifier.width(420.dp)) { LogSearchField(query = "network", onQueryChange = {}) }
  }
}

@PreviewLightDark
@Composable
private fun LogFilterRowPreview() {
  LogViewerPreviewTheme {
    Box(Modifier.width(420.dp)) {
      LogFilterRow(
        selectedLevel = LogLevel.WARN,
        warningCount = 12,
        errorCount = 3,
        follow = true,
        canFollow = true,
        onSelectLevel = {},
        onFollowChange = {},
      )
    }
  }
}

@PreviewLightDark
@Composable
private fun NoEntriesPreview() {
  LogViewerPreviewTheme {
    Box(Modifier.width(420.dp).height(180.dp)) { LogEmptyState(noEntries = true) }
  }
}

@PreviewLightDark
@Composable
private fun NoMatchingEntriesPreview() {
  LogViewerPreviewTheme {
    Box(Modifier.width(420.dp).height(180.dp)) { LogEmptyState(noEntries = false) }
  }
}
