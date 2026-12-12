package com.pedronveloso.logviewer

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the real file system and a real process death, which the Robolectric tests cannot: a
 * separate process logs and is killed, then this one reads what it left behind.
 */
@RunWith(AndroidJUnit4::class)
class PersistenceTest {
  private val context: Context = ApplicationProvider.getApplicationContext()
  private val directory = File(context.noBackupFilesDir, "pnv-logviewer")

  @Before
  fun setUp() {
    directory.deleteRecursively()
  }

  @After
  fun tearDown() {
    directory.deleteRecursively()
  }

  @Test
  fun entriesSurviveTheProcessBeingKilledWithoutSyncing() = verifySurvival(JournalSyncPolicy.NEVER)

  @Test
  fun entriesSurviveTheProcessBeingKilledWithDefaultSyncing() =
    verifySurvival(JournalSyncPolicy.ERRORS)

  @Test
  fun entriesSurviveTheProcessBeingKilledWithEveryEntrySynced() =
    verifySurvival(JournalSyncPolicy.EVERY_ENTRY)

  private fun verifySurvival(sync: JournalSyncPolicy) = runBlocking {
    val count = 200
    context.startService(
      Intent(context, CrashingLoggerService::class.java)
        .putExtra(CrashingLoggerService.EXTRA_COUNT, count)
        .putExtra(CrashingLoggerService.EXTRA_SYNC, sync.name),
    )
    waitUntil("the :crasher process to die") { crasherProcessAlive().not() && hasJournalData() }

    val capture = TimberLogCapture.Builder(context).persistAcrossCrashes(true).build()
    val previous = capture.sessions().single { !it.isCurrent }
    val entries = capture.entries(previous.id)

    assertThat(entries).hasSize(count + 1)
    assertThat(entries.map(LogEntry::id)).isInStrictOrder()
    assertThat(entries.first().message).isEqualTo("entry 0")
    assertThat(entries[count - 1].message).isEqualTo("entry ${count - 1}")
    val last = entries.last()
    assertThat(last.priority).isEqualTo(Log.ERROR)
    assertThat(last.message).isEqualTo("last words")
    assertThat(last.throwableStackTrace).contains("IllegalStateException: boom")
  }

  @Test
  fun aTornFinalRecordIsDroppedAndEarlierEntriesStayReadable() = runBlocking {
    context.startService(
      Intent(context, CrashingLoggerService::class.java)
        .putExtra(CrashingLoggerService.EXTRA_COUNT, 20)
        .putExtra(CrashingLoggerService.EXTRA_SYNC, JournalSyncPolicy.NEVER.name),
    )
    waitUntil("the :crasher process to die") { crasherProcessAlive().not() && hasJournalData() }

    // Cut the file mid-record, as a kill during a write would.
    val segment = checkNotNull(directory.listFiles()?.single { it.name.endsWith(".0") })
    segment.writeBytes(segment.readBytes().let { it.copyOf(it.size - 7) })

    val capture = TimberLogCapture.Builder(context).persistAcrossCrashes(true).build()
    val previous = capture.sessions().single { !it.isCurrent }
    val entries = capture.entries(previous.id)
    assertThat(entries).hasSize(20)
    assertThat(entries.last().message).isEqualTo("entry 19")
  }

  @Test
  fun segmentsRotateAndKeepTheNewestEntriesWithinTheSizeBound() {
    val sessionId = "0000000001000-feedbeef"
    val message = "x".repeat(10_000)
    DiskJournal(context, sessionId, JournalSyncPolicy.NEVER).use { journal ->
      repeat(400) {
        journal.write(LogEntry(it.toLong(), sessionId, 1000L + it, Log.DEBUG, "T", message))
      }
      val ids = journal.read(sessionId).map(LogEntry::id)
      assertThat(ids.last()).isEqualTo(399L)
      assertThat(ids).isInStrictOrder()
      assertThat(ids.size).isLessThan(400)
    }
    val total = directory.listFiles().orEmpty().sumOf(File::length)
    assertThat(total).isAtMost(2L * 1024 * 1024)
  }

  private fun hasJournalData() = directory.listFiles().orEmpty().any { it.length() > 0 }

  private fun crasherProcessAlive(): Boolean {
    val manager = context.getSystemService(ActivityManager::class.java)
    return manager.runningAppProcesses.orEmpty().any { it.processName.endsWith(":crasher") }
  }

  private fun waitUntil(what: String, timeoutMillis: Long = 20_000, condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMillis
    // The service needs a moment to start before it can be seen dying.
    Thread.sleep(1_000)
    while (!condition()) {
      check(System.currentTimeMillis() < deadline) { "Timed out waiting for $what" }
      Thread.sleep(100)
    }
  }
}
