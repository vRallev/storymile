package software.ralf.storymile.deeplinks

/** A destination in the active profile, independent of the platform that opened it. */
sealed interface DeepLink {
  /** Opens Settings over the current tab. */
  data object Settings : DeepLink

  /** A destination in the main content area. Opening it dismisses Settings. */
  sealed interface Tab : DeepLink

  /** Shows the download list, including transfers in progress. */
  data object Downloads : Tab

  /** Selects a specific page of the library and closes open details. */
  sealed interface Library : Tab {
    /** Episodes waiting to play. */
    data object Queue : Library

    /** Followed podcasts. */
    data object Shows : Library

    /** Episodes saved for later. */
    data object Saved : Library

    /** Recently played episodes. */
    data object History : Library
  }
}
