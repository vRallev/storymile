package software.ralf.storymile.mediacontrols

/**
 * Publishes the active episode to the system and receives commands from media keys and accessories.
 */
interface MediaControls {
  /** Starts a session with one listener. Unavailable system controls leave playback unaffected. */
  fun attach(onCommand: (Command) -> Unit)

  /** Replaces the episode shown by the system. Send its playback position after this call. */
  fun setMetadata(metadata: Metadata)

  /** Synchronizes the system timeline with the source position in milliseconds. */
  fun setPlayback(isPlaying: Boolean, positionMillis: Long)

  /** Releases the session and stops advertising the episode. */
  fun detach()

  /** Information displayed alongside the system playback controls. */
  data class Metadata(
    /** Episode title. */
    val title: String,
    /** Podcast title. */
    val show: String,
    /** Episode or show artwork, if available. */
    val artworkUrl: String?,
    /** Source duration, or null until known. */
    val durationMillis: Long?,
  )

  /** A request for the current episode. */
  sealed interface Command {
    /** Start or resume playback. */
    data object Play : Command

    /** Pause without losing the current position. */
    data object Pause : Command

    /** Switch between playing and paused. */
    data object Toggle : Command

    /** Advance by the profile's skip interval. */
    data object SkipForward : Command

    /** Rewind by the profile's skip interval. */
    data object SkipBack : Command

    /** Seek relative to the latest requested position. */
    data class SeekBy(
      /** Negative values rewind. */
      val offsetMillis: Long,
    ) : Command

    /** Seek to an absolute position in the episode. */
    data class SeekTo(
      /** Time from the start of the source. */
      val positionMillis: Long,
    ) : Command
  }
}
