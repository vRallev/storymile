package software.ralf.storymile.storage

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineDispatcher
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.Foundation.numberWithBool
import software.ralf.app.platform.scope.coroutine.IoCoroutineDispatcher

/** Stores durable data in Application Support and cache files in Caches within the app sandbox. */
@OptIn(ExperimentalForeignApi::class)
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<StoragePlatform>())
class IosStoragePlatform(@IoCoroutineDispatcher ioDispatcher: CoroutineDispatcher) :
  OkioStoragePlatform(FileSystem.SYSTEM, ioDispatcher) {
  override fun rootDirectory(): Path {
    val applicationSupportDirectory =
      NSFileManager.defaultManager.URLForDirectory(
        directory = NSApplicationSupportDirectory,
        inDomain = NSUserDomainMask,
        appropriateForURL = null,
        create = true,
        error = null,
      )
    return requireNotNull(applicationSupportDirectory?.path).toPath() / "Storymile" / "storage"
  }

  override fun cacheDirectory(): Path {
    val cachesDirectory =
      NSFileManager.defaultManager.URLForDirectory(
        directory = NSCachesDirectory,
        inDomain = NSUserDomainMask,
        appropriateForURL = null,
        create = true,
        error = null,
      )
    return requireNotNull(cachesDirectory?.path).toPath() / "Storymile" / "storage"
  }

  override fun excludeFromBackup(directory: Path) {
    val url = NSURL.fileURLWithPath(directory.toString(), isDirectory = true)
    val excluded =
      url.setResourceValue(
        value = NSNumber.numberWithBool(true),
        forKey = NSURLIsExcludedFromBackupKey,
        error = null,
      )
    if (!excluded) {
      throw IOException("Could not exclude large files from backup.")
    }
  }

  override fun availableBytes(directory: Path): Long? {
    val attributes =
      NSFileManager.defaultManager.attributesOfFileSystemForPath(directory.toString(), error = null)
    return (attributes?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue
  }
}
