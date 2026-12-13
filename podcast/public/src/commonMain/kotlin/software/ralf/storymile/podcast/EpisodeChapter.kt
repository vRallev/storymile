package software.ralf.storymile.podcast

import kotlin.time.Duration
import kotlinx.serialization.Serializable

/** A publisher's navigation point in the episode audio. */
@Serializable
data class EpisodeChapter(
  /** Display title, or null when the publisher supplies only a timestamp. */
  val title: String?,
  /** Offset from the start of the audio, independent of playback speed. */
  val start: Duration,
  /** Exclusive end, or null to continue until the next chapter or the end of the episode. */
  val end: Duration? = null,
  /** Optional artwork for this chapter. */
  val artworkUrl: String? = null,
  /** Optional web page related to this chapter. */
  val link: String? = null,
)
