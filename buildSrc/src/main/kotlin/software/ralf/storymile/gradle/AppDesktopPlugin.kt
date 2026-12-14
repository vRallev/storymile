package software.ralf.storymile.gradle

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.testing.Test
import org.jetbrains.compose.ComposeExtension
import org.jetbrains.compose.desktop.DesktopExtension
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

public open class AppDesktopPlugin : Plugin<Project> {
  override fun apply(target: Project) {
    target.plugins.apply(BasePlugin::class.java)
    target.plugins.apply(KmpPlugin::class.java)
    target.plugins.apply(Plugins.COMPOSE_HOT_RELOAD)

    target.tasks.withType(Test::class.java).configureEach {
      // Separate JVMs isolate the global robot registry and Compose state.
      it.maxParallelForks = 2
    }

    target.plugins.withId(Plugins.COMPOSE_MULTIPLATFORM) { target.configureDesktopApplication() }
  }

  private fun Project.configureDesktopApplication() {
    val composeExtension = extensions.getByType(ComposeExtension::class.java)
    composeExtension.extensions.getByType(DesktopExtension::class.java).application.apply {
      mainClass = "software.ralf.storymile.MainKt"
      buildTypes.release.proguard.configurationFiles.from(file("proguard-rules.pro"))

      nativeDistributions.apply {
        modules("jdk.unsupported")
        targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
        packageName = "Storymile"
        packageVersion = versionName

        macOS {
          // Now Playing uses the host app's bundle identity.
          it.bundleID = "software.ralf.storymile"
          it.appCategory = "public.app-category.music"
          it.iconFile.set(file("icons/icon.icns"))
        }
        windows { it.iconFile.set(file("icons/icon.ico")) }
        linux { it.iconFile.set(file("src/desktopMain/resources/icon.png")) }
      }
    }
  }
}
