package com.pedronveloso.logviewer

import android.content.res.Resources
import androidx.annotation.StringRes

internal val ExitReason.labelRes: Int
  @StringRes
  get() =
    when (this) {
      ExitReason.MemoryLimit -> R.string.pnv_exit_memory_limit
      ExitReason.LowMemory -> R.string.pnv_exit_low_memory
      ExitReason.Crash -> R.string.pnv_exit_crash
      ExitReason.NativeCrash -> R.string.pnv_exit_native_crash
      ExitReason.Anr -> R.string.pnv_exit_anr
      ExitReason.ExitSelf -> R.string.pnv_exit_self
      ExitReason.Signaled -> R.string.pnv_exit_signaled
      ExitReason.StartFailed -> R.string.pnv_exit_start_failed
      ExitReason.PermissionChanged -> R.string.pnv_exit_permission_changed
      ExitReason.ExcessiveResourceUse -> R.string.pnv_exit_excessive_resources
      ExitReason.UserStopped -> R.string.pnv_exit_user_stopped
      ExitReason.UserProfileStopped -> R.string.pnv_exit_user_profile_stopped
      ExitReason.DependencyDied -> R.string.pnv_exit_dependency_died
      ExitReason.Frozen -> R.string.pnv_exit_frozen
      ExitReason.PackageStateChanged -> R.string.pnv_exit_package_state_changed
      ExitReason.AppUpdated -> R.string.pnv_exit_app_updated
      ExitReason.Other -> R.string.pnv_exit_other
      ExitReason.Unknown -> R.string.pnv_exit_unknown
    }

internal val ExitReason.explanationRes: Int
  @StringRes
  get() =
    when (this) {
      ExitReason.MemoryLimit -> R.string.pnv_exit_memory_limit_detail
      ExitReason.LowMemory -> R.string.pnv_exit_low_memory_detail
      ExitReason.Crash -> R.string.pnv_exit_crash_detail
      ExitReason.NativeCrash -> R.string.pnv_exit_native_crash_detail
      ExitReason.Anr -> R.string.pnv_exit_anr_detail
      ExitReason.ExitSelf -> R.string.pnv_exit_self_detail
      ExitReason.Signaled -> R.string.pnv_exit_signaled_detail
      ExitReason.StartFailed -> R.string.pnv_exit_start_failed_detail
      ExitReason.PermissionChanged -> R.string.pnv_exit_permission_changed_detail
      ExitReason.ExcessiveResourceUse -> R.string.pnv_exit_excessive_resources_detail
      ExitReason.UserStopped -> R.string.pnv_exit_user_stopped_detail
      ExitReason.UserProfileStopped -> R.string.pnv_exit_user_profile_stopped_detail
      ExitReason.DependencyDied -> R.string.pnv_exit_dependency_died_detail
      ExitReason.Frozen -> R.string.pnv_exit_frozen_detail
      ExitReason.PackageStateChanged -> R.string.pnv_exit_package_state_changed_detail
      ExitReason.AppUpdated -> R.string.pnv_exit_app_updated_detail
      ExitReason.Other -> R.string.pnv_exit_other_detail
      ExitReason.Unknown -> R.string.pnv_exit_unknown_detail
    }

internal val TraceKind.labelRes: Int
  @StringRes
  get() =
    when (this) {
      TraceKind.AnrDump -> R.string.pnv_trace_anr_dump
      TraceKind.Tombstone -> R.string.pnv_trace_tombstone
    }

/** Where the app was when it stopped, which decides how much memory it may use. */
internal fun ProcessExit.whereText(resources: Resources): String =
  resources.getString(
    when {
      importance <= IMPORTANCE_FOREGROUND -> R.string.pnv_where_foreground
      importance <= IMPORTANCE_FOREGROUND_SERVICE -> R.string.pnv_where_foreground_service
      importance <= IMPORTANCE_VISIBLE -> R.string.pnv_where_visible
      importance <= IMPORTANCE_PERCEPTIBLE -> R.string.pnv_where_perceptible
      else -> R.string.pnv_where_background
    },
  )

/** What [status] means for this reason, or null when it carries nothing. */
internal fun ProcessExit.statusText(resources: Resources): String? =
  when (reason) {
    ExitReason.Signaled,
    ExitReason.NativeCrash,
    ExitReason.MemoryLimit,
    ExitReason.LowMemory ->
      status
        .takeIf { it > 0 }
        ?.let { signal ->
          signalName(signal)?.let {
            resources.getString(R.string.pnv_status_signal_named, signal, it)
          } ?: resources.getString(R.string.pnv_status_signal, signal)
        }
    ExitReason.ExitSelf -> resources.getString(R.string.pnv_status_exit_code, status)
    else -> status.takeIf { it != 0 }?.let { resources.getString(R.string.pnv_status_code, it) }
  }

internal fun AnrDetails.typeLabel(resources: Resources): String =
  resources.getString(
    when (type) {
      1 -> R.string.pnv_anr_no_focused_window
      2 -> R.string.pnv_anr_input_dispatch
      3 -> R.string.pnv_anr_broadcast
      4 -> R.string.pnv_anr_start_foreground_service
      5 -> R.string.pnv_anr_execute_service
      6 -> R.string.pnv_anr_content_provider
      7 -> R.string.pnv_anr_app_triggered
      8 -> R.string.pnv_anr_short_foreground_service
      9 -> R.string.pnv_anr_job_service_start
      10 -> R.string.pnv_anr_application_start
      else -> R.string.pnv_anr_other
    },
  )

private fun signalName(signal: Int): String? =
  when (signal) {
    4 -> "SIGILL"
    6 -> "SIGABRT"
    7 -> "SIGBUS"
    8 -> "SIGFPE"
    9 -> "SIGKILL"
    11 -> "SIGSEGV"
    15 -> "SIGTERM"
    else -> null
  }

private const val IMPORTANCE_FOREGROUND = 100
private const val IMPORTANCE_FOREGROUND_SERVICE = 125
private const val IMPORTANCE_VISIBLE = 200
private const val IMPORTANCE_PERCEPTIBLE = 230
