package com.pedronveloso.logviewer

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * One log emission. [message] can contain trace text when its formatting differs from
 * [throwableStackTrace].
 */
@Immutable
public data class LogEntry(
  public val id: Long,
  public val sessionId: String,
  public val timestampMillis: Long,
  public val priority: Int,
  public val tag: String?,
  public val message: String,
  public val throwableStackTrace: String? = null,
)

@Immutable
public data class LogSession(
  public val id: String,
  public val startedAtMillis: Long,
  public val isCurrent: Boolean,
)

/** Choice for logs without a redaction callback. Both options leave log text unchanged. */
public enum class RedactionOption {
  /** No choice was made; Status warns that redaction is missing. */
  NOT_SPECIFIED,
  /** The developer intentionally opted out; Status shows no redaction warning. */
  NO_REDACTION,
}

/** For external sources, these are claims supplied by the host app. */
@Immutable
public data class LogCapabilities(
  public val hasInMemoryLogs: Boolean,
  public val persistsAcrossCrashes: Boolean,
  public val hasLiveUpdates: Boolean,
  public val redactionConfigured: Boolean,
  public val isLibraryCapture: Boolean = false,
  public val canClear: Boolean = true,
  /** Used when [redactionConfigured] is false. */
  public val redactionOption: RedactionOption = RedactionOption.NOT_SPECIFIED,
)

/** Observable integration health. Null [installed] means the host did not provide this signal. */
@Immutable
public data class LogHealth(
  public val installed: Boolean? = null,
  public val readError: String? = null,
  public val writeError: String? = null,
  public val lastDiskWriteMillis: Long? = null,
  public val startupEntriesDropped: Boolean = false,
)

/**
 * Adapt an existing Timber store by implementing this interface. Return immutable snapshots; the
 * viewer does filtering itself. A null [changes] means that the viewer offers manual refresh.
 */
public interface LogSource {
  public val changes: Flow<Unit>?
  public val capabilities: StateFlow<LogCapabilities>
  public val health: StateFlow<LogHealth>

  public suspend fun sessions(): List<LogSession>

  public suspend fun entries(sessionId: String): List<LogEntry>

  public suspend fun clear(sessionId: String)
}
