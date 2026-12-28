package software.ralf.storymile

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test
import software.ralf.storymile.deeplinks.DeepLink
import software.ralf.storymile.deeplinks.DeepLinkHandler
import software.ralf.storymile.deeplinks.DefaultDeepLinkHandler

class AndroidDeepLinksTest {
  @Test
  fun `the latest tap during startup is delivered once and later taps open immediately`() {
    val links = AndroidDeepLinks()
    links.open(DeepLink.Library.History)
    links.open(DeepLink.Downloads)

    val handler: DeepLinkHandler = DefaultDeepLinkHandler()
    links.attach(handler)
    val first = checkNotNull(handler.pending.value)
    assertThat(first.destination).isEqualTo(DeepLink.Downloads)
    handler.consume(first)

    links.attach(handler)
    assertThat(handler.pending.value).isNull()
    links.open(DeepLink.Downloads)
    assertThat(handler.pending.value?.destination).isEqualTo(DeepLink.Downloads)
  }
}
