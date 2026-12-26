package software.ralf.storymile.downloads

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.Test
import software.ralf.storymile.downloads.DownloadGate.Access
import software.ralf.storymile.downloads.DownloadRepository.Download
import software.ralf.storymile.downloads.DownloadRepository.State
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode

class DownloadWorkTest {
  private val policy = DownloadPreferences.State(isLoaded = true, wifiAvailable = true)

  @Test
  fun `startup keeps the persisted job until the account and its downloads are ready`() {
    val restored = state(Status.Pending)
    assertThat(DownloadWork.from(State(), Access.ENABLED, policy)).isNull()
    assertThat(DownloadWork.from(restored, Access.ENABLED, DownloadPreferences.State())).isNull()
    assertThat(DownloadWork.from(restored, Access.LOCKED, policy)?.request).isNull()
    assertThat(DownloadWork.from(restored, Access.ENABLED, policy)?.request?.manualIds)
      .isEqualTo(setOf(1L))
  }

  @Test
  fun `a lost Wi-Fi route retains the job but stops reporting active downloads`() {
    val active = state(Status.Downloading(bytes = 5, total = 10))
    val cellular = policy.copy(wifiAvailable = false)
    val waiting = DownloadWork.from(active, Access.ENABLED, cellular)
    assertThat(waiting?.request?.wifiOnly).isEqualTo(true)
    assertThat(waiting?.progress).isNull()
    val allowed = DownloadWork.from(active, Access.ENABLED, cellular.copy(wifiOnly = false))
    assertThat(allowed?.progress?.percent).isEqualTo(50)
  }

  @Test
  fun `the notification combines active bytes and excludes queued and finished episodes`() {
    val active =
      state(
        Status.Downloading(bytes = 1, total = 2),
        Status.Downloading(bytes = 2, total = 8),
        Status.Pending,
        Status.Complete(100),
        Status.Failed(DownloadFailure.NETWORK),
      )
    val work = DownloadWork.from(active, Access.ENABLED, policy)
    assertThat(work?.progress).isEqualTo(DownloadWork.Progress(count = 2, percent = 30))
    val done = state(Status.Complete(100), Status.Failed(DownloadFailure.NETWORK))
    assertThat(DownloadWork.from(done, Access.ENABLED, policy)?.request).isNull()
  }

  @Test
  fun `one unknown size makes the notification indeterminate`() {
    val active =
      state(Status.Downloading(bytes = 1, total = 2), Status.Downloading(bytes = 2, total = null))
    assertThat(DownloadWork.from(active, Access.ENABLED, policy)?.progress)
      .isEqualTo(DownloadWork.Progress(count = 2, percent = null))
  }

  @Test
  fun `only new manual requests promote the job`() {
    val requested = state(Status.Pending)
    val automatic =
      requested.copy(downloads = requested.downloads.map { it.copy(automatic = true) })
    val background =
      checkNotNull(DownloadWork.from(automatic, Access.ENABLED, policy.copy(automaticQueue = true)))
    assertThat(background.request?.manualIds).isEqualTo(emptySet())
    assertThat(DownloadWork.from(automatic, Access.ENABLED, policy)?.request).isNull()
    val manual = checkNotNull(DownloadWork.from(requested, Access.ENABLED, policy))
    val locked = checkNotNull(DownloadWork.from(requested, Access.LOCKED, policy))
    assertThat(background.isNewManualRequest(DownloadWork())).isFalse()
    assertThat(manual.isNewManualRequest(null)).isFalse()
    assertThat(manual.isNewManualRequest(locked)).isFalse()
    assertThat(manual.isNewManualRequest(background)).isTrue()
    assertThat(manual.isNewManualRequest(manual)).isFalse()
  }

  private fun state(vararg statuses: Status) =
    State(
      isLoading = false,
      downloads =
        statuses.mapIndexed { index, status ->
          val id = index.toLong() + 1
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
        },
    )
}
