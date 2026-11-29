package software.ralf.storymile.storage

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import assertk.assertions.isTrue
import java.nio.file.Files
import kotlin.test.Test
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import software.ralf.app.platform.scope.coroutine.coroutineScope
import software.ralf.app.platform.scope.runTestWithScope
import software.ralf.storymile.runtimemode.RuntimeMode
import software.ralf.storymile.runtimemode.testing.FakeRuntimeModeController

class RuntimeModeStoragePathsTest {
  @Test
  fun `fake mode returns no directory paths on first access`() = runTestWithScope { scope ->
    val root = Files.createTempDirectory("storymile-storage").toString().toPath()
    try {
      val platform = platform(root = root, dispatcher = StandardTestDispatcher(testScheduler))
      val factory: Storage.Factory =
        RuntimeModeStorageFactory(
          real = DefaultStorage.Factory(platform),
          controller = lazy { FakeRuntimeModeController(RuntimeMode.Fake) },
          appCoroutineScope = scope.coroutineScope(),
        )
      val storage = factory.create("common", scope.coroutineScope())

      assertThat(storage.files.path).isNull()
      assertThat(storage.cache.directory("coil").path).isNull()
      assertThat(FileSystem.SYSTEM.list(root)).isEmpty()
    } finally {
      scope.destroy()
      FileSystem.SYSTEM.deleteRecursively(root)
    }
  }

  @Test
  fun `runtime mode uses the standard preferences path in real common storage`() =
    runTestWithScope { scope ->
      val root = Files.createTempDirectory("storymile-storage").toString().toPath()
      try {
        val platform = platform(root = root, dispatcher = StandardTestDispatcher(testScheduler))
        val factory: Storage.Factory =
          RuntimeModeStorageFactory(
            real = DefaultStorage.Factory(platform),
            controller = lazy { FakeRuntimeModeController(RuntimeMode.Real) },
            appCoroutineScope = scope.coroutineScope(),
          )
        val persistent =
          factory.create(
            namespace = "common",
            coroutineScope = scope.coroutineScope(),
            mustBePersistent = true,
          )
        val modeKey = stringPreferencesKey("runtime_mode")
        persistent.preferences("runtime_mode").edit { it[modeKey] = "Fake" }

        val real = factory.create("common", scope.coroutineScope())
        assertThat(real.preferences("runtime_mode").data.first()[modeKey]).isEqualTo("Fake")
        assertThat(
            FileSystem.SYSTEM.exists(
              root / "common" / "preferences" / "72756e74696d655f6d6f6465.preferences_pb",
            ),
          )
          .isTrue()
      } finally {
        scope.destroy()
        FileSystem.SYSTEM.deleteRecursively(root)
      }
    }

  private fun platform(root: Path, dispatcher: CoroutineDispatcher): StoragePlatform =
    object : OkioStoragePlatform(fileSystem = FileSystem.SYSTEM, ioDispatcher = dispatcher) {
      override fun rootDirectory(): Path = root

      override fun cacheDirectory(): Path = root / "cache"
    }
}
