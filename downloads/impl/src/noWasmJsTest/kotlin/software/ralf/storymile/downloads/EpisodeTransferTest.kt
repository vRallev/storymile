package software.ralf.storymile.downloads

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import kotlin.test.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.downloads.EpisodeTransfer.Result.Complete
import software.ralf.storymile.downloads.EpisodeTransfer.Result.Failed
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.podcast.EpisodeAudioSource
import software.ralf.storymile.storage.testing.FakeStorage

class EpisodeTransferTest {
  @Test
  fun `a background file delivered before the worker attaches is verified and published`() =
    runTest {
      val files = EpisodeDownloadFiles(FakeStorage())
      files.append(downloadId = 1, offset = 0, bytes = byteArrayOf(1, 2))
      val client = Client { Response() }
      val transfer =
        EpisodeTransfer(client, files) { _, _, _ ->
          Complete(byteCount = 2, contentType = "audio/mpeg")
        }

      assertThat(transfer.download(1, URL) { _, _ -> })
        .isEqualTo(Complete(byteCount = 2, contentType = "audio/mpeg"))
      assertThat(files.publishedSize(1)).isEqualTo(2L)
      // A native success without a corresponding file must not mark a request complete.
      assertThat(transfer.download(2, URL) { _, _ -> }).isEqualTo(Failed(DownloadFailure.STORAGE))
      assertThat(files.publishedSize(2)).isNull()
      assertThat(client.attempts).isEqualTo(0)
    }

  @Test
  fun `a background transfer returns its first failure without starting a second source`() =
    runTest {
      val files = EpisodeDownloadFiles(FakeStorage())
      val client = Client { Response() }
      var attempts = 0
      val transfer =
        EpisodeTransfer(client, files) { _, _, _ ->
          attempts++
          Failed(DownloadFailure.NETWORK)
        }

      assertThat(transfer.download(1, URL) { _, _ -> }).isEqualTo(Failed(DownloadFailure.NETWORK))
      assertThat(attempts).isEqualTo(1)
      assertThat(client.attempts).isEqualTo(0)
    }

  @Test
  fun `a profile without native storage streams its configured audio source`() = runTest {
    val files = EpisodeDownloadFiles(FakeStorage())
    val client = Client { Response() }
    val transfer = EpisodeTransfer(client, files) { _, _, _ -> null }
    assertThat(transfer.download(1, URL) { _, _ -> })
      .isEqualTo(Complete(byteCount = 1, contentType = "audio/mpeg"))
    assertThat(client.attempts).isEqualTo(1)
  }

  @Test
  fun `a stream without a length reports stored bytes and can use all available space`() = runTest {
    val storage = FakeStorage().apply { availableBytes = 3 }
    val files = EpisodeDownloadFiles(storage)
    val client = Client {
      Response(chunks = listOf(byteArrayOf(1), byteArrayOf(2), byteArrayOf(3)))
    }
    val progress = mutableListOf<Pair<Long, Long?>>()
    val result =
      EpisodeTransfer(client, files).download(1, URL) { bytes, total ->
        progress += bytes to total
      }

    assertThat(progress).isEqualTo(listOf(1L to null, 3L to null))
    assertThat(result).isEqualTo(Complete(byteCount = 3, contentType = "audio/mpeg"))
    assertThat(files.read(downloadId = 1, offset = 0, maxBytes = 4))
      .isNotNull()
      .isEqualTo(byteArrayOf(1, 2, 3))
  }

  @Test
  fun `packet boundaries preserve the first progress update and the final partial block`() =
    runTest {
      val files = EpisodeDownloadFiles(FakeStorage())
      val first = byteArrayOf(1)
      val middle = ByteArray(128 * 1024) { (it % 251).toByte() }
      val last = byteArrayOf(2, 3)
      val client = Client {
        Response(
          chunks =
            listOf(
              first,
              middle.copyOf(17),
              middle.copyOfRange(fromIndex = 17, toIndex = middle.size),
              last,
            ),
        )
      }
      val progress = mutableListOf<Long>()
      val result = EpisodeTransfer(client, files).download(1, URL) { bytes, _ -> progress += bytes }

      val expected = first + middle + last
      assertThat(progress).isEqualTo(listOf(1L, 1L + middle.size, expected.size.toLong()))
      assertThat(result)
        .isEqualTo(Complete(byteCount = expected.size.toLong(), contentType = "audio/mpeg"))
      assertThat(files.read(downloadId = 1, offset = 0, maxBytes = expected.size))
        .isNotNull()
        .isEqualTo(expected)
    }

