package com.pedronveloso.logviewer.sample

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import timber.log.Timber

@Composable
fun SampleContent(modifier: Modifier = Modifier) {
  var reporting by rememberSaveable { mutableStateOf(false) }
  val returnHome = { reporting = false }
  BackHandler(enabled = reporting, onBack = returnHome)
  if (reporting) {
    SampleReport(SampleApplication.capture, onBack = returnHome, modifier = modifier)
  } else {
    Column(
      modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Text("This release build has the report screen, without the developer log viewer.")
      Button(
        onClick = {
          Timber.tag("Sample").w("Sync failed for person@example.com")
        },
      ) {
        Text("Generate logs")
      }
      Button(onClick = { reporting = true }) { Text("Report a problem") }
    }
  }
}
