package software.ralf.storymile.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import java.io.IOException
import java.io.InterruptedIOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

/** Adapts Media3's blocking loader thread to the shared episode reader. */
@OptIn(UnstableApi::class)
internal class EpisodeDataSource(private val episode: EpisodeBytes) : BaseDataSource(true) {
  private var uri: Uri? = null
  private var headers = emptyMap<String, List<String>>()
  private var position = 0L
  private var remaining: Long? = null

  override fun open(dataSpec: DataSpec): Long {
    transferInitializing(dataSpec)
    val info = load { episode.info() }
    position = dataSpec.position
    val available = info.length?.minus(position)
    if (available != null && available < 0) {
      throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
    }
    val requested = dataSpec.length.takeUnless { it == C.LENGTH_UNSET.toLong() }
    remaining = requested?.let { minOf(it, available ?: it) } ?: available
    headers =
      info.contentType
        ?.let { sortedMapOf(String.CASE_INSENSITIVE_ORDER, "Content-Type" to listOf(it)) }
        .orEmpty()
    uri = dataSpec.uri
    transferStarted(dataSpec)
    return requested ?: available ?: C.LENGTH_UNSET.toLong()
  }

  override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
    if (length == 0) {
      return 0
    }
    val count = minOf(length.toLong(), remaining ?: Long.MAX_VALUE, 64 * 1024L).toInt()
    if (count == 0) {
      return C.RESULT_END_OF_INPUT
    }
    val bytes = load { episode.read(position = position, maxBytes = count) }
    if (bytes.isEmpty()) {
      return C.RESULT_END_OF_INPUT
    }
    bytes.copyInto(destination = buffer, destinationOffset = offset)
    position += bytes.size
    remaining = remaining?.minus(bytes.size)
    bytesTransferred(bytes.size)
    return bytes.size
  }

  override fun getUri(): Uri? = uri

  override fun getResponseHeaders(): Map<String, List<String>> = headers

  override fun close() {
    if (uri != null) {
      uri = null
      headers = emptyMap()
      transferEnded()
    }
  }

  private fun <T> load(block: suspend () -> T): T =
    try {
      runBlocking { block() }
    } catch (failure: InterruptedException) {
      Thread.currentThread().interrupt()
      throw InterruptedIOException(failure.message).apply { initCause(failure) }
    } catch (failure: CancellationException) {
      throw InterruptedIOException(failure.message).apply { initCause(failure) }
    } catch (failure: Exception) {
      throw IOException(failure.message, failure)
    }
}
