package com.pedronveloso.logviewer.sample

import android.app.Application
import android.util.Log
import com.pedronveloso.logviewer.StandardLogRedactor
import com.pedronveloso.logviewer.TimberLogCapture
import timber.log.Timber

class SampleApplication : Application() {
  override fun onCreate() {
    super.onCreate()
    capture =
      TimberLogCapture.Builder(this)
        .persistAcrossCrashes(true)
        .minimumPriority(Log.INFO)
        .redact(StandardLogRedactor::redact)
        .build()
    capture.install()
    Timber.i("Sample started.")
  }

  companion object {
    lateinit var capture: TimberLogCapture
      private set
  }
}
