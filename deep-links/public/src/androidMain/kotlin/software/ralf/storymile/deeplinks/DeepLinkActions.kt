package software.ralf.storymile.deeplinks

import android.content.Intent

/** Stable actions for explicit Android launcher intents. */
object DeepLinkActions {
  private val actions =
    mapOf(
      DeepLink.Downloads to "software.ralf.storymile.action.OPEN_DOWNLOADS",
      DeepLink.Settings to "software.ralf.storymile.action.OPEN_SETTINGS",
      DeepLink.Library.Queue to "software.ralf.storymile.action.OPEN_LIBRARY_QUEUE",
      DeepLink.Library.History to "software.ralf.storymile.action.OPEN_LIBRARY_HISTORY",
      DeepLink.Library.Saved to "software.ralf.storymile.action.OPEN_LIBRARY_SAVED",
      DeepLink.Library.Shows to "software.ralf.storymile.action.OPEN_LIBRARY_SHOWS",
    )

  /** Android distinguishes pending intents by action, even when they share a request code. */
  fun encode(destination: DeepLink): String = actions.getValue(destination)

  /** Ignore ordinary launches, unknown actions and intents replayed from Recents. */
  fun decode(action: String?, flags: Int): DeepLink? {
    if (flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) {
      return null
    }
    return actions.entries.firstOrNull { it.value == action }?.key
  }
}
