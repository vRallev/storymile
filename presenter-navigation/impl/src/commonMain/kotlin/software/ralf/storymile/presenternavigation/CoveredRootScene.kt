package software.ralf.storymile.presenternavigation

import androidx.compose.animation.EnterExitState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import software.ralf.storymile.templates.LocalSharedTransitionScope

/**
 * Preserve the root's movable content after its exit completes. Navigation owns that same entry
 * throughout any transition, including an interactive Back preview.
 */
internal data class CoveredRootScene(
  override val entries: List<NavEntry<Int>>,
  override val previousEntries: List<NavEntry<Int>>,
) : Scene<Int> {
  override val key: Any = entries.single().contentKey

  override val content: @Composable () -> Unit = {
    val transition = LocalNavAnimatedContentScope.current.transition
    entries.single().Content()
    if (
      transition.currentState == EnterExitState.Visible &&
        transition.targetState == EnterExitState.Visible
    ) {
      // The hidden root must not participate in Back, focus, accessibility or element matching.
      val owner = remember { CoveredOwner() }
      DisposableEffect(owner) {
        owner.lifecycle.currentState = Lifecycle.State.CREATED
        onDispose { owner.lifecycle.currentState = Lifecycle.State.DESTROYED }
      }
      CompositionLocalProvider(
        LocalEntryCovered provides true,
        LocalLifecycleOwner provides owner,
        LocalNavigationEventDispatcherOwner provides
          rememberNavigationEventDispatcherOwner(enabled = false),
        LocalSharedTransitionScope provides null,
      ) {
        // No measurement or placement while covered. Keep the lazy row compositions intact.
        Layout(
          modifier = Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false },
          content = { previousEntries.single().Content() },
        ) { _, _ ->
          layout(0, 0) {}
        }
      }
    }
  }

  private class CoveredOwner : LifecycleOwner {
    override val lifecycle = LifecycleRegistry(this)
  }
}
