package software.ralf.storymile.downloads

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.app.platform.presenter.compose.test
import software.ralf.storymile.discovery.DiscoveryPresenter
import software.ralf.storymile.downloads.DownloadRepository.Download
import software.ralf.storymile.downloads.DownloadRepository.State
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.downloads.testing.FakeDownloadGate
import software.ralf.storymile.downloads.testing.FakeDownloadRepository
import software.ralf.storymile.episodedetails.testing.FakeEpisodeDetailsPresenterFactory
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode

class DownloadsPresenterImplTest {
  private val gate = FakeDownloadGate()
  private val preferences =
    object : DownloadPreferences {
      override val state = MutableStateFlow(DownloadPreferences.State())

      override fun setWifiOnly(enabled: Boolean) = error("Unexpected network change")

      override fun setAutomaticQueue(enabled: Boolean) {
        state.value = state.value.copy(automaticQueue = enabled)
      }
    }
  private val first = download(id = 2, status = Status.Complete(120))
  private val second = download(id = 1, status = Status.Complete(234))
  private val repository =
    FakeDownloadRepository(State(downloads = listOf(first, second), isLoading = false))
  private val presenter = createPresenter(repository)

  private fun createPresenter(
    source: DownloadRepository,
  ): DownloadsPresenter<DownloadsPresenterImpl.Model> =
    DownloadsPresenterImpl(
      repository = source,
      gate = gate,
      preferences = preferences,
      episodeDetailsFactory = FakeEpisodeDetailsPresenterFactory { Details(it) },
      discoveryPresenterFactory =
        object : DiscoveryPresenter.Factory {
          override fun create(focusSearch: Boolean): DiscoveryPresenter<*> =
            error("Unexpected discovery")
        },
    )

  @Test
  fun `queue downloads follow the loaded preference and a revoked gate ignores stale taps`() =
    runTest {
      presenter.test(this) {
        assertThat(awaitItem().page.onAutomaticQueueChange).isNull()
        preferences.state.value = DownloadPreferences.State(isLoaded = true)
        val loaded = awaitItem().page
        assertThat(loaded.automaticQueue).isFalse()
        checkNotNull(loaded.onAutomaticQueueChange).invoke(true)
        val enabled = awaitItem().page
        assertThat(enabled.automaticQueue).isTrue()

        gate.setAccess(DownloadGate.Access.LOCKED)
        assertThat(awaitItem().page.onAutomaticQueueChange).isNull()
        checkNotNull(enabled.onAutomaticQueueChange).invoke(false)
        gate.setAccess(DownloadGate.Access.UNAVAILABLE)
        assertThat(awaitItem().page.onAutomaticQueueChange).isNull()
        gate.setAccess(DownloadGate.Access.ENABLED)
        assertThat(awaitItem().page.automaticQueue).isTrue()
      }
    }

  @Test
  fun `losing access hides retry but still allows delete and undo`() = runTest {
    val failed = first.copy(status = Status.Failed(DownloadFailure.INSUFFICIENT_STORAGE))
    repository.setState(State(downloads = listOf(failed, second), isLoading = false))
    presenter.test(this) {
      val initial = awaitItem().page
      assertThat(initial.enabled).isTrue()
      assertThat(initial.count).isEqualTo(1)
      assertThat(initial.bytes).isEqualTo(234L)
      gate.setAccess(DownloadGate.Access.LOCKED)

      val locked = awaitItem().page
      assertThat(locked.enabled).isFalse()
      assertThat(locked.onRetry).isNull()
      locked.onDelete(second.id)

      val removed = awaitItem()
      assertThat(removed.page.downloads).isEqualTo(listOf(failed))
      // Undo must not require restarting the download, even without access.
      assertThat(repository.state.value.downloads).isEqualTo(listOf(failed, second))
      checkNotNull(removed.removal).undo()
      assertThat(awaitItem().page.downloads).isEqualTo(listOf(failed, second))
    }
  }

  @Test
  fun `deleting another episode commits only the previous deletion and invalidates stale Undo`() =
    runTest {
      presenter.test(this) {
        awaitItem().page.onDelete(first.id)
        val removed = awaitItem()
        val stale = checkNotNull(removed.removal)
        removed.page.onDelete(second.id)
        stale.undo()

        val next = awaitItem()
        assertThat(next.page.downloads).isEmpty()
        assertThat(repository.state.value.downloads).isEqualTo(listOf(second))
        checkNotNull(next.removal).undo()
        // The first deletion can reach the list while the second offer is still visible.
        var restored = awaitItem()
        while (restored.removal != null) {
          restored = awaitItem()
        }
        assertThat(restored.page.downloads).isEqualTo(listOf(second))
        cancelAndIgnoreRemainingEvents()
      }
    }

