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
  namespace = "com.pedronveloso.logviewer"
  compileSdk { version = release(37) { minorApiLevel = 1 } }
  defaultConfig {
    minSdk = 26
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }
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
    name.set("In-app log viewer")
    description.set("A Compose viewer for Timber logs in Android apps")
  }
}

// Tests drive the viewer through logviewer-core's internal seams (fake clocks, exit records),
// which should not become public API just for tests.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
  if (name.endsWith("TestKotlin")) {
    friendPaths.from(libraries.filter { "logviewer-core" in it.path })
  }
}

dependencies {
  lintChecks(libs.composeLints)
  api(project(":logviewer-core"))
  implementation(libs.coreKtx)
  api(platform(libs.composeBom))
  api(libs.composeUi)
  compileOnly(libs.composeUiToolingPreview)
  implementation(libs.composeMaterial3)
  implementation(libs.composeIcons)
  implementation(libs.activityCompose)
  testImplementation(libs.junit)
  testImplementation(libs.truth)
  testImplementation(libs.robolectric)
  testImplementation(libs.androidxTestCore)
  testImplementation(libs.coroutinesTest)
  testImplementation(platform(libs.composeBom))
  testImplementation(libs.composeUiTest)
  testImplementation(libs.composeUiTestManifest)
  androidTestImplementation(platform(libs.composeBom))
  androidTestImplementation(libs.composeUiTest)
  androidTestImplementation(libs.truth)
  androidTestImplementation(libs.androidxJunit)
  androidTestImplementation(libs.androidxRunner)
  androidTestImplementation(libs.espressoCore)
  debugImplementation(libs.composeUiTestManifest)
  debugImplementation(libs.composeUiTooling)
}
