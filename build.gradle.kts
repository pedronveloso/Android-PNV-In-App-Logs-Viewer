import com.vanniktech.maven.publish.AndroidSingleVariantLibrary
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.MavenPublishBaseExtension
import com.vanniktech.maven.publish.SourcesJar

plugins {
  alias(libs.plugins.android.library) apply false
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.android.test) apply false
  alias(libs.plugins.compose.compiler) apply false
  alias(libs.plugins.maven.publish) apply false
  alias(libs.plugins.spotless)
}

spotless {
  kotlinGradle {
    target("*.gradle.kts")
    ktfmt().googleStyle()
  }
}

subprojects {
  apply(plugin = "com.diffplug.spotless")
  configure<com.diffplug.gradle.spotless.SpotlessExtension> {
    kotlin {
      target("src/**/*.kt")
      ktfmt().googleStyle()
    }
    kotlinGradle {
      target("*.gradle.kts")
      ktfmt().googleStyle()
    }
  }
}

// The published artifacts share one version and POM. Each module sets its name and description.
subprojects {
  pluginManager.withPlugin("com.vanniktech.maven.publish") {
    group = "io.github.pedronveloso"
    version = providers.gradleProperty("PNV_VERSION").get()
    configure<MavenPublishBaseExtension> {
      configure(
        AndroidSingleVariantLibrary(
          variant = "release",
          sourcesJar = SourcesJar.Sources(),
          javadocJar = JavadocJar.Empty(),
        ),
      )
      publishToMavenCentral()
      signAllPublications()
      coordinates(group.toString(), project.name, version.toString())
      pom {
        url.set("https://github.com/pedronveloso/pnv-in-app-logs-viewer")
        licenses {
          license {
            name.set("The Apache License, Version 2.0")
            url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
            distribution.set("repo")
          }
        }
        developers {
          developer {
            id.set("pedronveloso")
            name.set("Pedro Veloso")
            url.set("https://github.com/pedronveloso")
          }
        }
        scm {
          url.set("https://github.com/pedronveloso/pnv-in-app-logs-viewer")
          connection.set("scm:git:https://github.com/pedronveloso/pnv-in-app-logs-viewer.git")
          developerConnection.set(
            "scm:git:ssh://git@github.com/pedronveloso/pnv-in-app-logs-viewer.git",
          )
        }
      }
    }
  }
}
