package software.ralf.storymile.downloads

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import software.ralf.storymile.podcast.EpisodeKey
import software.ralf.storymile.user.UserScope

/** Browsers use the existing playback cache and remote enclosures. */
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class UnavailableDownloadedAudio : DownloadedAudio {
  override suspend fun open(episode: EpisodeKey): DownloadedAudio.File? = null
}
