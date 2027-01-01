package com.pedronveloso.logviewer

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import timber.log.Timber

/** Many threads against one journal: nothing lost, torn, duplicated or thrown. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JournalConcurrencyTest {
  private lateinit var context: Context
  private lateinit var directory: File
  private val sessionId = "0000000001000-1234abcd"

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    directory = File(context.noBackupFilesDir, "pnv-logviewer")
    directory.deleteRecursively()
    Timber.uprootAll()
  }

  @After
  fun tearDown() {
    Timber.uprootAll()
    directory.deleteRecursively()
  }

  /** Runs [work] on [threads] threads released together; rethrows the first failure. */
  private fun inParallel(threads: Int, work: (Int) -> Unit) {
    val pool = Executors.newFixedThreadPool(threads)
    val start = CountDownLatch(1)
    val failure = AtomicReference<Throwable?>()
    val done = CountDownLatch(threads)
    repeat(threads) { worker ->
      pool.execute {
        try {
          start.await()
          work(worker)
        } catch (t: Throwable) {
          failure.compareAndSet(null, t)
        } finally {
          done.countDown()
        }
      }
    }
    start.countDown()
    assertThat(done.await(60, TimeUnit.SECONDS)).isTrue()
    pool.shutdownNow()
    failure.get()?.let { throw it }
  }

  private fun entry(id: Long) = LogEntry(id, sessionId, 1000L + id, Log.INFO, "T", "message $id")

  @Test
  fun `parallel writers and a reader lose no entries and never see a torn one`() {
    val writers = 8
    val perWriter = 300
    DiskJournal(context, sessionId, JournalSyncPolicy.NEVER).use { journal ->
      val writing = java.util.concurrent.atomic.AtomicInteger(writers)
      inParallel(writers + 1) { worker ->
        if (worker < writers) {
          repeat(perWriter) { journal.write(entry(worker * 10_000L + it)) }
          writing.decrementAndGet()
        } else {
          // The reader races the writers; each snapshot must hold only whole, valid records.
          var last = 0
          while (writing.get() > 0) {
            val snapshot = journal.read(sessionId)
            assertThat(snapshot.size).isAtLeast(last)
            snapshot.forEach { assertThat(it.message).isEqualTo("message ${it.id}") }
            last = snapshot.size
          }
        }
      }
      val ids = journal.read(sessionId).map(LogEntry::id)
      assertThat(ids).hasSize(writers * perWriter)
      assertThat(ids.toSet()).hasSize(writers * perWriter)
      // Each writer's own entries keep their order.
      repeat(writers) { w ->
        assertThat(ids.filter { it / 10_000 == w.toLong() }).isInStrictOrder()
      }
    }
  }

  @Test
  fun `writers racing rotation keep every record whole and the newest ones`() {
    val message = "y".repeat(4_000)
    DiskJournal(context, sessionId, JournalSyncPolicy.NEVER).use { journal ->
      inParallel(6) { worker ->
        repeat(200) {
          journal.write(LogEntry(worker * 1_000L + it, sessionId, 1L, Log.INFO, "T", message))
        }
      }
      // 1,200 records of ~5.4 kB overflow two 1 MiB segments, so rotation happened repeatedly.
      val read = journal.read(sessionId)
      assertThat(read).isNotEmpty()
      assertThat(read.size).isLessThan(1_200)
      read.forEach { assertThat(it.message).isEqualTo(message) }
      assertThat(read.map(LogEntry::id).toSet()).hasSize(read.size)
      assertThat(directory.listFiles().orEmpty().sumOf(File::length)).isAtMost(2L * 1024 * 1024)
    }
  }

  @Test
  fun `clearing while writers run neither throws nor corrupts the journal`() {
    DiskJournal(context, sessionId, JournalSyncPolicy.NEVER).use { journal ->
      inParallel(5) { worker ->
        if (worker < 4) repeat(400) { journal.write(entry(worker * 1_000L + it)) }
        else
          repeat(50) {
            journal.clear(sessionId)
            Thread.sleep(1)
          }
      }
      val survivors = journal.read(sessionId)
      survivors.forEach { assertThat(it.message).isEqualTo("message ${it.id}") }
      assertThat(survivors.map(LogEntry::id).toSet()).hasSize(survivors.size)
      // Still writable afterwards.
      journal.write(entry(99_999))
      assertThat(journal.read(sessionId).last().id).isEqualTo(99_999L)
    }
  }

  @Test
  fun `capture under parallel logging persists exactly what it keeps in memory`() = runBlocking {
    val capture = TimberLogCapture(context, capacity = 5_000, persistAcrossCrashes = true)
    capture.install()
    try {
      val session = capture.sessions().first { it.isCurrent }
      val threads = 8
      val perThread = 250
      inParallel(threads) { worker -> repeat(perThread) { Timber.tag("W$worker").d("m $it") } }

      val inMemory = capture.entries(session.id)
      assertThat(inMemory).hasSize(threads * perThread)
      assertThat(inMemory.map(LogEntry::id)).isInStrictOrder()
      val onDisk = DiskJournal(context, session.id).use { it.read(session.id) }
      // The capture holds its lock across the write, so disk order is id order with no gaps.
      assertThat(onDisk).isEqualTo(inMemory)
      assertThat(capture.health.value.writeError).isNull()
    } finally {
      capture.uninstall()
    }
  }
}
