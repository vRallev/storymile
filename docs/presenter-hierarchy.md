# Presenter hierarchy

Storymile uses the same presenter tree on Android, Desktop, iOS, and Wasm.
Phone and tablet layouts share this tree. Renderers place the template slots for the available window.

## Presenter tree

```mermaid
flowchart TD
  TemplateProvider["TemplateProvider\nlaunchComposePresenter"]
  AppTemplatePresenter["AppTemplatePresenter\ntemplate wrapper"]
  AppRootPresenter["AppRootPresenter"]
  PermissionPresenter["PermissionPresenter\npermission requests"]
  UserPresenter["UserPresenterImpl\nAdaptiveTemplate"]
  HomePresenter["HomePresenterImpl\nbackstack"]
  HomeContentPresenter["HomeContentPresenter\nempty home"]
  DiscoveryPresenterImpl["DiscoveryPresenterImpl\nbrowse, topics, and search"]
  ShowPresenter["ShowPresenterImpl\nshow backstack"]
  ShowContentPresenter["ShowContentPresenter\nshow details"]
  ShowEpisodePager["ShowEpisodePagerPresenter\nshow episode selection"]
  EpisodeDetailsPresenter["EpisodeDetailsPresenterImpl\nepisode details"]
  EpisodesPresenter["EpisodesPresenter\nfeed episodes"]
  DownloadsPresenter["DownloadsPresenterImpl\ndownload list and access"]
  OverlayPresenter["OverlayPresenterImpl\nprofile overlay"]
  DownloadUpsellPresenter["DownloadUpsellPresenterImpl\nPlus offer"]
  TabsPresenter["TabsPresenterImpl\ntabs"]
  LibraryPresenter["LibraryPresenterImpl\nbackstack"]
  LibraryContent["Library content\ntabs"]
  LibraryQueuePresenter["LibraryQueuePresenterImpl\nQueue backstack"]
  LibraryShowsPresenter["LibraryShowsPresenterImpl\nShows backstack"]
  LibrarySavedPresenter["LibrarySavedPresenterImpl\nSaved backstack"]
  LibraryHistoryPresenter["LibraryHistoryPresenterImpl\nHistory backstack"]
  FollowedShows["Followed shows list"]
  PlaybackPresenter["PlaybackPresenterImpl\ncollapsed and expanded playback"]
  SettingsPresenter["SettingsPresenterImpl"]
  SignOutPresenter["SignOutPresenterImpl"]

  TemplateProvider -->|launches| AppTemplatePresenter
  AppTemplatePresenter --> AppRootPresenter
  AppRootPresenter --> UserPresenter
  AppRootPresenter --> PermissionPresenter
  UserPresenter --> TabsPresenter
  TabsPresenter -->|Home| HomePresenter
  HomePresenter -->|root| HomeContentPresenter
  HomePresenter -->|pushed entries| DiscoveryPresenterImpl
  HomePresenter -->|pushed entry| ShowPresenter
  HomePresenter -->|pushed entry| EpisodeDetailsPresenter
  DiscoveryPresenterImpl -->|browse and topics| EpisodesPresenter
  ShowPresenter -->|root| ShowContentPresenter
  ShowPresenter -->|pushed entry| ShowEpisodePager
  ShowEpisodePager -->|selected episode and adjacent episodes on phones| EpisodeDetailsPresenter
  TabsPresenter -->|Library| LibraryPresenter
  LibraryPresenter -->|root| LibraryContent
  LibraryContent -->|Queue| LibraryQueuePresenter
  LibraryQueuePresenter -->|preview or pushed entry| EpisodeDetailsPresenter
  LibraryContent -->|Shows| LibraryShowsPresenter
  LibraryShowsPresenter -->|root| FollowedShows
  LibraryShowsPresenter -->|pushed entry| ShowPresenter
  LibraryContent -->|Saved| LibrarySavedPresenter
  LibrarySavedPresenter -->|preview or pushed entry| EpisodeDetailsPresenter
  LibraryContent -->|History| LibraryHistoryPresenter
  LibraryHistoryPresenter -->|preview or selection| EpisodeDetailsPresenter
  LibraryPresenter -->|pushed entries| DiscoveryPresenterImpl
  LibraryPresenter -->|pushed entry| ShowPresenter
  LibraryPresenter -->|pushed entry| EpisodeDetailsPresenter
  TabsPresenter -->|Downloads| DownloadsPresenter
  DownloadsPresenter -->|preview or selection| EpisodeDetailsPresenter
  DownloadsPresenter -->|pushed entry| DiscoveryPresenterImpl
  UserPresenter --> PlaybackPresenter
  UserPresenter --> OverlayPresenter
  OverlayPresenter -->|locked download| DownloadUpsellPresenter
  UserPresenter -->|podcast title in Episode details or Now playing| ShowPresenter
  UserPresenter -->|profile icon or deep link| SettingsPresenter
  SettingsPresenter -->|signed-in account| SignOutPresenter
```

