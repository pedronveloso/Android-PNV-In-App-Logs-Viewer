plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.maven.publish)
}

kotlin {
  explicitApi()
  compilerOptions { optIn.add("com.pedronveloso.logviewer.InternalLogViewerApi") }
}

composeCompiler {
  stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("stability.conf"))
}

android {
  namespace = "com.pedronveloso.logviewer.report"
  compileSdk { version = release(37) { minorApiLevel = 1 } }
  defaultConfig { minSdk = 26 }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures { compose = true }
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
    name.set("In-app log report")
    description.set("A Compose screen where end users review and send their logs")
  }
}

dependencies {
  lintChecks(libs.composeLints)
  api(project(":logviewer-core"))
  api(platform(libs.composeBom))
  api(libs.composeUi)
  implementation(libs.composeMaterial3)
  implementation(libs.activityCompose)
  implementation(libs.lifecycleViewmodelCompose)
  compileOnly(libs.composeUiToolingPreview)
  testImplementation(libs.junit)
  testImplementation(libs.truth)
  testImplementation(libs.robolectric)
  testImplementation(libs.androidxTestCore)
  testImplementation(libs.coroutinesTest)
  testImplementation(platform(libs.composeBom))
  testImplementation(libs.composeUiTest)
  testImplementation(libs.composeUiTestManifest)
  debugImplementation(libs.composeUiTestManifest)
  debugImplementation(libs.composeUiTooling)
}
