package software.ralf.storymile.downloads

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import kotlin.test.Test
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import software.ralf.storymile.downloads.EpisodeTransfer.Result.Complete
import software.ralf.storymile.downloads.EpisodeTransfer.Result.Failed

class IosDownloadFileTest {
  @Test
  fun `only a validated response moves out of the system temporary directory`() {
    val directory = NSTemporaryDirectory().toPath() / NSUUID().UUIDString
    val source = directory / "system.tmp"
    val target = directory / "episode.part"
    val location = NSURL.fileURLWithPath(source.toString())
    val file = IosDownloadFile { target }
    FileSystem.SYSTEM.createDirectory(directory)
    try {
      FileSystem.SYSTEM.write(source) { writeUtf8("audio") }
      assertThat(file.receive(response(length = 6), location))
        .isEqualTo(Failed(DownloadFailure.NETWORK))
      assertThat(file.receive(response(length = 5, status = 206), location))
        .isEqualTo(Failed(DownloadFailure.INVALID_RESPONSE))
      assertThat(FileSystem.SYSTEM.exists(target)).isFalse()
      assertThat(FileSystem.SYSTEM.exists(source)).isTrue()

      assertThat(file.receive(response(length = 5), location))
        .isEqualTo(Complete(byteCount = 5, contentType = "audio/mpeg"))
      assertThat(FileSystem.SYSTEM.exists(source)).isFalse()
      assertThat(FileSystem.SYSTEM.read(target) { readUtf8() }).isEqualTo("audio")
      file.discard()
      assertThat(FileSystem.SYSTEM.exists(target)).isFalse()
    } finally {
      FileSystem.SYSTEM.deleteRecursively(directory)
    }
  }

  private fun response(length: Long, status: Long = 200): NSHTTPURLResponse =
    NSHTTPURLResponse(
      uRL = checkNotNull(NSURL.URLWithString("https://example.test/episode.mp3")),
      statusCode = status,
      HTTPVersion = "HTTP/1.1",
      headerFields = mapOf("content-length" to length.toString(), "content-type" to "audio/mpeg"),
    )
}
