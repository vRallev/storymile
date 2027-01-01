package software.ralf.storymile.mediacontrols

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNotEqualTo
import assertk.assertions.isNull
import kotlin.test.Test

class ArtworkTokensTest {
  private val tokens = ArtworkTokens()
  private val cover = "https://example.org/podcast/cover.jpg"

  @Test
  fun `only issued tokens resolve until the profile changes`() {
    val token = tokens.token(cover)
    assertThat(tokens.source(cover)).isNull()
    assertThat(tokens.source(token)).isEqualTo(cover)
    assertThat(tokens.token(cover)).isEqualTo(token)

    tokens.clear()
    assertThat(tokens.token(cover)).isNotEqualTo(token)
    assertThat(tokens.source(token)).isNull()
  }

  @Test
  fun `packaged sample art is allowed but private files and other providers are not`() {
    val asset = "file:///android_asset/composeResources/sample/files/artwork/show.jpg"
    assertThat(tokens.source(tokens.token(asset))).isEqualTo(asset)
    assertThat(tokens.token("file:///data/user/0/private.jpg")).isNull()
    assertThat(tokens.token("content://another.provider/photo")).isNull()
    assertThat(tokens.token("file:///android_asset/composeResources/../../private.jpg")).isNull()
  }

  @Test
  fun `recently reused artwork survives browsing a large library`() {
    val stale = tokens.token(cover)
    val active = tokens.token("$cover?playing")
    repeat(2_000) {
      tokens.token("$cover?$it")
      tokens.token("$cover?playing")
    }
    assertThat(tokens.source(stale)).isNull()
    assertThat(tokens.source(active)).isEqualTo("$cover?playing")
  }
}
