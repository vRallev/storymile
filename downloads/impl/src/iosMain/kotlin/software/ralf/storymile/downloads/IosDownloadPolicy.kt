package software.ralf.storymile.downloads

import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.setValue
import software.ralf.storymile.downloads.DownloadRepository.Status

/** Distinguishes tasks we can reclaim from requests we can send on the current network. */
internal class IosDownloadPolicy(
  private val access: DownloadGate.Access,
  private val preferences: DownloadPreferences.State,
) {
  private val enabled = access == DownloadGate.Access.ENABLED && preferences.isLoaded

  val canStart = enabled && preferences.canTransfer

  /** The network monitor may still be starting when iOS hands us a completed file. */
  fun canRestore(automatic: Boolean, status: Status): Boolean =
    enabled &&
      (!automatic || preferences.automaticQueue) &&
      (status is Status.Waiting || status is Status.Downloading) &&
      status !is Status.Retrying

  /** Keep the native transfer only when the route blocks an otherwise eligible request. */
  fun canPause(request: NSURLRequest?): Boolean = enabled && !canStart && matches(request)

  /** A change in either direction requires a new native request. */
  fun matches(request: NSURLRequest?): Boolean =
    request?.allowsCellularAccess == !preferences.wifiOnly

  /** URLSession enforces this restriction while the process and network monitor are suspended. */
  fun request(url: String): NSURLRequest? {
    val address = NSURL.URLWithString(url) ?: return null
    if (address.scheme?.lowercase() !in setOf("http", "https") || address.host.isNullOrEmpty()) {
      return null
    }
    return NSMutableURLRequest.requestWithURL(address).apply {
      setAllowsCellularAccess(!preferences.wifiOnly)
      setValue(value = "identity", forHTTPHeaderField = "Accept-Encoding")
    }
  }
}
