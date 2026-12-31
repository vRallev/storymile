package software.ralf.storymile.mediacontrols

import java.security.MessageDigest
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import software.ralf.storymile.downloads.DownloadRepository
import software.ralf.storymile.player.Player
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastFeed

/** Resolves browse and voice requests against the current profile, including after a cold start. */
internal class CarLibrary(
  private val storageId: String,
  private val player: StateFlow<Player.State>,
  queue: StateFlow<List<EpisodeSnapshot>?>,
  private val downloads: StateFlow<DownloadRepository.State>,
  shows: StateFlow<List<PodcastFeed>?>,
  saved: StateFlow<List<EpisodeSnapshot>?>,
) {
  // A repository's first subscriber starts loading. A null snapshot is not an empty library.
  val queue = queue.filterNotNull()
  val saved = saved.filterNotNull()
  val shows = shows.filterNotNull()

  /** Ignore transfer ticks. A partial file is not available for offline listening. */
  val downloaded =
    downloads
      .filter { !it.isLoading || it.failure != null }
      .map { it.completeEpisodes() }
      .distinctUntilChanged()

  /** A slow file check must not delay the queue or saved episodes. */
  fun downloadedKeys() = downloads.value.completeEpisodes().mapTo(mutableSetOf()) { it.episodeKey }

  private fun DownloadRepository.State.completeEpisodes() = downloads.mapNotNull {
    if (it.status is DownloadRepository.Status.Complete) it.episode else null
  }

  /** Keep private feed URLs and GUIDs out of the system media browser and bound the ID length. */
  fun showId(feedUrl: String): String = "show/" + digest("$storageId:$feedUrl")

  /** Use the same token for a queued episode, a saved episode and a search result. */
  fun mediaId(episode: EpisodeSnapshot): String =
    showId(episode.feedUrl) + "/" + digest(episode.episode.id)

  private fun digest(value: String) =
    MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray()).toHexString()

  suspend fun show(id: String): PodcastFeed? =
    shows.first().firstOrNull { showId(it.feedUrl) == id }

  /** Only resolve local items. A browser cannot supply a URL to the player. */
  suspend fun find(id: String): EpisodeSnapshot? {
    if (!id.startsWith("show/")) {
      return null
    }
    return queue.first().firstOrNull { mediaId(it) == id }
      ?: saved.first().firstOrNull { mediaId(it) == id }
      ?: followedEpisode(id)
      ?: downloaded.first().firstOrNull { mediaId(it) == id }
  }

  private suspend fun followedEpisode(id: String): EpisodeSnapshot? {
    val show = show(id.substringBeforeLast('/')) ?: return null
    val token = id.substringAfterLast('/')
    val episode = show.episodes.firstOrNull { digest(it.id) == token } ?: return null
    return show.snapshot(episode)
  }

  /** Keep the selected episode reachable even when a long queue exceeds the car's item limit. */
  fun visible(episodes: List<EpisodeSnapshot>): List<EpisodeSnapshot> {
    if (episodes.size <= LIMIT) {
      return episodes
    }
    val selected = player.value.episode?.episodeKey
    val index = episodes.indexOfFirst { it.episodeKey == selected }
    return if (index >= LIMIT) {
      episodes.take(LIMIT - 1) + episodes[index]
    } else {
      episodes.take(LIMIT)
    }
  }

  /** Prefer exact episode names. For a show, prefer the listener's queue order over feed order. */
  suspend fun search(query: String): List<EpisodeSnapshot> {
    val queued = queue.first()
    val term = query.trim()
    if (term.isEmpty()) {
      val head = queued.firstOrNull() ?: return emptyList()
      // The player restores its selection after the queue, progress and preferences are ready.
      val selected = withTimeoutOrNull(2.seconds) { player.first { it.episode != null }.episode }
      return listOf(selected ?: head)
    }
    // Search the full library before limiting results so older episodes remain accessible by voice.
    val followed =
      shows.first().asSequence().flatMap { show ->
        show.episodes.asSequence().map { show.snapshot(it) }
      }
    return (queued.asSequence() + downloaded.first() + saved.first() + followed)
      .filter {
        it.episode.title.contains(term, ignoreCase = true) ||
          it.podcastTitle.contains(term, ignoreCase = true)
      }
      .distinctBy { it.episodeKey }
      .sortedBy {
        when {
          it.episode.title.equals(term, ignoreCase = true) -> 0
          it.podcastTitle.equals(term, ignoreCase = true) -> 1
          else -> 2
        }
      }
      .take(LIMIT)
      .toList()
  }

  companion object {
    // Android Auto does not paginate. Bound each list sent over Binder.
    const val LIMIT = 100
  }
}