  @Test
  fun `deletion stays hidden until storage reports a retryable failure`() = runTest {
    val delayed =
      object : DownloadRepository by repository {
        override fun delete(downloadIds: Collection<Long>) = Unit
      }
    createPresenter(delayed).test(this) {
      awaitItem().page.onDelete(first.id)
      checkNotNull(awaitItem().removal).dismiss()
      assertThat(awaitItem().page.downloads).isEqualTo(listOf(second))

      val failed = first.copy(status = Status.Failed(DownloadFailure.STORAGE))
      repository.setState(
        State(
          downloads = listOf(failed, second),
          isLoading = false,
          failure = DownloadFailure.STORAGE,
        ),
      )
      val error = awaitItem().page
      assertThat(error.failure).isEqualTo(DownloadFailure.STORAGE)
      assertThat(error.downloads).isEqualTo(listOf(failed, second))
      cancelAndIgnoreRemainingEvents()
    }
  }

  @Test
  fun `leaving before the snackbar appears commits the deletion`() = runTest {
    val visible = MutableStateFlow(true)
    val screen =
      ComposePresenter<Boolean, Screen> { show ->
        Screen(if (show) presenter.present(Unit) else null)
      }
    screen.test(this, visible) {
      checkNotNull(awaitItem().downloads).page.onDelete(first.id)
      visible.value = false
      while (awaitItem().downloads != null) {
        // A frame with an Undo offer may arrive first.
      }
      assertThat(repository.state.value.downloads).isEqualTo(listOf(second))
    }
  }

  @Test
  fun `selecting Downloads again returns to the list from an episode`() = runTest {
    presenter.test(this) {
      awaitItem().page.onSelect(second.id)
      val details = awaitItem()
      assertThat(details.openedEpisode).isEqualTo(Details(second.episode))
      details.onDownloadsSelected()
      val list = awaitItem()
      assertThat(list.openedEpisode).isNull()
      assertThat(list.page.downloads).isEqualTo(listOf(first, second))
    }
  }

  @Test
  fun `removing the selected episode returns to the remaining episode preview`() = runTest {
    presenter.test(this) {
      val list = awaitItem()
      assertThat(list.page.preview).isEqualTo(Details(first.episode))
      list.page.onSelect(second.id)
      val selected = awaitItem()
      assertThat(selected.openedEpisode).isEqualTo(Details(second.episode))
      selected.page.onDelete(second.id)
      val removed = awaitItem()
      assertThat(removed.openedEpisode).isNull()
      assertThat(removed.page.preview).isEqualTo(Details(first.episode))
      cancelAndIgnoreRemainingEvents()
    }
  }

  @Test
  fun `a failed transfer can be retried then cancelled while waiting for Wi-Fi`() = runTest {
    val failed = first.copy(status = Status.Failed(DownloadFailure.NETWORK))
    repository.setState(State(downloads = listOf(failed), isLoading = false))
    presenter.test(this) {
      checkNotNull(awaitItem().page.onRetry).invoke(failed.id)
      assertThat(awaitItem().page.downloads.single().status).isEqualTo(Status.Pending)
      repository.setState(
        State(downloads = listOf(first.copy(status = Status.WaitingForWifi)), isLoading = false),
      )
      val waiting = awaitItem().page
      assertThat(waiting.downloads.single().status).isEqualTo(Status.WaitingForWifi)
      waiting.onCancel(failed.id)
      assertThat(awaitItem().page.downloads).isEmpty()
    }
  }

  private fun download(id: Long, status: Status) =
    Download(
      id = id,
      automatic = false,
      status = status,
      episode =
        EpisodeSnapshot(
          feedUrl = "https://example.test/feed",
          podcastTitle = "Show",
          artworkUrl = null,
          episode =
            PodcastEpisode(
              id = "id-$id",
              title = "Episode $id",
              description = null,
              author = null,
              artworkUrl = null,
              publishedAt = null,
              duration = null,
              enclosure =
                PodcastEnclosure(
                  url = "https://example.test/$id.mp3",
                  type = "audio/mpeg",
                  length = null,
                ),
            ),
        ),
    )

  private data class Details(val episode: EpisodeSnapshot) : BaseModel

  private data class Screen(val downloads: DownloadsPresenterImpl.Model?) : BaseModel
}
