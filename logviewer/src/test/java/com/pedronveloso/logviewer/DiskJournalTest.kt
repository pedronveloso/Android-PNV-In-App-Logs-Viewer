package com.pedronveloso.logviewer

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DiskJournalTest {
  private lateinit var context: Context
  private lateinit var directory: File
  private val sessionId = "0000000001000-1234abcd"

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    directory = File(context.noBackupFilesDir, "pnv-logviewer")
    directory.deleteRecursively()
  }

  @After
  fun tearDown() {
    directory.deleteRecursively()
  }

  private fun entry(id: Long, message: String = "message $id", priority: Int = Log.DEBUG) =
    LogEntry(id, sessionId, 1000L + id, priority, "Tag", message)

  @Test
  fun `every sync policy round trips entries through one open handle`() {
    JournalSyncPolicy.entries.forEach { policy ->
      directory.deleteRecursively()
      DiskJournal(context, sessionId, policy).use { journal ->
        val written = (0L until 20).map { entry(it, priority = Log.DEBUG + (it % 5).toInt()) }
        written.forEach(journal::write)
        assertThat(journal.read(sessionId)).containsExactlyElementsIn(written).inOrder()
      }
    }
  }

  @Test
  fun `records are readable by a second journal before the first closes`() {
    val writer = DiskJournal(context, sessionId, JournalSyncPolicy.NEVER)
    writer.write(entry(0))
    writer.write(entry(1))
    // A relaunched process reads while no flush or close ever happened in the writer.
    assertThat(DiskJournal(context, sessionId).read(sessionId).map(LogEntry::id))
      .containsExactly(0L, 1L)
      .inOrder()
    writer.close()
  }

  @Test
  fun `rotation keeps the newest records across two segments`() {
    val message = "x".repeat(10_000)
    DiskJournal(context, sessionId, JournalSyncPolicy.NEVER).use { journal ->
      repeat(250) { journal.write(entry(it.toLong(), message)) }
      val ids = journal.read(sessionId).map(LogEntry::id)
      assertThat(ids).isInStrictOrder()
      assertThat(ids.last()).isEqualTo(249L)
      assertThat(File(directory, "s-$sessionId.1").exists()).isTrue()
      assertThat(File(directory, "s-$sessionId.0").length()).isAtMost(1024L * 1024)
    }
  }

  @Test
  fun `writing resumes after the journal is reopened`() {
    DiskJournal(context, sessionId).use { it.write(entry(0)) }
    DiskJournal(context, sessionId).use { it.write(entry(1)) }
    assertThat(DiskJournal(context, sessionId).read(sessionId).map(LogEntry::id))
      .containsExactly(0L, 1L)
      .inOrder()
  }

  @Test
  fun `clearing the current session drops the handle so later writes start a fresh file`() {
    DiskJournal(context, sessionId).use { journal ->
      journal.write(entry(0))
      journal.clear(sessionId)
      assertThat(journal.read(sessionId)).isEmpty()
      journal.write(entry(1))
      assertThat(journal.read(sessionId).map(LogEntry::id)).containsExactly(1L)
    }
  }

  @Test
  fun `a torn tail is discarded and earlier records stay readable`() {
    DiskJournal(context, sessionId).use { journal ->
      journal.write(entry(0))
      journal.write(entry(1))
    }
    val file = File(directory, "s-$sessionId.0")
    // Truncate the last record in half.
    val bytes = file.readBytes()
    file.writeBytes(bytes.copyOf(bytes.size - 5))
    assertThat(DiskJournal(context, sessionId).read(sessionId).map(LogEntry::id))
      .containsExactly(0L)
  }

  @Test
  fun `records written after a torn tail are readable`() {
    DiskJournal(context, sessionId).use { journal ->
      journal.write(entry(0))
      journal.write(entry(1))
    }
    val file = File(directory, "s-$sessionId.0")
    file.writeBytes(file.readBytes().let { it.copyOf(it.size - 5) })
    DiskJournal(context, sessionId).use { journal ->
      journal.write(entry(2))
      journal.write(entry(3))
      assertThat(journal.read(sessionId).map(LogEntry::id)).containsExactly(0L, 2L, 3L).inOrder()
    }
  }

  @Test
  fun `a reader racing rotation never fails`() {
    val message = "x".repeat(10_000)
    val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>()
    val done = java.util.concurrent.atomic.AtomicBoolean(false)
    DiskJournal(context, sessionId, JournalSyncPolicy.NEVER).use { journal ->
      val reader = Thread {
        runCatching {
            while (!done.get()) journal.read(sessionId)
          }
          .onFailure(failure::set)
      }
      reader.start()
      repeat(400) { journal.write(entry(it.toLong(), message)) }
      done.set(true)
      reader.join()
    }
    assertThat(failure.get()).isNull()
  }

  @Test
  fun `sync follows the policy`() {
    fun syncs(policy: JournalSyncPolicy): Int {
      directory.deleteRecursively()
      var count = 0
      DiskJournal(context, sessionId, policy, sync = { count++ }).use { journal ->
        listOf(Log.DEBUG, Log.INFO, Log.WARN, Log.ERROR, Log.ASSERT).forEachIndexed { index, level
          ->
          journal.write(entry(index.toLong(), priority = level))
        }
      }
      return count
    }
    assertThat(syncs(JournalSyncPolicy.EVERY_ENTRY)).isEqualTo(5)
    assertThat(syncs(JournalSyncPolicy.ERRORS)).isEqualTo(2)
    assertThat(syncs(JournalSyncPolicy.NEVER)).isEqualTo(0)
  }
}
