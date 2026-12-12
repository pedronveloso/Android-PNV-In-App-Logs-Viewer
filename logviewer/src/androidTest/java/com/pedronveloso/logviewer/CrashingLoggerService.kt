package com.pedronveloso.logviewer

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.Process
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import timber.log.Timber

/**
 * Logs through a persistent [TimberLogCapture] in the `:crasher` process, then kills that process
 * without any chance to flush or close anything, which is what a crash looks like to the journal.
 */
class CrashingLoggerService : Service() {
  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val count = intent?.getIntExtra(EXTRA_COUNT, 0) ?: 0
    val sync = JournalSyncPolicy.valueOf(intent?.getStringExtra(EXTRA_SYNC) ?: "NEVER")
    thread {
      val capture =
        TimberLogCapture.Builder(this)
          .persistAcrossCrashes(true)
          .journalSync(sync)
          .processExits(enabled = false)
          .build()
      capture.install()
      // Wait for the background journal start so every entry takes the direct-write path.
      runBlocking { capture.sessions() }
      repeat(count) { Timber.tag("Crash").i("entry %d", it) }
      Timber.tag("Crash").e(IllegalStateException("boom"), "last words")
      Process.killProcess(Process.myPid())
    }
    return START_NOT_STICKY
  }

  companion object {
    const val EXTRA_COUNT = "count"
    const val EXTRA_SYNC = "sync"
  }
}
