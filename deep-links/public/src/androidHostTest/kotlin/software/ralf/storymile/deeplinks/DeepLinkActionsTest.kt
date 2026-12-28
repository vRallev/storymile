package software.ralf.storymile.deeplinks

import android.content.Intent
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test

class DeepLinkActionsTest {
  @Test
  fun `each notification action opens its own destination`() {
    val destinations =
      listOf(
        DeepLink.Downloads,
        DeepLink.Settings,
        DeepLink.Library.Queue,
        DeepLink.Library.History,
        DeepLink.Library.Saved,
        DeepLink.Library.Shows,
      )
    for (destination in destinations) {
      val action = DeepLinkActions.encode(destination)
      assertThat(DeepLinkActions.decode(action, Intent.FLAG_ACTIVITY_SINGLE_TOP))
        .isEqualTo(destination)
    }
  }

  @Test
  fun `ordinary launches and Recents leave navigation unchanged`() {
    assertThat(DeepLinkActions.decode(Intent.ACTION_MAIN, 0)).isNull()
    assertThat(DeepLinkActions.decode(null, 0)).isNull()
    val action = DeepLinkActions.encode(DeepLink.Downloads)
    val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY
    assertThat(DeepLinkActions.decode(action, flags)).isNull()
  }
}
