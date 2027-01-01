package com.pedronveloso.logviewer

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import timber.log.Timber

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LogSourceContractTest {
  private lateinit var context: Context

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    Timber.uprootAll()
  }

  @After
  fun tearDown() {
    Timber.uprootAll()
  }

  @Test
  fun `library capture satisfies the contract`() = runBlocking {
    val capture = TimberLogCapture(context)
    capture.install()
    Timber.d("existing")
    try {
      LogSourceContract.verify(capture, emitEntry = { Timber.i("new") }, verifyClear = true)
    } finally {
      capture.uninstall()
    }
  }

  @Test
  fun `source without a change flow is verified through manual refresh`() = runBlocking {
    val source = FakeSource(changes = null)
    LogSourceContract.verify(source, emitEntry = { source.append() }, verifyClear = true)
  }

  @Test
  fun `source with a change flow must emit when entries arrive`() = runBlocking {
    val source = FakeSource(changes = MutableSharedFlow(extraBufferCapacity = 8))
    LogSourceContract.verify(source, emitEntry = { source.append() })

    val silent = FakeSource(changes = MutableSharedFlow(extraBufferCapacity = 8), notify = false)
    val failure =
      assertThrows(AssertionError::class.java) {
        runBlocking {
          LogSourceContract.verify(
            silent,
            emitEntry = { silent.append() },
            changeTimeoutMillis = 100,
          )
        }
      }
    assertThat(failure).hasMessageThat().contains("did not emit")
  }

  @Test
  fun `a stale refresh is reported when changes is null`() {
    val source = FakeSource(changes = null, refreshable = false)
    val failure =
      assertThrows(AssertionError::class.java) {
        runBlocking { LogSourceContract.verify(source, emitEntry = { source.append() }) }
      }
    assertThat(failure).hasMessageThat().contains("manual refresh")
  }

  @Test
  fun `a list mutated after it was returned is reported`() {
    val source = FakeSource(changes = null, shareList = true)
    val failure =
      assertThrows(AssertionError::class.java) {
        runBlocking { LogSourceContract.verify(source, emitEntry = { source.append() }) }
      }
    assertThat(failure).hasMessageThat().contains("immutable snapshots")
  }

  @Test
  fun `out of order entries and live updates without a flow are reported`() {
    val unordered = FakeSource(changes = null)
    unordered.append()
    unordered.append()
    unordered.records = unordered.records.reversed()
    assertThat(
        assertThrows(AssertionError::class.java) {
            runBlocking { LogSourceContract.verify(unordered) }
          }
          .message,
      )
      .contains("oldest first")

    val lying = FakeSource(changes = null, claimsLiveUpdates = true)
    assertThat(
        assertThrows(AssertionError::class.java) { runBlocking { LogSourceContract.verify(lying) } }
          .message,
      )
      .contains("hasLiveUpdates")
  }

  /** A configurable in-memory source; the flags switch on one contract violation each. */
  private class FakeSource(
    override val changes: Flow<Unit>?,
    private val notify: Boolean = true,
    private val refreshable: Boolean = true,
    private val shareList: Boolean = false,
    claimsLiveUpdates: Boolean = changes != null,
  ) : LogSource {
    var records: List<LogEntry> = emptyList()
    private val shared = mutableListOf<LogEntry>()
    private var nextId = 0L
    private var stale: List<LogEntry> = emptyList()

    override val capabilities: StateFlow<LogCapabilities> =
      MutableStateFlow(
        LogCapabilities(true, false, claimsLiveUpdates, true, canClear = true),
      )
    override val health: StateFlow<LogHealth> = MutableStateFlow(LogHealth())

    fun append() {
      val entry =
        LogEntry(nextId++, "current", 1_000L + nextId, Log.DEBUG, "Tag", "message $nextId")
      shared.add(entry)
      records = records + entry
      if (notify) (changes as? MutableSharedFlow<Unit>)?.tryEmit(Unit)
    }

    override suspend fun sessions() = listOf(LogSession("current", 0, true))

    override suspend fun entries(sessionId: String): List<LogEntry> =
      when {
        shareList -> shared
        refreshable -> records
        else -> stale.also { if (stale.isEmpty()) stale = records }
      }

    override suspend fun clear(sessionId: String) {
      records = emptyList()
      shared.clear()
    }
  }
}