## Composition

[TemplateProvider](../app-framework/impl/src/commonMain/kotlin/software/ralf/storymile/TemplateProvider.kt)
starts the presenter tree.
[AppTemplatePresenter](../templates/public/src/commonMain/kotlin/software/ralf/storymile/templates/AppTemplatePresenter.kt)
wraps the app root with shared template support.

[AppRootPresenter](../app-framework/impl/src/commonMain/kotlin/software/ralf/storymile/approot/AppRootPresenter.kt)
adds the [permission model](../permissions/impl/src/commonMain/kotlin/software/ralf/storymile/permissions/PermissionPresenter.kt)
to the template from [UserPresenter](../user/public/src/commonMain/kotlin/software/ralf/storymile/user/UserPresenter.kt).
The [Android renderer](../permissions/impl/src/androidMain/kotlin/software/ralf/storymile/permissions/PermissionRenderer.kt)
keeps the permission launcher registered across navigation and profile changes.
[UserPresenterImpl](../user/impl/src/commonMain/kotlin/software/ralf/storymile/user/UserPresenterImpl.kt)
obtains the
[tabs](../tabs/impl/src/commonMain/kotlin/software/ralf/storymile/tabs/TabsPresenterImpl.kt) and
[playback](../playback/impl/src/commonMain/kotlin/software/ralf/storymile/playback/PlaybackPresenterImpl.kt)
presenters from the active user scope. A scope change resets their state.
The app scope provides one [DeepLinkHandler](../deep-links/public/src/commonMain/kotlin/software/ralf/storymile/deeplinks/DeepLinkHandler.kt).
[MainActivity](../app-framework/impl/src/androidMain/kotlin/software/ralf/storymile/MainActivity.kt)
forwards the latest startup link before creating TemplateProvider. Later taps await the app scope.
AppRootPresenter passes the pending destination to UserPresenter and consumes it after composition.
UserPresenter opens Settings or dismisses it for a tab link.
TabsPresenter selects the tab before creating its content. LibraryPresenter selects the requested page.
Without a link, the app starts with
[HomePresenterImpl](../home/impl/src/commonMain/kotlin/software/ralf/storymile/home/HomePresenterImpl.kt).
Home owns an App Platform presenter backstack rooted at
[HomeContentPresenter](../home/impl/src/commonMain/kotlin/software/ralf/storymile/home/HomeContentPresenter.kt).
[HomeContentRenderer](../home/impl/src/commonMain/kotlin/software/ralf/storymile/home/HomeContentRenderer.kt)
shows the welcome screen.
Discover and Search push
[DiscoveryPresenterImpl](../discovery/impl/src/commonMain/kotlin/software/ralf/storymile/discovery/presentation/DiscoveryPresenterImpl.kt).
Topic selection pushes another catalog. Podcast selection pushes
[ShowPresenterImpl](../podcast-shows/impl/src/commonMain/kotlin/software/ralf/storymile/podcastshows/ShowPresenterImpl.kt).
It owns a nested backstack rooted at
[ShowContentPresenter](../podcast-shows/impl/src/commonMain/kotlin/software/ralf/storymile/podcastshows/ShowContentPresenter.kt).
Discovery composes
[EpisodesPresenter](../discovery/impl/src/commonMain/kotlin/software/ralf/storymile/discovery/presentation/EpisodesPresenter.kt)
for recommendations. The show content presenter supplies episodes for the selected show.
Both use the shared
[episode components](../podcast-shows/public/src/commonMain/kotlin/software/ralf/storymile/podcastshows/Episodes.kt).
Selecting a show episode pushes
[ShowEpisodePagerPresenter](../podcast-shows/impl/src/commonMain/kotlin/software/ralf/storymile/podcastshows/ShowEpisodePagerPresenter.kt).
It uses the same
[episode details presenter](../episode-details/impl/src/commonMain/kotlin/software/ralf/storymile/episodedetails/EpisodeDetailsPresenterImpl.kt)
as recommendations. Both use its [public factory](../episode-details/public/src/commonMain/kotlin/software/ralf/storymile/episodedetails/EpisodeDetailsPresenter.kt).
Its [renderer](../episode-details/impl/src/commonMain/kotlin/software/ralf/storymile/episodedetails/EpisodeDetailsRenderer.kt)
shares artwork and episode text with the source row in narrow layouts.
The [podcast title](../podcast-shows/public/src/commonMain/kotlin/software/ralf/storymile/podcastshows/LocalOpenShow.kt)
opens the show by feed URL above the current tab. Inside the same show, it closes episode details.
The [backstack renderer](../presenter-navigation/impl/src/commonMain/kotlin/software/ralf/storymile/presenternavigation/DefaultBackstackRenderer.kt)
supplies navigation entry identities for these UI transitions.
Back returns to the previous entry. Selecting Home opens the welcome screen.
[HomeRenderer](../home/impl/src/commonMain/kotlin/software/ralf/storymile/home/HomeRenderer.kt)
renders the `DefaultBackstackModel`.
The tabs presenter composes only the selected destination. Selecting
[Library](../library/impl/src/commonMain/kotlin/software/ralf/storymile/library/LibraryPresenterImpl.kt)
returns to its selected page and closes any open Discovery, show, or episode screens.
Each empty Library page opens Discovery. Back returns to the selected Library page.
[LibraryQueuePresenterImpl](../library-queue/impl/src/commonMain/kotlin/software/ralf/storymile/libraryqueue/LibraryQueuePresenterImpl.kt)
reads the saved queue and uses the shared episode details presenter.
[LibraryShowsPresenterImpl](../library-shows/impl/src/commonMain/kotlin/software/ralf/storymile/libraryshows/LibraryShowsPresenterImpl.kt)
reads followed shows through `SavedShowRepository` and pushes the shared show presenter in its own
backstack. Saved show details use stored metadata and episodes until the feed loads.
[LibrarySavedPresenterImpl](../library-saved/impl/src/commonMain/kotlin/software/ralf/storymile/librarysaved/LibrarySavedPresenterImpl.kt)
reads saved episodes and uses the shared episode details presenter.
[LibraryHistoryPresenterImpl](../library-history/impl/src/commonMain/kotlin/software/ralf/storymile/libraryhistory/LibraryHistoryPresenterImpl.kt)
opens episode details from listening history.
[DownloadsPresenterImpl](../downloads/impl/src/commonMain/kotlin/software/ralf/storymile/downloads/DownloadsPresenterImpl.kt)
opens Discovery or episode details from the
[Downloads page](../downloads/impl/src/commonMain/kotlin/software/ralf/storymile/downloads/DownloadsPageRenderer.kt).
[DownloadsRenderer](../downloads/impl/src/commonMain/kotlin/software/ralf/storymile/downloads/DownloadsRenderer.kt)
shows details beside the list on wide screens and above it on narrow screens.
The user presenter places these models in the content, navigation, and playback slots of
[AppTemplate](../templates/public/src/commonMain/kotlin/software/ralf/storymile/templates/AppTemplate.kt).
[OverlayPresenterImpl](../overlay/impl/src/commonMain/kotlin/software/ralf/storymile/overlay/OverlayPresenterImpl.kt)
supplies the overlay slot for the active profile. It composes
[DownloadUpsellPresenterImpl](../downloads/impl-upsell/src/commonMain/kotlin/software/ralf/storymile/downloads/DownloadUpsellPresenterImpl.kt).
Its [renderer](../downloads/impl-upsell/src/commonMain/kotlin/software/ralf/storymile/downloads/DownloadUpsellRenderer.kt)
shows the Plus offer above Now playing or episode details.
The profile icon opens
[SettingsPresenterImpl](../settings/impl/src/commonMain/kotlin/software/ralf/storymile/settings/SettingsPresenterImpl.kt)
in the content backstack. Back restores the previous screen. The navigation and playback slots stay
available.
For signed-in accounts, Settings composes
[SignOutPresenterImpl](../login/impl/src/commonMain/kotlin/software/ralf/storymile/login/SignOutPresenterImpl.kt).
The playback presenter supplies its slots when the user-scoped
[player](../player/public/src/commonMain/kotlin/software/ralf/storymile/player/Player.kt)
selects an episode from the Library Queue. Fake mode queues samples from three podcasts.