  @Test
  fun `a retry cannot mix bytes from a stale partial or a truncated response`() = runTest {
    val files = EpisodeDownloadFiles(FakeStorage())
    files.append(downloadId = 1, offset = 0, bytes = byteArrayOf(9))
    val client = Client { attempt ->
      val bytes = if (attempt == 1) byteArrayOf(1) else byteArrayOf(2, 3)
      Response(chunks = listOf(bytes), length = "2")
    }
    val transfer = EpisodeTransfer(client, files)
    val progress = mutableListOf<Pair<Long, Long?>>()
    val truncated = transfer.download(1, URL) { bytes, total -> progress += bytes to total }
    assertThat(truncated).isEqualTo(Failed(DownloadFailure.NETWORK))
    assertThat(files.partialSize(1)).isEqualTo(0L)
    val result = transfer.download(1, URL) { bytes, total -> progress += bytes to total }

    assertThat(progress).isEqualTo(listOf(1L to 2L, 2L to 2L))
    assertThat(result).isEqualTo(Complete(byteCount = 2, contentType = "audio/mpeg"))
    assertThat(files.read(downloadId = 1, offset = 0, maxBytes = 3))
      .isNotNull()
      .isEqualTo(byteArrayOf(2, 3))
  }

  @Test
  fun `a network retry appends the missing bytes and only requires space for those bytes`() =
    runTest {
      val storage = FakeStorage()
      val files = EpisodeDownloadFiles(storage)
      val client = Client { attempt ->
        when (attempt) {
          1 -> Response(length = "3", etag = TAG, finish = { error("Disconnected") })
          2 -> Response(status = 503)
          else ->
            Response(
              status = 206,
              etag = TAG,
              range = "bytes 1-2/3",
              length = "2",
              chunks = listOf(byteArrayOf(2, 3)),
            )
        }
      }
      val transfer = EpisodeTransfer(client, files)
      repeat(2) {
        assertThat(transfer.download(1, URL) { _, _ -> }).isEqualTo(Failed(DownloadFailure.NETWORK))
      }

      storage.availableBytes = 2
      val progress = mutableListOf<Pair<Long, Long?>>()
      val result = transfer.download(1, URL) { bytes, total -> progress += bytes to total }
      assertThat(result).isEqualTo(Complete(byteCount = 3, contentType = "audio/mpeg"))
      assertThat(progress).isEqualTo(listOf(1L to 3L, 3L to 3L))
      assertThat(files.read(downloadId = 1, offset = 0, maxBytes = 4))
        .isNotNull()
        .isEqualTo(byteArrayOf(1, 2, 3))
    }

  @Test
  fun `a full response replaces the old recording without a second request`() = runTest {
    val files = EpisodeDownloadFiles(FakeStorage())
    files.resetPartial(downloadId = 1, etag = TAG, total = 2)
    files.append(downloadId = 1, offset = 0, bytes = byteArrayOf(9))
    val client = Client { Response(chunks = listOf(byteArrayOf(2, 3)), etag = "\"new\"") }

    EpisodeTransfer(client, files).download(1, URL) { _, _ -> }

    assertThat(client.attempts).isEqualTo(1)
    assertThat(files.read(downloadId = 1, offset = 0, maxBytes = 3))
      .isNotNull()
      .isEqualTo(byteArrayOf(2, 3))
  }

  @Test
  fun `an unusable range falls back to one full request`() = runTest {
    for (rejected in
      listOf(
        Response(status = 416),
        Response(status = 206, etag = TAG, range = "bytes 0-1/2"),
        Response(status = 206, etag = "\"new\"", range = "bytes 1-1/2"),
      )) {
      val files = EpisodeDownloadFiles(FakeStorage())
      files.resetPartial(downloadId = 1, etag = TAG, total = 2)
      files.append(downloadId = 1, offset = 0, bytes = byteArrayOf(9))
      val client = Client { if (it == 1) rejected else Response() }

      EpisodeTransfer(client, files).download(1, URL) { _, _ -> }

      assertThat(client.attempts).isEqualTo(2)
      assertThat(files.read(downloadId = 1, offset = 0, maxBytes = 2))
        .isNotNull()
        .isEqualTo(byteArrayOf(1))
    }
  }

  @Test
  fun `only transient HTTP failures forward the server retry limit`() = runTest {
    for (status in listOf(408, 429, 503, 404)) {
      val client = Client { Response(status = status, retryAfter = "120") }
      val files = EpisodeDownloadFiles(FakeStorage())
      val result = EpisodeTransfer(client, files).download(1, URL) { _, _ -> }

      val expected =
        if (status == 404) {
          Failed(DownloadFailure.INVALID_RESPONSE)
        } else {
          Failed(reason = DownloadFailure.NETWORK, retryAfter = "120")
        }
      assertThat(client.attempts).isEqualTo(1)
      assertThat(result).isEqualTo(expected)
      assertThat(files.publishedSize(1)).isNull()
    }
  }

  @Test
  fun `a connection failure returns control to the scheduler immediately`() = runTest {
    val client = Client { error("Connection lost") }
    val transfer = EpisodeTransfer(client, EpisodeDownloadFiles(FakeStorage()))
    assertThat(transfer.download(1, URL) { _, _ -> }).isEqualTo(Failed(DownloadFailure.NETWORK))
    assertThat(client.attempts).isEqualTo(1)
  }

  @Test
  fun `a playlist URL cannot be saved as a playable file`() = runTest {
    val client = Client { Response() }
    val transfer = EpisodeTransfer(client, EpisodeDownloadFiles(FakeStorage()))
    val result = transfer.download(1, "https://example.test/playlist.M3U8?token=1") { _, _ -> }
    assertThat(result).isEqualTo(Failed(DownloadFailure.INVALID_RESPONSE))
    assertThat(client.attempts).isEqualTo(0)
  }

