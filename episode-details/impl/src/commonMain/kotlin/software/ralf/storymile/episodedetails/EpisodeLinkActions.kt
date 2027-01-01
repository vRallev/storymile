package software.ralf.storymile.episodedetails

/** Shares or copies the publisher’s episode page. */
interface EpisodeLinkActions {
  /**
   * Call directly from the user's tap so the browser can open the share sheet. Returns false if the
   * request could not start. The listener chooses whether to send the link.
   */
  fun share(title: String, url: String): Boolean

  /** Copy only the URL. Wait for the platform to accept the write before showing confirmation. */
  suspend fun copy(url: String): CopyResult

  /** Some platforms already show a clipboard preview. Avoid a second confirmation. */
  enum class CopyResult {
    COPIED,
    CONFIRMED_BY_SYSTEM,
    FAILED,
  }
}
