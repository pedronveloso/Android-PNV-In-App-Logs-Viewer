package com.pedronveloso.logviewer

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

private val logSaveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Complete a picker result independently of the viewer that started it. */
internal fun completeLogSave(
  context: Context,
  fileName: String,
  destination: Uri?,
): Deferred<Unit> {
  val appContext = context.applicationContext
  return logSaveScope.async {
    val snapshot = File(logExportDirectory(appContext), fileName)
    try {
      if (destination != null) writeLogDocument(appContext, snapshot, destination)
    } finally {
      snapshot.delete()
    }
  }
}

private fun writeLogDocument(context: Context, snapshot: File, destination: Uri) {
  require(destination.scheme == ContentResolver.SCHEME_CONTENT)
  // Require a grant for this URI. The host's general provider permissions are insufficient.
  check(
    context.checkUriPermission(
      destination,
      Process.myPid(),
      Process.myUid(),
      Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
    ) == PackageManager.PERMISSION_GRANTED,
  )

  val resolver = context.contentResolver
  try {
    snapshot.inputStream().use { input ->
      val output = checkNotNull(resolver.openOutputStream(destination, "w"))
      output.use { input.copyTo(it) }
    }
  } catch (failure: Exception) {
    try {
      if (DocumentsContract.isDocumentUri(context, destination)) {
        DocumentsContract.deleteDocument(resolver, destination)
      }
    } catch (_: Exception) {
      // A provider may reject deletion. Keep the original write failure.
    }
    throw failure
  }
}
