package software.ralf.storymile.presenternavigation

import androidx.compose.runtime.compositionLocalOf

/** Request that the next backstack keep its root composed behind the first destination. */
val LocalRetainRoot = compositionLocalOf { false }

/** True while a retained entry is hidden, outside push and Back animations. */
val LocalEntryCovered = compositionLocalOf { false }
