package software.ralf.storymile.deeplinks

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.deeplinks.DeepLinkHandler.Request

/** Retain the latest destination even when the presenter tree has not started yet. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultDeepLinkHandler : DeepLinkHandler {
  override val pending: StateFlow<Request?>
    field = MutableStateFlow<Request?>(null)

  override fun open(destination: DeepLink) {
    pending.value = Request(destination)
  }

  override fun consume(request: Request): Boolean {
    // A newer tap can arrive between composition and the presenter's acknowledgement.
    return pending.compareAndSet(expect = request, update = null)
  }
}
