package software.ralf.storymile.library.episodes

import androidx.compose.runtime.getValue
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import software.ralf.storymile.episodedetails.EpisodeDetailsPresenter
import software.ralf.storymile.library.LibrarySavedPresenter
import software.ralf.storymile.podcast.SavedEpisodeRepository
import software.ralf.storymile.user.UserScope

/** Supplies saved episodes in bookmark order to the shared list. */
@Inject
@ContributesBinding(UserScope::class, binding = binding<LibrarySavedPresenter>())
class LibrarySavedPresenterImpl(
  savedEpisodes: SavedEpisodeRepository,
  episodeDetailsFactory: EpisodeDetailsPresenter.Factory,
) :
  LibraryEpisodeListPresenter(
    episodes = savedEpisodes.episodes,
    episodeDetailsFactory = episodeDetailsFactory,
    removeWithUndo = savedEpisodes::removeWithUndo,
    onReorder = null,
  ),
  LibrarySavedPresenter
