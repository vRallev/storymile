package software.ralf.storymile.player

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import platform.AVFoundation.AVAssetResourceLoader
import platform.AVFoundation.AVAssetResourceLoaderDelegateProtocol
import platform.AVFoundation.AVAssetResourceLoadingRequest
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSLocalizedDescriptionKey
import platform.Foundation.dataWithBytes
import platform.UniformTypeIdentifiers.UTType
import platform.darwin.NSObject

/** Responds to AVPlayer byte requests. All delegate callbacks run on the main queue. */
@OptIn(ExperimentalForeignApi::class)
internal class IosEpisodeResourceLoader(
  private val episode: EstimatingEpisodeBytes,
  private val filenameExtension: String,
  private val coroutineScope: CoroutineScope,
  private val mainDispatcher: CoroutineDispatcher,
) : NSObject(), AVAssetResourceLoaderDelegateProtocol {
  val estimatedDurationMillis: Long?
    get() = episode.estimatedDurationMillis.value

  var requiresDirectPlayback = false
    private set

  var representationChange: EpisodeRepresentationChangedException? = null
    private set

  private var closed = false
  private val jobs = mutableMapOf<AVAssetResourceLoadingRequest, Job>()

  @ObjCSignatureOverride
  override fun resourceLoader(
    resourceLoader: AVAssetResourceLoader,
    shouldWaitForLoadingOfRequestedResource: AVAssetResourceLoadingRequest,
  ): Boolean {
    if (closed || requiresDirectPlayback || representationChange != null) {
      return false
    }
    val request = shouldWaitForLoadingOfRequestedResource
    val job =
      coroutineScope.launch(context = mainDispatcher, start = CoroutineStart.LAZY) {
        try {
          load(request)
        } catch (failure: CancellationException) {
          throw failure
        } catch (failure: Exception) {
          if (failure is EpisodeRepresentationChangedException) {
            representationChange = failure
          }
          request.finishLoadingWithError(loadingError(failure.message ?: "Could not read audio."))
        } finally {
          jobs.remove(request)
        }
      }
    jobs[request] = job
    job.start()
    return true
  }

  @ObjCSignatureOverride
  override fun resourceLoader(
    resourceLoader: AVAssetResourceLoader,
    didCancelLoadingRequest: AVAssetResourceLoadingRequest,
  ) {
    jobs.remove(didCancelLoadingRequest)?.cancel()
  }

  fun close() {
    closed = true
    jobs.values.toList().forEach { it.cancel() }
    jobs.clear()
    episode.close()
  }

  private suspend fun load(request: AVAssetResourceLoadingRequest) {
    val info = episode.info()
    currentCoroutineContext().ensureActive()
    val content = request.contentInformationRequest
    val type = content?.let { contentType(info.contentType) }
    val length = info.length
    val allowed = content?.allowedContentTypes.orEmpty()
    if (
      length == null ||
        (content != null && (type == null || allowed.isNotEmpty() && type !in allowed))
    ) {
      requiresDirectPlayback = true
      request.finishLoadingWithError(loadingError("The episode requires direct playback."))
      return
    }
    if (content != null) {
      content.contentType = type
      content.contentLength = length
      // The shared reader can also reach offsets by reading sequentially when ranges are absent.
      content.byteRangeAccessSupported = true
    }
    val data = request.dataRequest
    if (data != null) {
      var position = maxOf(data.requestedOffset, data.currentOffset)
      val available = (length - data.requestedOffset).coerceAtLeast(0)
      val count =
        if (data.requestsAllDataToEndOfResource) {
          available
        } else {
          minOf(available, data.requestedLength)
        }
      val end = data.requestedOffset + count
      while (position < end) {
        val bytes =
          episode.read(position = position, maxBytes = minOf(end - position, 64 * 1024L).toInt())
        currentCoroutineContext().ensureActive()
        if (bytes.isEmpty()) {
          break
        }
        data.respondWithData(
          bytes.usePinned {
            NSData.dataWithBytes(bytes = it.addressOf(0), length = bytes.size.toULong())
          },
        )
        position += bytes.size
        yield()
      }
    }
    request.finishLoading()
  }

  private fun contentType(contentType: String?): String? {
    val mimeType = contentType?.substringBefore(';')?.trim()?.lowercase()
    if (mimeType?.endsWith("mpegurl") == true) {
      return null
    }
    val fromMime =
      mimeType
        ?.takeIf { it.startsWith("audio/") || it.startsWith("video/") || it == "application/ogg" }
        ?.let { UTType.typeWithMIMEType(it) }
        ?.takeIf { it.declared }
    return (fromMime
        ?: filenameExtension
          .takeIf { it.isNotEmpty() }
          ?.let { UTType.typeWithFilenameExtension(it) }
          ?.takeIf { it.declared })
      ?.identifier
  }

  private fun loadingError(message: String): NSError =
    NSError.errorWithDomain(
      domain = "software.ralf.storymile.player",
      code = 1,
      userInfo = mapOf(NSLocalizedDescriptionKey to message),
    )
}
