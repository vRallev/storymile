package software.ralf.storymile.episodedetails

/** Opens the platform's sharing UI for a public episode link. */
fun interface EpisodeLinkActions {
  /**
   * Call directly from the user's tap so the browser can open the share sheet. Returns false if the
   * request could not start. The listener chooses whether to send the link.
   */
  fun share(title: String, url: String): Boolean
}
