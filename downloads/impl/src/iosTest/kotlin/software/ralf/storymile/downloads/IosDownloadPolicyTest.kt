package software.ralf.storymile.downloads

import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlin.time.Instant
import software.ralf.storymile.downloads.DownloadGate.Access
import software.ralf.storymile.downloads.DownloadRepository.Status

class IosDownloadPolicyTest {
  private val choices = DownloadPreferences.State(isLoaded = true, automaticQueue = true)

  @Test
  fun `pending tasks can be restored before the first route update without starting a new request`() {
    val waiting = IosDownloadPolicy(Access.ENABLED, choices)
    assertThat(waiting.canStart).isFalse()
    assertThat(waiting.canRestore(automatic = true, status = Status.WaitingForNetwork)).isTrue()
    val retry = Status.Retrying(Instant.DISTANT_FUTURE)
    assertThat(waiting.canRestore(automatic = false, status = retry)).isFalse()
    assertThat(waiting.canRestore(automatic = false, status = Status.Complete(1))).isFalse()

    val locked = IosDownloadPolicy(Access.LOCKED, choices)
    assertThat(locked.canRestore(automatic = false, status = Status.Pending)).isFalse()
    val manual = IosDownloadPolicy(Access.ENABLED, choices.copy(automaticQueue = false))
    assertThat(manual.canRestore(automatic = true, status = Status.Pending)).isFalse()
    assertThat(manual.canRestore(automatic = false, status = Status.Pending)).isTrue()
  }

  @Test
  fun `only a temporary connection restriction keeps the native task on worker cancellation`() {
    val wifi = choices.copy(network = DownloadPreferences.Network.WIFI)
    val connected = IosDownloadPolicy(Access.ENABLED, wifi)
    val request = checkNotNull(connected.request("https://example.test/episode.mp3"))
    val cellular = choices.copy(network = DownloadPreferences.Network.OTHER)

    assertThat(IosDownloadPolicy(Access.ENABLED, choices).canPause(request)).isTrue()
    assertThat(IosDownloadPolicy(Access.ENABLED, cellular).canPause(request)).isTrue()
    assertThat(connected.canPause(request)).isFalse()
    assertThat(IosDownloadPolicy(Access.LOCKED, choices).canPause(request)).isFalse()
    val changed = IosDownloadPolicy(Access.ENABLED, choices.copy(wifiOnly = false))
    assertThat(changed.canPause(request)).isFalse()
  }

  @Test
  fun `changing the WiFi choice replaces native requests in either direction`() {
    val wifi =
      IosDownloadPolicy(Access.ENABLED, choices.copy(network = DownloadPreferences.Network.WIFI))
    val cellular = IosDownloadPolicy(Access.ENABLED, choices.copy(wifiOnly = false))
    val url = "https://example.test/episode.mp3"
    val restricted = checkNotNull(wifi.request(url))
    val unrestricted = checkNotNull(cellular.request(url))
    assertThat(restricted.allowsCellularAccess).isFalse()
    assertThat(unrestricted.allowsCellularAccess).isTrue()
    assertThat(wifi.matches(restricted)).isTrue()
    assertThat(wifi.matches(unrestricted)).isFalse()
    assertThat(cellular.matches(restricted)).isFalse()
    assertThat(cellular.matches(unrestricted)).isTrue()
    assertThat(wifi.request("file:///user/episode.mp3")).isNull()
  }
}
