package software.ralf.storymile.discovery

import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlin.test.Test

class ApplePodcastArtworkTest {
  @Test
  fun `larger artwork preserves the asset path format and URL parameters`() {
    val url =
      "https://is1-ssl.mzstatic.com/image/thumb/Podcasts/100x100/cover.jpg/100x100bb.png?token=100x100#artwork"

    assertThat(ApplePodcastArtwork.highResolutionUrl(url))
      .isEqualTo(
        "https://is1-ssl.mzstatic.com/image/thumb/Podcasts/100x100/cover.jpg/1200x1200bb.png?token=100x100#artwork",
      )
  }

  @Test
  fun `chart thumbnails retain their image format`() {
    val path = "https://is2-ssl.mzstatic.com/image/thumb/Podcasts/cover/"
    for (extension in listOf("png", "jpg")) {
      assertThat(ApplePodcastArtwork.highResolutionUrl(path + "170x170bb.$extension"))
        .isEqualTo(path + "1200x1200bb.$extension")
    }
  }

  @Test
  fun `large artwork and unrecognized URLs are preserved`() {
    listOf(
        "https://is1-ssl.mzstatic.com/image/thumb/cover/1200x1200bb.jpg",
        "https://is1-ssl.mzstatic.com/image/thumb/cover/3000x3000bb.jpg",
        "https://example.invalid/100x100bb.png",
        "https://is1-ssl.mzstatic.com/image/thumb/original.jpg?next=/600x600bb.jpg",
        "https://is2-ssl.mzstatic.com/image/thumb/cover#part/100x100bb.jpg",
        "https://is@-ssl.mzstatic.com/image/thumb/cover/600x600bb.jpg",
        "https://mzstatic.com.example.invalid/100x100bb.png",
        "https://notmzstatic.com/100x100bb.png",
        "https://is1-ssl.mzstatic.com/image/thumb/cover/100x200bb.jpg",
        "https://is1-ssl.mzstatic.com/image/thumb/cover/0x0bb.jpg",
        "https://is1-ssl.mzstatic.com/image/thumb/cover/9999999999x9999999999bb.jpg",
        "https://is1-ssl.mzstatic.com/image/thumb/cover/original.jpg",
        "https://is1-ssl.mzstatic.com/image/thumb/cover/100x100-unknown.jpg",
        "not a URL",
      )
      .forEach { url -> assertThat(ApplePodcastArtwork.highResolutionUrl(url)).isEqualTo(url) }
  }
}
