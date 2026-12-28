package software.ralf.storymile

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import software.ralf.storymile.deeplinks.DeepLink
import software.ralf.storymile.deeplinks.DeepLinkActions
import software.ralf.storymile.deeplinks.DeepLinkHandler

/**
 * Keep only the latest destination until the app is ready. Both callbacks run on the main thread.
 */
internal class AndroidDeepLinks {
  private var initial: DeepLink? = null
  private var handler: DeepLinkHandler? = null

  /** A tap during startup supersedes the launch destination. Later taps navigate immediately. */
  fun open(destination: DeepLink) {
    val ready = handler
    if (ready == null) {
      initial = destination
    } else {
      ready.open(destination)
    }
  }

  /** Deliver the initial link before the presenter tree selects its first screen. */
  fun attach(handler: DeepLinkHandler) {
    this.handler = handler
    initial?.let(handler::open)
    initial = null
  }
}

/** Forward fresh launches and later taps without retaining the activity or the intent. */
internal fun ComponentActivity.installDeepLinkHandler(
  deepLinks: AndroidDeepLinks,
  savedInstanceState: Bundle?,
) {
  fun dispatch(intent: Intent) {
    DeepLinkActions.decode(intent.action, intent.flags)?.let(deepLinks::open)
  }

  // Android retains the original intent when it recreates the activity.
  if (savedInstanceState == null) {
    dispatch(intent)
  }
  addOnNewIntentListener { dispatch(it) }
}