## Adaptive rendering

[AppTemplateRenderer](../templates/impl/src/commonMain/kotlin/software/ralf/storymile/templates/AppTemplateRenderer.kt)
places the template slots for the available window. It adapts navigation placement and playback
presentation while keeping the shared presenter tree. Use the linked source files for model details
and layout rules.

[SettingsRenderer](../settings/impl/src/commonMain/kotlin/software/ralf/storymile/settings/SettingsRenderer.kt)
shows the account and preferences in narrow panes. Wide panes show the selected section beside the list.
[SignOutDialogRenderer](../login/impl/src/commonMain/kotlin/software/ralf/storymile/login/SignOutDialogRenderer.kt)
shows the sign-out options in a dialog.

[KmpApplication](../app-framework/impl/src/commonMain/kotlin/software/ralf/storymile/KmpApplication.kt)
shows the [boat](../launch-animation/impl/src/commonMain/kotlin/software/ralf/storymile/launchanimation/LaunchAnimation.kt)
before it creates the app scope in the background. After launch blockers are ready, the host composes
the template behind the boat. The reveal waits for the first content layout and draw. Host
recreation resumes an interrupted reveal. A completed reveal does not replay.

[TabsRenderer](../tabs/impl/src/commonMain/kotlin/software/ralf/storymile/tabs/TabsRenderer.kt)
shows Home, Library, and Downloads with Material icons in every navigation layout.
Side navigation also shows the Storymile logo and title.
Window resizing changes the navigation layout without changing the selected destination.

