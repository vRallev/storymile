package software.ralf.storymile.player

import kotlin.js.JsAny
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

internal external interface BrowserEpisodeSource : JsAny {
  val url: String

  fun close()
}

internal fun openBrowserEpisodeSource(
  episode: EstimatingEpisodeBytes,
  coroutineScope: CoroutineScope,
  onEstimate: (Long?) -> Unit,
): BrowserEpisodeSource? {
  val observation =
    episode.estimatedDurationMillis.onEach { onEstimate(it) }.launchIn(coroutineScope)
  return registerBrowserEpisodeSource(
      onInfo = { reply ->
        val job = coroutineScope.launch {
          try {
            val info = episode.info()
            reply.info(length = info.length?.toDouble() ?: -1.0, contentType = info.contentType)
          } catch (exception: CancellationException) {
            reply.fail("The episode request was canceled.")
            throw exception
          } catch (exception: Exception) {
            reply.fail(exception.message ?: "Could not open the episode.")
          }
        }
        reply.onCancel { job.cancel() }
      },
      onRead = { position, size, reply ->
        val job = coroutineScope.launch {
          try {
            val bytes = episode.read(position = position.toLong(), maxBytes = size)
            val buffer = createEpisodeBuffer(bytes.size)
            for (index in bytes.indices) {
              writeEpisodeByte(buffer = buffer, index = index, value = bytes[index].toInt())
            }
            reply.bytes(buffer)
          } catch (exception: CancellationException) {
            reply.fail("The episode request was canceled.")
            throw exception
          } catch (exception: Exception) {
            reply.fail(exception.message ?: "Could not read the episode.")
          }
        }
        reply.onCancel { job.cancel() }
      },
      onClose = {
        observation.cancel()
        episode.close()
        // A fallback can keep the same URL while switching to a different media response.
        onEstimate(null)
      },
    )
    .also {
      if (it == null) {
        observation.cancel()
      }
    }
}

@JsFun("() => globalThis.storymileEpisodeMedia?.isAvailable() ?? false")
internal external fun isBrowserEpisodeMediaAvailable(): Boolean

private external interface BrowserEpisodeReply : JsAny {
  fun onCancel(callback: () -> Unit)

  fun info(length: Double, contentType: String?)

  fun bytes(bytes: JsAny)

  fun fail(message: String)
}

@JsFun(
  "(onInfo, onRead, onClose) => globalThis.storymileEpisodeMedia?.open(onInfo, onRead, onClose) ?? null",
)
private external fun registerBrowserEpisodeSource(
  onInfo: (BrowserEpisodeReply) -> Unit,
  onRead: (Double, Int, BrowserEpisodeReply) -> Unit,
  onClose: () -> Unit,
): BrowserEpisodeSource?

@JsFun("(size) => new Uint8Array(size)") private external fun createEpisodeBuffer(size: Int): JsAny

@JsFun("(buffer, index, value) => { buffer[index] = value; }")
private external fun writeEpisodeByte(buffer: JsAny, index: Int, value: Int)