  @Test
  fun `error pages partial responses and invalid lengths never publish`() = runTest {
    for (response in
      listOf(
        Response(status = 404),
        Response(status = 206),
        Response(type = "application/vnd.apple.mpegurl"),
        Response(type = "audio/mpegurl"),
        Response(type = "text/html; charset=utf-8"),
        Response(length = "invalid"),
        Response(length = "1", chunks = listOf(byteArrayOf(1), byteArrayOf(2))),
        Response(chunks = emptyList()),
      )) {
      val client = Client { response }
      val files = EpisodeDownloadFiles(FakeStorage())
      val result = EpisodeTransfer(client, files).download(1, URL) { _, _ -> }

      assertThat(client.attempts).isEqualTo(1)
      assertThat(result).isEqualTo(Failed(DownloadFailure.INVALID_RESPONSE))
      assertThat(files.partialSize(1)).isEqualTo(0L)
      assertThat(files.read(downloadId = 1, offset = 0, maxBytes = 1)).isNull()
    }
  }

  @Test
  fun `known and unknown sizes stop before exhausting the volume and free the partial`() = runTest {
    for (length in listOf("2", null)) {
      val storage = FakeStorage().apply { availableBytes = 1 }
      val files = EpisodeDownloadFiles(storage)
      val client = Client {
        Response(length = length, chunks = listOf(byteArrayOf(1), byteArrayOf(2)))
      }
      val result = EpisodeTransfer(client, files).download(1, URL) { _, _ -> }

      assertThat(result)
        .isEqualTo(
          Failed(
            reason = DownloadFailure.INSUFFICIENT_STORAGE,
            requiredBytes = 2L,
          ),
        )
      assertThat(storage.writeCount).isEqualTo(if (length == null) 1 else 0)
      assertThat(files.partialSize(1)).isEqualTo(0L)
      assertThat(client.attempts).isEqualTo(1)
    }
  }

  @Test
  fun `a full disk after the estimate and a failed rename never retry the request`() = runTest {
    val storage = FakeStorage().apply { availableBytes = 1024 }
    val files = EpisodeDownloadFiles(storage)
    val client = Client { Response(length = "1") }
    val transfer = EpisodeTransfer(client, files)
    storage.writeFailure = Exception("ENOSPC")
    val full = transfer.download(1, URL) { _, _ -> }
    assertThat(full).isEqualTo(Failed(DownloadFailure.INSUFFICIENT_STORAGE))

    storage.writeFailure = null
    val rename = transfer.download(1, URL) { _, _ -> storage.writeFailure = Exception("Read only") }
    assertThat(rename).isEqualTo(Failed(DownloadFailure.STORAGE))
    assertThat(files.partialSize(1)).isEqualTo(0L)
    assertThat(files.read(downloadId = 1, offset = 0, maxBytes = 1)).isNull()
    assertThat(client.attempts).isEqualTo(2)
  }

  @Test
  fun `cancellation while waiting for EOF never publishes or retries`() = runTest {
    val written = CompletableDeferred<Unit>()
    val files = EpisodeDownloadFiles(FakeStorage())
    val client = Client { Response(length = "1", finish = { awaitCancellation() }) }
    val job = launch {
      EpisodeTransfer(client, files).download(1, URL) { _, _ -> written.complete(Unit) }
    }
    written.await()
    job.cancelAndJoin()

    assertThat(files.read(downloadId = 1, offset = 0, maxBytes = 1)).isNull()
    assertThat(client.attempts).isEqualTo(1)
  }

  private companion object {
    const val TAG = "\"original\""
    const val URL = "https://example.com/episode.mp3"
  }

  private class Client(private val response: (Int) -> Response) : EpisodeAudioSource {
    var attempts = 0
      private set

    override suspend fun stream(
      url: String,
      resume: EpisodeAudioSource.Resume?,
      onResponse: suspend (HttpClient.StreamResponse) -> Unit,
    ) {
      attempts++
      onResponse(response(attempts))
    }
  }

  private class Response(
    override val status: Int = 200,
    private val type: String = "audio/mpeg",
    private val length: String? = null,
    private val range: String? = null,
    private val etag: String? = null,
    private val retryAfter: String? = null,
    chunks: List<ByteArray> = listOf(byteArrayOf(1)),
    private val finish: suspend () -> Unit = {},
  ) : HttpClient.StreamResponse {
    private val packets = chunks.iterator()

    override fun header(name: String): String? =
      when (name) {
        "Content-Type" -> type
        "Content-Length" -> length
        "Content-Range" -> range
        "ETag" -> etag
        "Retry-After" -> retryAfter
        else -> null
      }

    override suspend fun read(maxBytes: Int): ByteArray {
      if (packets.hasNext()) {
        return packets.next().also { check(it.size <= maxBytes) }
      }
      finish()
      return byteArrayOf()
    }
  }
}
