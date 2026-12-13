package software.ralf.storymile.library

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.compositionLocalOf

/** Library retains each tab's scroll position across layout changes and detail navigation. */
val LocalLibraryQueueListState = compositionLocalOf<LazyListState?> { null }

/** Scroll state of the Saved tab. */
val LocalLibrarySavedListState = compositionLocalOf<LazyListState?> { null }

/** Scroll state of the History tab. */
val LocalLibraryHistoryListState = compositionLocalOf<LazyListState?> { null }
