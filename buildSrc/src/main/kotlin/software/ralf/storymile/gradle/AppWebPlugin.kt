package software.ralf.storymile.gradle

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.PathSensitivity
import org.jetbrains.kotlin.gradle.targets.js.webpack.KotlinWebpack

public open class AppWebPlugin : Plugin<Project> {
  override fun apply(target: Project) {
    target.plugins.apply(BasePlugin::class.java)
    target.plugins.apply(KmpPlugin::class.java)

    // Webpack also bundles the local worker, which is outside the Kotlin linker outputs.
    val worker = target.isolated.rootProject.projectDirectory.dir("database/impl/sqlite-worker")
    target.tasks.withType(KotlinWebpack::class.java).configureEach { webpack ->
      webpack.inputs.dir(worker).withPathSensitivity(PathSensitivity.RELATIVE)
    }
  }
}
