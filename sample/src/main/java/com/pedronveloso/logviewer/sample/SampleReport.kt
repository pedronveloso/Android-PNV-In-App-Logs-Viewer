package com.pedronveloso.logviewer.sample

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.pedronveloso.logviewer.LogSource
import com.pedronveloso.logviewer.report.LogReportScreen
import kotlinx.coroutines.delay

/** The end-user report screen, as a release build would show it. Nothing leaves the device. */
@Composable
fun SampleReport(source: LogSource, onBack: () -> Unit, modifier: Modifier = Modifier) {
  LogReportScreen(
    source = source,
    // A real app uploads report.file or report.entries here.
    onSend = { delay(FAKE_UPLOAD_MILLIS) },
    onBack = onBack,
    modifier = modifier,
  )
}

private const val FAKE_UPLOAD_MILLIS = 1_000L
