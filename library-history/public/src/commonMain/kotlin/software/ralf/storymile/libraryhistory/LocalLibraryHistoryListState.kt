package software.ralf.storymile.libraryhistory

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.compositionLocalOf

/** Lets Library preserve the History scroll position across layouts and navigation. */
val LocalLibraryHistoryListState = compositionLocalOf<LazyListState?> { null }
