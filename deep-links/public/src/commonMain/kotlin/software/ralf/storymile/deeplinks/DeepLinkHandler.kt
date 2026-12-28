package software.ralf.storymile.deeplinks

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Retain one handler per window. It can accept links before the presenter tree starts. */
class DeepLinkHandler {
  /** The latest request remains pending until the presenter applies it. */
  val pending: StateFlow<Request?>
    field = MutableStateFlow<Request?>(null)

  /** A new request supersedes any unhandled request, even for the same destination. */
  fun open(destination: DeepLink) {
    pending.value = Request(destination)
  }

  /** Returns true if this call consumed the request. A newer link must remain pending. */
  fun consume(request: Request): Boolean {
    return pending.compareAndSet(expect = request, update = null)
  }

  /** Each tap has its own identity so the same link can open again. */
  class Request
  internal constructor(
    /** Destination to open in this window. */
    val destination: DeepLink,
  )
}
