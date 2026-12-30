package software.ralf.storymile.mediacontrols

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.graphics.drawable.toBitmap
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.guava.future
import software.ralf.storymile.coil.loadPodcastArtworkBitmap

/** Reuse the app's disk cache and local artwork while Media3 publishes the text immediately. */
@OptIn(UnstableApi::class)
internal class SessionArtwork(private val context: Context, private val scope: CoroutineScope) :
  BitmapLoader by DataSourceBitmapLoader.Builder(context).build() {
  // Always return a request. Media3 can then discard a late cover from the previous episode
  // even if the new episode has no artwork URL.
  override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap> =
    metadata.artworkData?.let { decodeBitmap(it) } ?: loadBitmap(metadata.artworkUri ?: Uri.EMPTY)

  override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = scope.future {
    loadPodcastArtworkBitmap(context = context, artworkUrl = uri.toString())
      ?: context.applicationInfo
        .loadIcon(context.packageManager)
        .toBitmap(width = 192, height = 192)
  }
}
