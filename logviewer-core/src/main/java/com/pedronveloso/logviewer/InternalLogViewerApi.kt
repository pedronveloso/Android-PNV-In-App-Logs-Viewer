package com.pedronveloso.logviewer

/**
 * Marks declarations shared between the log viewer's own artifacts. They are not public API: they
 * can change or disappear in any release.
 */
@RequiresOptIn(message = "Internal to the log viewer artifacts; do not use.")
@Retention(AnnotationRetention.BINARY)
@Target(
  AnnotationTarget.CLASS,
  AnnotationTarget.FUNCTION,
  AnnotationTarget.PROPERTY,
  AnnotationTarget.CONSTRUCTOR,
)
public annotation class InternalLogViewerApi