Home stacks its illustration and discovery prompt in narrow panes and places them side by side in
wide panes. The illustration shrinks to keep the content within the window.

[DiscoveryRenderer](../discovery/impl/src/commonMain/kotlin/software/ralf/storymile/discovery/presentation/DiscoveryRenderer.kt)
adapts browsing, topics, and search to the available width.
[ShowRenderer](../podcast-shows/impl/src/commonMain/kotlin/software/ralf/storymile/podcastshows/ShowRenderer.kt)
renders the show backstack. In wide layouts, it places the source list beside the selected show.
Episode selection slides the list out, moves the show left, and opens episode details on the right.
Back reverses the transition.
[ShowContentRenderer](../podcast-shows/impl/src/commonMain/kotlin/software/ralf/storymile/podcastshows/ShowContentRenderer.kt)
renders the podcast and its episodes. Shows opened by feed URL have no source list.
Narrow layouts show one destination at a time.
On phones, [ShowEpisodePagerRenderer](../podcast-shows/impl/src/commonMain/kotlin/software/ralf/storymile/podcastshows/ShowEpisodePagerRenderer.kt)
pages through episodes below a fixed title bar. Back returns to the show.
Resizing preserves the selected episode and presenter stack.

[LibraryRenderer](../library/impl/src/commonMain/kotlin/software/ralf/storymile/library/LibraryRenderer.kt)
opens the first followed show in wide layouts. Back returns to the list and show panes.
Queue, Saved, and History show the first episode beside the list until the user selects another.
On phones, each tab opens details in a separate entry.
Switching Library tabs preserves the selection.
[LibraryShowsRenderer](../library-shows/impl/src/commonMain/kotlin/software/ralf/storymile/libraryshows/LibraryShowsRenderer.kt)
lists followed shows.

[PlaybackScreenRenderer](../playback/impl/src/commonMain/kotlin/software/ralf/storymile/playback/PlaybackScreenRenderer.kt)
shows artwork, episode details, and playback controls.
Queue, Chapters, and Description share a bottom sheet or side pane.
Queue follows Library Queue order. Every row has a drag handle, including the current episode.
Selecting the podcast title collapses the player and opens the show without interrupting playback.
If the show is already open, the player returns to its episode list.
The collapse button calls the template's [collapse action](../templates/public/src/commonMain/kotlin/software/ralf/storymile/templates/LocalCollapsePlayback.kt).
[PlaybackBarRenderer](../playback/impl/src/commonMain/kotlin/software/ralf/storymile/playback/PlaybackBarRenderer.kt)
shows artwork and compact controls. Both layouts read the same player state.
[PlaybackTransitionImpl](../templates/impl/src/commonMain/kotlin/software/ralf/storymile/templates/PlaybackTransitionImpl.kt)
moves shared artwork, text, and controls with the sheet. Controls present in only one layout fade.
The sheet slides up when playback becomes available and down when it becomes unavailable.

## Source set hierarchy

Shared modules use this [source set hierarchy](../buildSrc/src/main/kotlin/software/ralf/storymile/gradle/KmpPlugin.kt)
with Wasm enabled. The diagram shows production and test sources from `:http:impl`.

[![Shared production and test source sets](images/source-set-hierarchy.svg)](images/source-set-hierarchy.svg)
