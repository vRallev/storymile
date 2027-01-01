package software.ralf.storymile.mediacontrols

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import software.ralf.storymile.coil.loadPodcastArtworkBitmap

/** Streams cached covers to Android Auto without putting bitmaps into browse results. */
class MediaArtworkProvider : ContentProvider() {
  override fun onCreate(): Boolean = true

  override fun getType(uri: Uri): String = "image/png"

  override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
    val token = uri.pathSegments.singleOrNull()
    val url = active.get()?.source(token)
    if (mode != "r" || url == null) {
      throw FileNotFoundException("Unknown or expired artwork")
    }

    // The platform invokes the writer on a worker thread and closes the pipe when it returns.
    return openPipeHelper(uri, getType(uri), null, url) { output, _, _, _, _ ->
      val bitmap = runBlocking {
        loadPodcastArtworkBitmap(context = checkNotNull(context), artworkUrl = url)
      }
      // A profile change while Coil was loading must invalidate this request too.
      if (bitmap != null && active.get()?.source(token) == url) {
        try {
          FileOutputStream(output.fileDescriptor).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
          }
        } catch (_: IOException) {
          // The browser can close the stream when an item scrolls out of view.
        }
      }
    }
  }

  // The provider has no browsable table or write operations.
  override fun query(
    uri: Uri,
    projection: Array<out String>?,
    selection: String?,
    selectionArgs: Array<out String>?,
    sortOrder: String?,
  ): Cursor? = null

  override fun insert(uri: Uri, values: ContentValues?): Uri? = null

  override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

  override fun update(
    uri: Uri,
    values: ContentValues?,
    selection: String?,
    selectionArgs: Array<out String>?,
  ): Int = 0

  internal companion object {
    /** Android creates the provider before the service. Retain no profile or service references. */
    val active = AtomicReference<ArtworkTokens>()
  }
}
