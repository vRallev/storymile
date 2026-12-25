package software.ralf.storymile.downloads.testing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.downloads.DownloadGate
import software.ralf.storymile.downloads.DownloadGate.Access

/** Controls download access in tests independently of sign-in and subscriptions. */
class FakeDownloadGate(initial: Access = Access.ENABLED) : DownloadGate {
  override val access: StateFlow<Access>
    field = MutableStateFlow(initial)

  /** Simulates an access change while a feature is active. */
  fun setAccess(value: Access) {
    access.value = value
  }
}
