package software.ralf.storymile.deeplinks

import kotlinx.coroutines.flow.StateFlow

/** Shares incoming destinations with the root presenter for the lifetime of the app scope. */
interface DeepLinkHandler {
  /** The latest request remains pending until the presenter applies it. */
  val pending: StateFlow<Request?>

  /** A new request supersedes any unhandled request, even for the same destination. */
  fun open(destination: DeepLink)

  /** Returns true if this call consumed the request. A newer link must remain pending. */
  fun consume(request: Request): Boolean

  /** Each tap has its own identity so the same link can open again. */
  class Request(
    /** Destination to open in the active profile. */
    val destination: DeepLink,
  )
}
