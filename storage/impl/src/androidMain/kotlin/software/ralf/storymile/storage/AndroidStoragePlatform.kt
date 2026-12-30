package software.ralf.storymile.storage

import android.app.Application
import android.os.storage.StorageManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import software.ralf.app.platform.scope.coroutine.IoCoroutineDispatcher

/** Stores durable data and cache files in the application's private directories. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<StoragePlatform>())
class AndroidStoragePlatform(
  private val application: Application,
  @IoCoroutineDispatcher ioDispatcher: CoroutineDispatcher,
) : OkioStoragePlatform(FileSystem.SYSTEM, ioDispatcher) {
  // The roots belong to this application. DiskFiles still validates every path on each access.
  private val filesRoot by lazy { application.filesDir.absolutePath.toPath() / "storymile-storage" }
  private val cacheRoot by lazy { application.cacheDir.absolutePath.toPath() / "storymile-storage" }
  private val noBackupRoot by lazy {
    application.noBackupFilesDir.absolutePath.toPath() / "storymile-storage"
  }

  override fun rootDirectory(): Path = filesRoot

  override fun cacheDirectory(): Path = cacheRoot

  override fun noBackupDirectory(): Path = noBackupRoot

  override fun availableBytes(directory: Path): Long? {
    val manager = application.getSystemService(StorageManager::class.java) ?: return null
    return try {
      val volume = manager.getUuidForPath(File(directory.toString()))
      manager.getAllocatableBytes(volume)
    } catch (_: IOException) {
      // Some volumes cannot report allocatable space. Let the write determine the outcome.
      null
    }
  }
}
