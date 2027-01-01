plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.maven.publish)
}

kotlin {
  explicitApi()
  compilerOptions { optIn.add("com.pedronveloso.logviewer.InternalLogViewerApi") }
}

android {
  namespace = "com.pedronveloso.logviewer.core"
  compileSdk { version = release(37) { minorApiLevel = 1 } }
  defaultConfig { minSdk = 26 }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  lint {
    warningsAsErrors = true
    // New upstream releases must not fail unrelated builds; Dependabot proposes the updates.
    disable += listOf("AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable")
  }
  testOptions {
    unitTests.isIncludeAndroidResources = true
    unitTests.all {
      it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
      it.jvmArgs("-XX:TieredStopAtLevel=1")
    }
  }
}

mavenPublishing {
  pom {
    name.set("In-app log viewer core")
    description.set(
      "Timber log capture, storage, redaction and export for Android apps, without UI",
    )
  }
}

dependencies {
  // An app that mixes versions of the viewer and the report screen would break at runtime, because
  // they share internal declarations. These lift both to the newest one in use.
  constraints {
    api("io.github.pedronveloso:logviewer:${version}")
    api("io.github.pedronveloso:logviewer-report:${version}")
  }
  api(libs.timber)
  // Annotations only, so that Compose apps can skip recomposing unchanged log models.
  api(platform(libs.composeBom))
  api(libs.composeRuntimeAnnotation)
  api(libs.coroutinesAndroid)
  implementation(libs.coreKtx)
  testImplementation(libs.junit)
  testImplementation(libs.truth)
  testImplementation(libs.robolectric)
  testImplementation(libs.androidxTestCore)
  testImplementation(libs.coroutinesTest)
}
