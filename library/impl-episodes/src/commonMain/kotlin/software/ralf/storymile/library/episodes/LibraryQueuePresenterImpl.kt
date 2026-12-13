package software.ralf.storymile.library.episodes

import androidx.compose.runtime.getValue
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import software.ralf.storymile.episodedetails.EpisodeDetailsPresenter
import software.ralf.storymile.library.LibraryQueuePresenter
import software.ralf.storymile.podcast.QueueRepository
import software.ralf.storymile.user.UserScope

/** Supplies queue order and drag actions to the shared list. */
@Inject
@ContributesBinding(UserScope::class, binding = binding<LibraryQueuePresenter>())
class LibraryQueuePresenterImpl(
  queue: QueueRepository,
  episodeDetailsFactory: EpisodeDetailsPresenter.Factory,
) :
  LibraryEpisodeListPresenter(
    episodes = queue.episodes,
    episodeDetailsFactory = episodeDetailsFactory,
    removeWithUndo = queue::removeWithUndo,
    onReorder = queue::move,
  ),
  LibraryQueuePresenter
