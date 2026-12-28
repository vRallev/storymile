package software.ralf.storymile.tabs

import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.storymile.deeplinks.DeepLink

/**
 * Presents the app's tabs layer.
 *
 * Starts on [Tab.HOME] unless the host supplies a deep link.
 */
interface TabsPresenter : ComposePresenter<TabsPresenter.Input, TabsPresenter.Model> {
  /** Navigation for the tab layer. */
  data class Input(
    /** Selects the requested tab. Clearing the request preserves the selection. */
    val deepLink: DeepLink.Tab? = null,
  )

  /** Destinations available in every adaptive navigation layout. */
  enum class Tab {
    /** The app's starting destination. */
    HOME,

    /** Podcasts in the user's library. */
    LIBRARY,

    /** Episodes available offline. */
    DOWNLOADS,
  }

  /** Navigation and content models for the app's template slots. */
  data class Model(
    /** Destination whose content is currently visible. */
    val selectedTab: Tab,
    /** Content for the selected destination. */
    val content: BaseModel,
    /** Opens a destination at its root. Library keeps its selected page. Playback continues. */
    val onSelectTab: (Tab) -> Unit,
  ) : BaseModel
}
