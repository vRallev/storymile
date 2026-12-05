package software.ralf.storymile.gradle

import androidx.room3.gradle.RoomExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.PathSensitivity
import org.jetbrains.kotlin.gradle.ExperimentalJsTestDsl
import org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest

internal class RoomPlugin : Plugin<Project> {
  override fun apply(target: Project) {
    target.plugins.apply(Plugins.KSP)
    target.plugins.apply(Plugins.ROOM)
    target.kmpExtension.compilerOptions.freeCompilerArgs.add("-Xexpect-actual-classes")
    target.extensions
      .getByType(RoomExtension::class.java)
      .schemaDirectory(
        target.layout.projectDirectory.dir("schemas").asFile.path,
      )
    // Android host tests need the JVM SQLite binary instead of the Android AAR's JNI library.
    val sqliteVersion = target.libs.findVersion("androidx-sqlite").get().requiredVersion
    target.configurations.configureEach { configuration ->
      if (configuration.name.contains("HostTest") && configuration.name.endsWith("Classpath")) {
        configuration.resolutionStrategy.dependencySubstitution { substitutions ->
          substitutions
            .substitute(substitutions.module("androidx.sqlite:sqlite-bundled"))
            .using(substitutions.module("androidx.sqlite:sqlite-bundled-jvm:$sqliteVersion"))
        }
      }
    }
    target.kmpExtension.targets.configureEach { platform ->
      val name = platform.name.replaceFirstChar { it.uppercase() }
      target.configurations.configureEach { configuration ->
        if (
          configuration.name == "ksp$name" ||
            configuration.name == "ksp${name}Test" ||
            configuration.name == "ksp${name}HostTest"
        ) {
          target.dependencies.add(
            configuration.name,
            target.libs.findLibrary("androidx-room-compiler").get(),
          )
        }
      }
    }
  }

  companion object {
    @OptIn(ExperimentalJsTestDsl::class)
    fun configureBrowserDatabaseDriver(project: Project) {
      val sourceSet = project.kmpExtension.sourceSets.findByName("wasmJsMain") ?: return
      val workerDirectory = project.layout.projectDirectory.dir("sqlite-worker")
      sourceSet.dependencies {
        implementation(project.libs.findLibrary("androidx-sqlite-web").get())
        implementation(project.libs.findLibrary("kotlinx-browser").get())
        npm("@storymile/sqlite-worker", workerDirectory.asFile)
      }
      project.kmpExtension.wasmJs {
        browser {
          test { browsers ->
            // Linux headless WebKit lacks the OPFS APIs needed by the persistence test.
            if (project.providers.gradleProperty("storymile.testWebKit").orNull.toBoolean()) {
              browsers.webkit()
            } else {
              browsers.chromium()
              browsers.firefox()
            }
          }
        }
      }
      // The ES-module runner serves npm files outside its compiled test bundle.
      project.tasks.withType(KotlinJsTest::class.java).configureEach { test ->
        test.inputs.dir(workerDirectory).withPathSensitivity(PathSensitivity.RELATIVE)
      }
      val installedPackage =
        project.isolated.rootProject.projectDirectory.dir(
          "build/wasm/node_modules/@storymile/sqlite-worker",
        )
      // The root installer can retain old JavaScript when a local package has the same version.
      @Suppress("GradleProjectIsolation") val rootProject = project.rootProject
      rootProject.tasks.named("kotlinWasmNpmInstall").configure { install ->
        install.inputs.dir(workerDirectory)
        install.doLast {
          for (name in listOf("index.js", "worker.js")) {
            workerDirectory
              .file(name)
              .asFile
              .copyTo(installedPackage.file(name).asFile, overwrite = true)
          }
        }
      }
    }
  }
}
