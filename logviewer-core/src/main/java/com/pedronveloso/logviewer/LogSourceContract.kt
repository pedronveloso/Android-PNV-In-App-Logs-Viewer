package com.pedronveloso.logviewer

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Checks a [LogSource] against the rules [LogViewer] relies on, so an app-provided source can be
 * verified from its own unit tests. It has no test-framework dependency: a violated rule throws an
 * [AssertionError] naming the problem, which every JUnit-style runner reports as a failure.
 *
 * ```
 * @Test fun myStoreHonoursTheContract() = runTest {
 *   LogSourceContract.verify(
 *     source = MyLogSource(store),
 *     emitEntry = { store.add(entry("new entry")) },
 *   )
 * }
 * ```
 *
 * The rules, in the order they are checked:
 * - [LogSource.sessions] has unique IDs and at most one current session.
 * - [LogSource.entries] returns the entries of the asked session, oldest first, with strictly
 *   increasing IDs, and every entry's `sessionId` matches.
 * - Returned lists are snapshots: later logging never changes a list already handed out.
 * - [LogCapabilities.hasLiveUpdates] is only true when [LogSource.changes] is not null.
 * - Without [LogSource.changes], the viewer's manual refresh is a plain second call to
 *   [LogSource.entries], so new entries must show up there.
 * - With [LogSource.changes], a new entry must produce an emission.
 */
public object LogSourceContract {
  /**
   * @param source The source under test.
   * @param emitEntry Adds one entry to the current session, the way the app would log. Required for
   *   the snapshot, refresh and change checks; those are skipped when it is null.
   * @param verifyClear Also clears the current session and checks that only it is emptied. This
   *   destroys that session's logs, so use a test fixture. Skipped when the source reports
   *   [LogCapabilities.canClear] as false.
   * @param changeTimeoutMillis How long to wait for a [LogSource.changes] emission.
   */
  public suspend fun verify(
    source: LogSource,
    emitEntry: (suspend () -> Unit)? = null,
    verifyClear: Boolean = false,
    changeTimeoutMillis: Long = 2_000,
  ) {
    val sessions = source.sessions()
    check(sessions.map(LogSession::id).distinct().size == sessions.size) {
      "sessions() returned duplicate session IDs: ${sessions.map(LogSession::id)}"
    }
    check(sessions.count(LogSession::isCurrent) <= 1) {
      "sessions() marked more than one session as current"
    }
    sessions.forEach { checkEntries(source, it.id) }

    val capabilities = source.capabilities.value
    check(!capabilities.hasLiveUpdates || source.changes != null) {
      "capabilities.hasLiveUpdates is true but changes is null; the viewer will not follow"
    }

    val current = sessions.firstOrNull(LogSession::isCurrent)
    if (emitEntry != null && current != null) {
      checkSnapshotsAndUpdates(source, current.id, emitEntry, changeTimeoutMillis)
    }
    if (verifyClear && capabilities.canClear && current != null) {
      checkClear(source, sessions, current.id)
    }
  }

  private suspend fun checkEntries(source: LogSource, sessionId: String): List<LogEntry> {
    val entries = source.entries(sessionId)
    entries.forEach {
      check(it.sessionId == sessionId) {
        "entries($sessionId) returned entry ${it.id} that belongs to session ${it.sessionId}"
      }
    }
    entries.zipWithNext().forEach { (previous, next) ->
      check(next.id > previous.id) {
        "entries($sessionId) must be oldest first with strictly increasing IDs, " +
          "but ${next.id} follows ${previous.id}"
      }
    }
    return entries
  }

  private suspend fun checkSnapshotsAndUpdates(
    source: LogSource,
    sessionId: String,
    emitEntry: suspend () -> Unit,
    timeoutMillis: Long,
  ) {
    val before = checkEntries(source, sessionId)
    val frozen = before.toList()
    val changes = source.changes
    val probe = changes?.let(::ChangeProbe)
    try {
      probe?.arm()
      emitEntry()
      check(before == frozen) {
        "A list returned by entries() changed after a later entry was logged; " +
          "return immutable snapshots"
      }
      if (changes == null) {
        val refreshed = checkEntries(source, sessionId)
        check(refreshed.size > frozen.size) {
          "changes is null, so the viewer relies on manual refresh, but a second call to " +
            "entries() did not include the new entry"
        }
      } else {
        try {
          // Real time, so a test dispatcher's virtual clock cannot expire the wait early.
          withContext(Dispatchers.Default) { withTimeout(timeoutMillis) { probe?.await() } }
        } catch (timeout: TimeoutCancellationException) {
          throw AssertionError(
            "changes did not emit within $timeoutMillis ms of a new entry; Follow would stall",
            timeout,
          )
        }
        val refreshed = checkEntries(source, sessionId)
        check(refreshed.size > frozen.size) {
          "changes emitted but entries() did not include the new entry"
        }
      }
    } finally {
      probe?.close()
    }
  }

  private suspend fun checkClear(source: LogSource, sessions: List<LogSession>, current: String) {
    val others =
      sessions.filterNot { it.id == current }.associate { it.id to source.entries(it.id) }
    source.clear(current)
    check(source.entries(current).isEmpty()) { "entries() was not empty after clear($current)" }
    others.forEach { (id, entries) ->
      check(source.entries(id) == entries) { "clear($current) changed session $id" }
    }
  }
}

private fun check(condition: Boolean, message: () -> String) {
  if (!condition) throw AssertionError(message())
}

/**
 * Collects [changes] eagerly so an emission cannot be missed. Anything emitted before [arm], such
 * as the current value a state-backed flow replays on subscription, is ignored.
 */
private class ChangeProbe(changes: Flow<Unit>) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
  private val armed = AtomicBoolean(false)
  private val emitted = CompletableDeferred<Unit>()

  init {
    scope.launch { changes.collect { if (armed.get()) emitted.complete(Unit) } }
  }

  fun arm() = armed.set(true)

  suspend fun await() = emitted.await()

  fun close() = scope.cancel()
}
