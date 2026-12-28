package software.ralf.storymile.deeplinks

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test

class DeepLinkHandlerTest {
  @Test
  fun `acknowledging the previous tap cannot dismiss a second tap on the same link`() {
    val handler: DeepLinkHandler = DefaultDeepLinkHandler()
    handler.open(DeepLink.Downloads)
    val first = checkNotNull(handler.pending.value)
    handler.open(DeepLink.Downloads)
    handler.consume(first)
    val second = checkNotNull(handler.pending.value)
    assertThat(second.destination).isEqualTo(DeepLink.Downloads)
    handler.consume(second)
    assertThat(handler.pending.value).isNull()
  }
}
