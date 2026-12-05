package software.ralf.storymile.podcast.testing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import software.ralf.storymile.podcast.PodcastFeedRepository

/** Controls feed results independently and records requests from consumers. */
class TestPodcastFeeds : PodcastFeedRepository {
  private val states = mutableMapOf<String, MutableStateFlow<PodcastFeedRepository.State>>()
  /** Feed URLs passed to [feed], in call order. */
  val requested: List<String>
    field = mutableListOf<String>()

  /** Feed URLs passed to [refresh], in call order. */
  val refreshed: List<String>
    field = mutableListOf<String>()

  override fun feed(feedUrl: String): StateFlow<PodcastFeedRepository.State> {
    requested.add(feedUrl)
    return state(feedUrl)
  }

  override fun refresh(feedUrl: String) {
    refreshed.add(feedUrl)
    update(feedUrl, PodcastFeedRepository.State.Loading)
  }

  /** Publishes [value] to every collector for this feed. */
  fun update(url: String, value: PodcastFeedRepository.State) {
    state(url).value = value
  }

  /** True while this feed has a collector. */
  fun isObserved(url: String): Boolean = state(url).subscriptionCount.value > 0

  private fun state(url: String) =
    states.getOrPut(url.trim()) { MutableStateFlow(PodcastFeedRepository.State.Loading) }
}
