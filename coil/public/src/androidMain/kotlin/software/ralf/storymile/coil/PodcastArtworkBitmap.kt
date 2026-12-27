package software.ralf.storymile.coil

import android.content.Context
import android.graphics.Bitmap
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale
import coil3.toBitmap
import kotlinx.coroutines.CancellationException

/** Loads a software bitmap for a notification. Returns null if the artwork is unavailable. */
suspend fun loadPodcastArtworkBitmap(context: Context, artworkUrl: String): Bitmap? {
  if (artworkUrl.isBlank()) {
    return null
  }
  return try {
    val request =
      ImageRequest.Builder(context)
        .data(artworkUrl)
        // Share the disk cache without replacing a larger cover in memory.
        .memoryCacheKeyExtra(key = "storymile.notification", value = "true")
        .size(192)
        .scale(Scale.FIT)
        .precision(Precision.EXACT)
        .allowHardware(false)
        .build()
    val result = SingletonImageLoader.get(context).execute(request)
    (result as? SuccessResult)?.image?.toBitmap()
  } catch (exception: CancellationException) {
    throw exception
  } catch (_: Exception) {
    // An unusable cover must not interrupt the work that owns the notification.
    null
  }
}
