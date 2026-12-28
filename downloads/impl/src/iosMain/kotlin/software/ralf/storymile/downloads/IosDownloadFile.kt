package software.ralf.storymile.downloads

import kotlinx.cinterop.ExperimentalForeignApi
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import software.ralf.storymile.downloads.EpisodeTransfer.Result
import software.ralf.storymile.downloads.EpisodeTransfer.Result.Failed

/** Resolve the destination inside each callback so scope cancellation invalidates stale tasks. */
@OptIn(ExperimentalForeignApi::class)
internal class IosDownloadFile(private val destination: () -> Path) {
  /** Move the system's temporary file only after validating the response and actual file length. */
  fun receive(response: NSHTTPURLResponse?, location: NSURL): Result {
    if (response == null) {
      return Failed(DownloadFailure.INVALID_RESPONSE)
    }
    val source = location.path?.toPath() ?: return Failed(DownloadFailure.STORAGE)
    return try {
      val size = FileSystem.SYSTEM.metadata(source).size ?: return Failed(DownloadFailure.STORAGE)
      val headers =
        EpisodeResponse(status = response.statusCode.toInt(), assembledSize = size) {
          response.valueForHTTPHeaderField(it)
        }
      val result = headers.finish(size)
      if (result is Result.Complete) {
        FileSystem.SYSTEM.atomicMove(source = source, target = destination())
      }
      result
    } catch (failure: Exception) {
      EpisodeTransfer.storageFailure(failure)
    }
  }

  /** This estimate must be synchronous because URLSession owns the download and its file. */
  fun availableBytes(): Long? {
    val directory =
      try {
        destination().parent ?: return null
      } catch (_: Exception) {
        return null
      }
    val attributes =
      NSFileManager.defaultManager.attributesOfFileSystemForPath(directory.toString(), error = null)
    return (attributes?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue
  }

  /** Discard a restored file with no remaining worker. Startup also removes orphaned partials. */
  fun discard() {
    try {
      FileSystem.SYSTEM.delete(destination())
    } catch (_: Exception) {
      // Profile deletion can already have invalidated the storage handle.
    }
  }
}
