package com.pedronveloso.logviewer.report

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource

/** The default parts of [LogReportScreen], for slots that add to them rather than replace them. */
public object LogReportDefaults {
  /** The title bar with a back button. */
  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  public fun TopBar(onBack: () -> Unit, modifier: Modifier = Modifier) {
    TopAppBar(
      title = { Text(stringResource(R.string.pnv_report_title)) },
      modifier = modifier,
      navigationIcon = {
        IconButton(onClick = onBack) {
          Icon(
            painterResource(R.drawable.pnv_report_ic_back),
            contentDescription = stringResource(R.string.pnv_report_back),
          )
        }
      },
    )
  }

  /** The text telling the user what the screen is about to send. */
  @Composable
  public fun Header(modifier: Modifier = Modifier) {
    Text(
      stringResource(R.string.pnv_report_intro),
      modifier = modifier,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
