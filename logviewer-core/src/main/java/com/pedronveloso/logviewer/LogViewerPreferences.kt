package com.pedronveloso.logviewer

import android.content.Context
import androidx.core.content.edit

/** Stores viewer UI preferences only; never log content. */
@InternalLogViewerApi
public class LogViewerPreferences(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

  public var wrapLongLines: Boolean
    get() = prefs.getBoolean(KEY_WRAP, false)
    set(value) = prefs.edit { putBoolean(KEY_WRAP, value) }

  public companion object {
    public const val FILE: String = "pnv_logviewer"
    public const val KEY_WRAP: String = "wrap_long_lines"
  }
}
