package software.ralf.storymile.mediacontrols

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.downloads.DownloadRepository
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.EpisodeProgressRepository
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.podcast.SavedEpisodeRepository
import software.ralf.storymile.podcast.SavedShowRepository
import software.ralf.storymile.user.UserManager
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.user.UserSession

/** One active profile supplies both sides of the Android session, including guest playback. */
class MediaProfile
internal constructor(application: Application, user: UserSession, artwork: SessionArtwork) {
  private val graph = user.scope.metroDependencyGraph<UserGraph>()
  val player = graph.player
  internal val catalog =
    CarCatalog(
      context = application,
      storageId = user.storageId,
      player = player,
      queue = graph.queue,
      downloads = graph.downloads,
      shows = graph.shows,
      saved = graph.saved,
      progress = graph.progress,
      artwork = { artwork.uri(it) },
    )

  @ContributesTo(AppScope::class)
  interface Graph {
    val userManager: UserManager
  }

  @ContributesTo(UserScope::class)
  interface UserGraph {
    val player: Player
    val queue: QueueRepository
    val downloads: DownloadRepository
    val shows: SavedShowRepository
    val saved: SavedEpisodeRepository
    val progress: EpisodeProgressRepository
  }
}
