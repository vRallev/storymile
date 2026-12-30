package software.ralf.storymile.podcastshows

import androidx.compose.runtime.compositionLocalOf
import software.ralf.storymile.podcast.EpisodeSnapshot

/**
 * Opens the episode's podcast above the current tab. Inside that podcast, returns to its episode
 * list. A null action leaves the podcast title as plain text.
 */
val LocalOpenShow = compositionLocalOf<((EpisodeSnapshot) -> Unit)?> { null }
