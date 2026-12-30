package software.ralf.storymile.downloads

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.asClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import software.ralf.app.platform.presenter.compose.test
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.buildTestScope
import software.ralf.app.platform.scope.runTestWithScope
import software.ralf.storymile.database.EpisodeDownload
import software.ralf.storymile.database.EpisodeDownload.Origin
import software.ralf.storymile.database.EpisodeDownloadDatabase
import software.ralf.storymile.discovery.DiscoveryPresenter
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.downloads.testing.FakeDownloadGate
import software.ralf.storymile.episodedetails.testing.FakeEpisodeDetailsPresenterFactory
import software.ralf.storymile.http.HttpClient
import software.ralf.storymile.podcast.EpisodeAudioSource
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.LocalEpisodeId
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.storage.testing.FakeStorage

class DownloadRepositoryTest {
  private val database = Database()
  private val storage = FakeStorage()
  private val files = EpisodeDownloadFiles(storage)
  private val http = Streams()
  private val gate = FakeDownloadGate()
  private val preferences =
    object : DownloadPreferences {
      override val state =
        MutableStateFlow(
          DownloadPreferences.State(
            isLoaded = true,
            network = DownloadPreferences.Network.WIFI,
            automaticQueue = true,
          ),
        )

      override fun setAutomaticQueue(enabled: Boolean) {
        state.value = state.value.copy(automaticQueue = enabled)
      }

      override fun setWifiOnly(enabled: Boolean) {
        state.value = state.value.copy(wifiOnly = enabled)
      }
    }

  @Test
  fun `the first two queue entries start first and later downloads appear above the batch`() =
    runTestWithScope { scope ->
      preferences.setAutomaticQueue(false)
      val queue = (1..4).map { episode(it) }
      queue.forEach { database.enqueue(it) }
      val repository = scope.openRepository()
      runCurrent()
      preferences.setAutomaticQueue(true)
      runCurrent()

      assertThat(repository.state.value.downloads.map { it.episode }).isEqualTo(queue)
      assertThat(http.requests).isEqualTo(queue.take(2).map { it.episode.enclosure.url })

      val later = episode(5)
      repository.download(later)
      runCurrent()
      http.release.complete(Unit)
      runCurrent()
      assertThat(repository.state.value.downloads.map { it.episode })
        .isEqualTo(listOf(later) + queue)
      assertThat(http.requests.drop(2))
        .isEqualTo((listOf(later) + queue.drop(2)).map { it.episode.enclosure.url })
    }

  @Test
  fun `restored manual requests take the first slots and queued requests keep their age`() =
    runTestWithScope { scope ->
      database.requestDownload(episode(1), Origin.AUTOMATIC)
      val oldestManual = database.requestDownload(episode(2), Origin.MANUAL)
      database.requestDownload(episode(3), Origin.AUTOMATIC)
      database.requestDownload(episode(4), Origin.MANUAL)
      val newestManual = database.requestDownload(episode(5), Origin.MANUAL)
      val repository = scope.openRepository()
      runCurrent()

      assertThat(http.requests).isEqualTo(listOf(2, 4).map { episode(it).episode.enclosure.url })
      repository.cancel(oldestManual)
      runCurrent()
      repository.cancel(newestManual)
      runCurrent()
      assertThat(http.requests)
        .isEqualTo(listOf(2, 4, 5, 1).map { episode(it).episode.enclosure.url })
    }

  @Test
  fun `queue automation waits for access and stops only unfinished automatic transfers`() =
    runTestWithScope { scope ->
      preferences.setAutomaticQueue(false)
      database.enqueue(episode(1))
      val repository = scope.openRepository()
      runCurrent()
      assertThat(repository.state.value.downloads).isEmpty()

      gate.setAccess(DownloadGate.Access.LOCKED)
      preferences.setAutomaticQueue(true)
      runCurrent()
      assertThat(repository.state.value.downloads).isEmpty()

      gate.setAccess(DownloadGate.Access.ENABLED)
      runCurrent()
      assertThat(repository.state.value.downloads.single().automatic).isTrue()
      repository.download(episode(1))
      database.enqueue(episode(2))
      runCurrent()
      assertThat(http.requests.size).isEqualTo(2)
      preferences.setAutomaticQueue(false)
      runCurrent()
      assertThat(repository.state.value.downloads.single().automatic).isFalse()
      http.release.complete(Unit)
      runCurrent()
      assertThat(repository.state.value.downloads.single().status)
        .isEqualTo(Status.Complete(2, "audio/mpeg"))
    }

  @Test
  fun `enabling queue downloads restores a deletion even while Undo is visible`() =
    runTestWithScope { scope ->
      val episode = episode(1)
      database.enqueue(episode)
      http.release.complete(Unit)
      val repository = scope.openRepository()
      runCurrent()
      val original = repository.state.value.downloads.single()
      val presenter: DownloadsPresenter<DownloadsPresenterImpl.Model> =
        DownloadsPresenterImpl(
          repository = repository,
          gate = gate,
          preferences = preferences,
          episodeDetailsFactory = FakeEpisodeDetailsPresenterFactory(),
          discoveryPresenterFactory =
            object : DiscoveryPresenter.Factory {
              override fun create(focusSearch: Boolean): DiscoveryPresenter<*> =
                error("Unexpected discovery")
            },
        )
      presenter.test(this) {
        awaitItem().page.onDelete(original.id)
        val hidden = awaitItem()
        val removal = checkNotNull(hidden.removal)
        checkNotNull(hidden.page.onAutomaticQueueChange).invoke(false)
        checkNotNull(awaitItem().page.onAutomaticQueueChange).invoke(true)
        runCurrent()
        removal.dismiss()
        runCurrent()

        val restored = repository.state.value.downloads.single()
        assertThat(restored.episode).isEqualTo(episode)
        assertThat(restored.status).isEqualTo(Status.Complete(2, "audio/mpeg"))
        assertThat(http.requests).isEqualTo(List(2) { episode.episode.enclosure.url })
        cancelAndIgnoreRemainingEvents()
      }
    }

  @Test
  fun `a manual request keeps the active transfer and overrides automatic requests`() =
    runTestWithScope { scope ->
      val repository = scope.openRepository()
      val episode = episode(1)
      database.enqueue(episode)
      runCurrent()
      val original = repository.state.value.downloads.single()
      assertThat(original.automatic).isTrue()
      assertThat(original.status).isEqualTo(Status.Downloading(bytes = 1, total = 2))

      repository.download(episode)
      database.requestQueueDownloads()
      runCurrent()
      assertThat(repository.state.value.downloads.single())
        .isEqualTo(original.copy(automatic = false))

      http.release.complete(Unit)
      runCurrent()
      assertThat(repository.state.value.downloads.single().status)
        .isEqualTo(Status.Complete(2, "audio/mpeg"))
      assertThat(http.requests).isEqualTo(listOf(episode.episode.enclosure.url))

      assertThat(files.read(downloadId = original.id, offset = 0, maxBytes = 2))
        .isNotNull()
        .isEqualTo(byteArrayOf(1, 2))
      repository.delete(original.id)
      runCurrent()
      assertThat(repository.state.value.downloads).isEmpty()
      assertThat(files.read(downloadId = original.id, offset = 0, maxBytes = 2)).isNull()
    }

  @Test
  fun `feed corrections and recording type changes reach previously completed downloads`() =
    runTestWithScope { scope ->
      val original = episode(1)
      val id = publish(original)
      database.completeDownload(downloadId = id, byteCount = 1, contentType = null)
      val repository = scope.openRepository()
      runCurrent()
      val before = repository.state.value.downloads.single()

      val corrected = original.copy(podcastTitle = "Corrected title")
      database.update(id) { it.copy(snapshot = corrected) }
      runCurrent()
      assertThat(repository.state.value.downloads.single())
        .isEqualTo(before.copy(episode = corrected))

      database.update(id) { it.copy(contentType = "audio/mp4") }
      runCurrent()
      assertThat(repository.openAudio(original.episodeKey)?.contentType).isEqualTo("audio/mp4")
      assertThat(before.episode).isEqualTo(original)
      assertThat(before.status).isEqualTo(Status.Complete(1))
    }

  @Test
  fun `replacing a queue entry stops the previous download even when the list size is unchanged`() =
    runTestWithScope { scope ->
      val first = database.requestDownload(episode(1), Origin.AUTOMATIC)
      val repository = scope.openRepository()
      runCurrent()
      assertThat(files.partialSize(first)).isEqualTo(1L)

      // The observer can see both changes in one database snapshot.
      database.removeDownload(first)
      val second = database.requestDownload(episode(2), Origin.AUTOMATIC)
      runCurrent()
      assertThat(repository.state.value.downloads.single().id).isEqualTo(second)
      assertThat(files.partialSize(first)).isEqualTo(0L)
      assertThat(files.partialSize(second)).isEqualTo(1L)
    }

  @Test
  fun `removing queue entries releases completed audio and cancels active writers`() =
    runTestWithScope { scope ->
      val saved = publish(episode(1))
      database.completeDownload(downloadId = saved, byteCount = 1, contentType = null)
      val repository = scope.openRepository()
      repository.download(episode(2))
      runCurrent()
      val active = repository.state.value.downloads.first().id
      assertThat(files.partialSize(active)).isEqualTo(1L)

      database.removeDownload(saved)
      database.removeDownload(active)
      runCurrent()
      http.release.complete(Unit)
      runCurrent()
      assertThat(repository.state.value.downloads).isEmpty()
      assertThat(files.publishedSize(saved)).isNull()
      assertThat(files.publishedSize(active)).isNull()
      assertThat(files.partialSize(active)).isEqualTo(0L)
    }

  @Test
  fun `cancelling one of two active downloads removes its partial file and starts the next`() =
    runTestWithScope { scope ->
      val repository = scope.openRepository()
      for (number in 1..3) {
        repository.download(episode(number))
      }
      runCurrent()

      val downloads = repository.state.value.downloads
      val waiting = downloads.single { it.status == Status.Pending }
      val active = downloads.first { it.status is Status.Downloading }
      assertThat(http.requests.size).isEqualTo(2)
      assertThat(files.partialSize(active.id)).isEqualTo(1L)

      repository.cancel(active.id)
      runCurrent()
      assertThat(files.partialSize(active.id)).isEqualTo(0L)
      assertThat(http.requests.last()).isEqualTo(waiting.episode.episode.enclosure.url)

      http.release.complete(Unit)
      runCurrent()
      val remaining = repository.state.value.downloads
      assertThat(remaining.map { it.status })
        .isEqualTo(List(2) { Status.Complete(2, "audio/mpeg") })
      assertThat(remaining.any { it.id == active.id }).isFalse()
    }

  @Test
  fun `bulk deletion skips pending transfers and preserves requests added after selection`() =
    runTestWithScope { scope ->
      val repository = scope.openRepository()
      for (number in 1..3) {
        repository.download(episode(number))
      }
      runCurrent()
      val selected = repository.state.value.downloads
      val started = http.requests.toList()
      assertThat(started.size).isEqualTo(2)
      assertThat(selected.count { it.status == Status.Pending }).isEqualTo(1)

      // A transfer arriving while the confirmation is open must be the next one to start.
      val later = episode(4)
      repository.download(later)
      runCurrent()
      val ids = selected.sortedBy { it.status == Status.Pending }.map { it.id }
      repository.delete(ids)
      runCurrent()

      assertThat(http.requests).isEqualTo(started + later.episode.enclosure.url)
      assertThat(repository.state.value.downloads.single().episode).isEqualTo(later)
      for (id in ids) {
        assertThat(files.partialSize(id)).isEqualTo(0L)
      }
      http.release.complete(Unit)
      runCurrent()
      assertThat(repository.state.value.downloads.single().status)
        .isEqualTo(Status.Complete(2, "audio/mpeg"))
    }

  @Test
  fun `one deletion failure survives successful removals and clears when retried`() =
    runTestWithScope { scope ->
      val older = publish(episode(1))
      val newer = publish(episode(2))
      val repository = scope.openRepository()
      runCurrent()
      database.failRemoval = newer

      repository.delete(listOf(newer, older))
      runCurrent()
      val state = repository.state.value
      assertThat(state.failure).isEqualTo(DownloadFailure.STORAGE)
      assertThat(state.downloads.single().id).isEqualTo(newer)
      assertThat(state.downloads.single().status).isEqualTo(Status.Failed(DownloadFailure.STORAGE))
      assertThat(files.publishedSize(older)).isNull()
      assertThat(database.downloads.value.single().downloadId).isEqualTo(newer)

      database.failRemoval = null
      repository.delete(newer)
      runCurrent()
      assertThat(repository.state.value.downloads).isEmpty()
      assertThat(repository.state.value.failure).isNull()
    }

  @Test
  fun `reopening a profile resumes even a previously stored full disk failure`() =
    runTestWithScope { scope ->
      val id = database.requestDownload(episode(1), Origin.MANUAL)
      database.failDownload(id, EpisodeDownload.Failure.INSUFFICIENT_STORAGE)
      http.release.complete(Unit)
      val restored = scope.openRepository()
      runCurrent()

      assertThat(restored.state.value.downloads.single().status)
        .isEqualTo(Status.Complete(2, "audio/mpeg"))
      assertThat(database.downloads.value.single().failure).isNull()
    }

  @Test
  fun `a download waits for enough space without reconnecting on each check`() =
    runTestWithScope { scope ->
      storage.availableBytes = 1
      val repository = scope.openRepository()
      repository.download(episode(1))
      runCurrent()
      val waiting = repository.state.value.downloads.single()
      assertThat(waiting.status).isEqualTo(Status.WaitingForStorage)
      assertThat(database.downloads.value.single().failure).isNull()
      advanceTimeBy(90.seconds)
      assertThat(http.requests.size).isEqualTo(1)

      storage.availableBytes = 2
      http.release.complete(Unit)
      advanceTimeBy(30.seconds)
      runCurrent()
      assertThat(repository.state.value.downloads.single())
        .isEqualTo(waiting.copy(status = Status.Complete(2, "audio/mpeg")))
    }

  @Test
  fun `deleting audio resumes a saved partial immediately with room for just the remainder`() =
    runTestWithScope { scope ->
      val old = publish(episode(1))
      val id = database.requestDownload(episode(2), Origin.MANUAL)
      http.etag = "\"original\""
      files.resetPartial(downloadId = id, etag = http.etag, total = 2)
      files.append(downloadId = id, offset = 0, bytes = byteArrayOf(1))
      storage.availableBytes = 0
      val repository = scope.openRepository()
      runCurrent()
      assertThat(repository.state.value.downloads.first().status)
        .isEqualTo(Status.WaitingForStorage)
      assertThat(files.partialSize(id)).isEqualTo(1L)

      storage.availableBytes = 1
      http.release.complete(Unit)
      repository.delete(old)
      runCurrent()
      assertThat(http.requests.size).isEqualTo(2)
      assertThat(http.lastResume).isEqualTo(EpisodeAudioSource.Resume(1, "\"original\""))
      assertThat(files.read(downloadId = id, offset = 0, maxBytes = 3))
        .isNotNull()
        .isEqualTo(byteArrayOf(1, 2))
    }

  @Test
  fun `restart only fetches pending audio until the user retries a missing file`() =
    runTestWithScope { scope ->
      // The process stopped after the rename and before the completion reached the database.
      val published = publish(episode(1))
      val missing = database.requestDownload(episode(2), Origin.MANUAL)
      database.completeDownload(downloadId = missing, byteCount = 3, contentType = "audio/mpeg")
      val pending = database.requestDownload(episode(3), Origin.MANUAL)
      http.release.complete(Unit)

      val repository = scope.openRepository()
      runCurrent()
      val byId = repository.state.value.downloads.associateBy { it.id }
      assertThat(byId.getValue(published).status).isEqualTo(Status.Complete(1))
      assertThat(database.downloads.value.single { it.downloadId == published }.byteCount)
        .isEqualTo(1L)
      assertThat(byId.getValue(missing).status).isEqualTo(Status.Failed(DownloadFailure.STORAGE))
      assertThat(byId.getValue(pending).status).isEqualTo(Status.Complete(2, "audio/mpeg"))
      assertThat(http.requests).isEqualTo(listOf(episode(3).episode.enclosure.url))

      repository.retry(missing)
      runCurrent()
      assertThat(repository.state.value.downloads.single { it.id == missing }.status)
        .isEqualTo(Status.Complete(2, "audio/mpeg"))
      assertThat(database.downloads.value.single { it.downloadId == missing }.byteCount)
        .isEqualTo(2L)
    }

  @Test
  fun `retrying a failed database write reuses the published file`() = runTestWithScope { scope ->
    val repository = scope.openRepository()
    database.failCompletion = true
    http.release.complete(Unit)
    repository.download(episode(1))
    runCurrent()
    val failed = repository.state.value.downloads.single()
    assertThat(failed.status).isEqualTo(Status.Failed(DownloadFailure.STORAGE))

    database.failCompletion = false
    repository.retry(failed.id)
    runCurrent()
    assertThat(http.requests.size).isEqualTo(1)
    assertThat(repository.state.value.downloads.single().status).isEqualTo(Status.Complete(2))
    repository.cancel(failed.id)
    runCurrent()
    assertThat(files.publishedSize(failed.id)).isEqualTo(2L)
  }

  @Test
  fun `a full volume stops waiting requests before they connect`() = runTestWithScope { scope ->
    for (number in 1..5) {
      database.requestDownload(episode(number), Origin.AUTOMATIC)
    }
    storage.availableBytes = 0
    val repository = scope.openRepository()
    runCurrent()
    assertThat(http.requests.size).isEqualTo(2)
    assertThat(repository.state.value.downloads.map { it.status })
      .isEqualTo(List(5) { Status.WaitingForStorage })

    repository.cancel(repository.state.value.downloads.first().id)
    preferences.state.value =
      preferences.state.value.copy(network = DownloadPreferences.Network.OTHER)
    runCurrent()
    storage.availableBytes = 10
    http.release.complete(Unit)
    advanceTimeBy(60.seconds)
    assertThat(http.requests.size).isEqualTo(2)
    preferences.state.value =
      preferences.state.value.copy(network = DownloadPreferences.Network.WIFI)
    runCurrent()
    assertThat(repository.state.value.downloads.map { it.status })
      .isEqualTo(List(4) { Status.Complete(2, "audio/mpeg") })
  }

  @Test
  fun `a failed completion during recovery still allows deletion`() = runTestWithScope { scope ->
    val id = publish(episode(1))
    database.failCompletion = true
    val repository = scope.openRepository()
    runCurrent()
    assertThat(repository.state.value.downloads.single().status)
      .isEqualTo(Status.Failed(DownloadFailure.STORAGE))
    repository.delete(id)
    runCurrent()
    assertThat(repository.state.value.downloads).isEmpty()
    assertThat(files.publishedSize(id)).isNull()
  }

  @Test
  fun `network failures stop after five retries and get a fresh budget on restart`() =
    runTestWithScope { scope ->
      val clock = testScheduler.timeSource.asClock(Instant.fromEpochMilliseconds(0))
      val first = Scope.buildTestScope(this)
      val repository = first.openRepository(clock)
      http.responseStatus = 503
      repository.download(episode(1))
      runCurrent()
      for (attempt in 1..5) {
        val deadline = (repository.state.value.downloads.single().status as Status.Retrying).at
        val interval = (5 shl (attempt - 1)).seconds
        val remaining = deadline - clock.now()
        assertThat(remaining >= interval && remaining < interval * 1.2).isTrue()
        advanceTimeBy(remaining)
        assertThat(http.requests.size).isEqualTo(attempt)
        runCurrent()
      }
      assertThat(repository.state.value.downloads.single().status)
        .isEqualTo(Status.Failed(DownloadFailure.NETWORK))
      advanceTimeBy(600.seconds)
      assertThat(http.requests.size).isEqualTo(6)
      first.destroy()

      val restored = scope.openRepository(clock)
      runCurrent()
      assertThat(http.requests.size).isEqualTo(7)
      val retry = restored.state.value.downloads.single().status as Status.Retrying
      assertThat(retry.at - clock.now() < 6.seconds).isTrue()
    }

  @Test
  fun `restarting during backoff retries immediately and keeps invalid responses stopped`() =
    runTestWithScope { scope ->
      val clock = testScheduler.timeSource.asClock(Instant.fromEpochMilliseconds(0))
      val first = Scope.buildTestScope(this)
      val repository = first.openRepository(clock)
      http.responseStatus = 404
      repository.download(episode(1))
      runCurrent()
      http.responseStatus = 429
      http.retryAfter = "120"
      repository.download(episode(2))
      runCurrent()
      assertThat(repository.state.value.downloads.first().status is Status.Retrying).isTrue()
      first.destroy()

      http.responseStatus = 200
      http.release.complete(Unit)
      val restored = scope.openRepository(clock)
      runCurrent()
      assertThat(http.requests.size).isEqualTo(3)
      assertThat(restored.state.value.downloads.map { it.status })
        .isEqualTo(
          listOf(Status.Complete(2, "audio/mpeg"), Status.Failed(DownloadFailure.INVALID_RESPONSE)),
        )
    }

  @Test
  fun `retry now advances the same automatic download once without removing it`() =
    runTestWithScope { scope ->
      val clock = testScheduler.timeSource.asClock(Instant.fromEpochMilliseconds(0))
      val episode = episode(1)
      val id = database.requestDownload(episode, Origin.AUTOMATIC)
      http.responseStatus = 503
      val repository = scope.openRepository(clock)
      val action = repository.episodeDownloadAction(episode, gate, backgroundScope)
      runCurrent()
      val retry = checkNotNull(action.value)
      assertThat(retry.status is Status.Retrying).isTrue()
      assertThat(http.requests.size).isEqualTo(1)

      http.responseStatus = 200
      val retryNow = checkNotNull(retry.onClick)
      retryNow()
      runCurrent()
      assertThat(http.requests.size).isEqualTo(2)
      val active = repository.state.value.downloads.single()
      assertThat(active.id).isEqualTo(id)
      assertThat(active.automatic).isTrue()
      assertThat(active.status is Status.Downloading).isTrue()

      // Neither a stale tap nor the old deadline can interrupt the new transfer.
      retryNow()
      advanceTimeBy(10.seconds)
      http.release.complete(Unit)
      runCurrent()
      assertThat(http.requests.size).isEqualTo(2)
      assertThat(repository.state.value.downloads.single().status)
        .isEqualTo(Status.Complete(2, "audio/mpeg"))
    }

  @Test
  fun `a server delay cannot be accelerated and waits for connectivity`() =
    runTestWithScope { scope ->
      val clock = testScheduler.timeSource.asClock(Instant.fromEpochMilliseconds(0))
      val repository = scope.openRepository(clock)
      http.responseStatus = 429
      http.retryAfter = "120"
      repository.download(episode(1))
      runCurrent()
      val delayed = repository.state.value.downloads.single()
      val action = repository.episodeDownloadAction(delayed.episode, gate, backgroundScope)
      assertThat(checkNotNull(action.value).onClick).isNull()
      repository.retry(delayed.id)
      runCurrent()
      assertThat(repository.state.value.downloads.single()).isEqualTo(delayed)
      advanceTimeBy(119.seconds)
      assertThat(http.requests.size).isEqualTo(1)
      preferences.state.value =
        preferences.state.value.copy(network = DownloadPreferences.Network.OFFLINE)
      advanceTimeBy(5.seconds)
      assertThat(http.requests.size).isEqualTo(1)
      http.responseStatus = 200
      http.release.complete(Unit)
      preferences.state.value =
        preferences.state.value.copy(network = DownloadPreferences.Network.WIFI)
      runCurrent()
      assertThat(http.requests.size).isEqualTo(2)
      assertThat(repository.state.value.downloads.single().status)
        .isEqualTo(Status.Complete(2, "audio/mpeg"))
    }

  @Test
  fun `a manual retry after exhaustion still observes the server deadline`() =
    runTestWithScope { scope ->
      val clock = testScheduler.timeSource.asClock(Instant.fromEpochMilliseconds(0))
      val repository = scope.openRepository(clock)
      http.responseStatus = 429
      http.retryAfter = "120"
      repository.download(episode(1))
      runCurrent()
      repeat(5) {
        val retry = repository.state.value.downloads.single().status as Status.Retrying
        advanceTimeBy(retry.at - clock.now())
        runCurrent()
      }
      val failed = repository.state.value.downloads.single()
      assertThat(failed.status).isEqualTo(Status.Failed(DownloadFailure.NETWORK))
      repository.retry(failed.id)
      advanceTimeBy(120.seconds)
      assertThat(http.requests.size).isEqualTo(6)
      runCurrent()
      assertThat(http.requests.size).isEqualTo(7)
      assertThat(repository.state.value.downloads.single().status is Status.Retrying).isTrue()
    }

  @Test
  fun `cancelling a delayed attempt removes its wake and permanent failures stay stopped`() =
    runTestWithScope { scope ->
      val clock = testScheduler.timeSource.asClock(Instant.fromEpochMilliseconds(0))
      val repository = scope.openRepository(clock)
      http.responseStatus = 503
      repository.download(episode(1))
      runCurrent()
      repository.cancel(repository.state.value.downloads.single().id)
      http.responseStatus = 404
      repository.download(episode(2))
      advanceTimeBy(120.seconds)
      assertThat(http.requests.size).isEqualTo(2)
      assertThat(repository.state.value.downloads.single().status)
        .isEqualTo(Status.Failed(DownloadFailure.INVALID_RESPONSE))
    }

  @Test
  fun `a cancelled HTTP response releases its slot for the next request`() =
    runTestWithScope { scope ->
      val repository = scope.openRepository()
      http.cancelNext = true
      for (number in 1..3) {
        repository.download(episode(number))
      }
      runCurrent()
      assertThat(http.requests.size).isEqualTo(3)
      assertThat(repository.state.value.downloads.last().status is Status.Retrying).isTrue()
    }

  @Test
  fun `playback waits for recovery and ignores unrelated or missing files`() =
    runTestWithScope { scope ->
      val episode = episode(1)
      val id = publish(episode)
      val repository = scope.openRepository()

      // Open before the repository emits its first recovered snapshot.
      val file = checkNotNull(repository.openAudio(episode.episodeKey))
      assertThat(file.byteCount).isEqualTo(1L)
      assertThat(file.contentType).isEqualTo(episode.episode.enclosure.type)
      assertThat(
          repository.openAudio(episode.copy(feedUrl = "https://example.test/other").episodeKey),
        )
        .isNull()

      files.delete(id)
      assertThat(repository.openAudio(episode.episodeKey)).isNull()
      assertThat(file.read(offset = 0, maxBytes = 1)).isNull()
    }

  @Test
  fun `playback ignores an unfinished transfer until it is published`() =
    runTestWithScope { scope ->
      val repository = scope.openRepository()
      val episode = episode(1)
      repository.download(episode)
      runCurrent()
      assertThat(repository.openAudio(episode.episodeKey)).isNull()
      http.release.complete(Unit)
      runCurrent()
      val file = checkNotNull(repository.openAudio(episode.episodeKey))
      assertThat(file.read(offset = 1, maxBytes = 1)).isNotNull().isEqualTo(byteArrayOf(2))
    }

  @Test
  fun `locked access blocks new downloads and keeps saved audio readable and deletable`() =
    runTestWithScope { scope ->
      val id = publish(episode(1))
      database.completeDownload(downloadId = id, byteCount = 1, contentType = "audio/mpeg")
      gate.setAccess(DownloadGate.Access.LOCKED)

      val repository = scope.openRepository()
      repository.download(episode(2))
      runCurrent()
      assertThat(repository.state.value.downloads.single().status)
        .isEqualTo(Status.Complete(1, "audio/mpeg"))
      assertThat(http.requests).isEmpty()
      assertThat(files.read(downloadId = id, offset = 0, maxBytes = 1))
        .isNotNull()
        .isEqualTo(byteArrayOf(7))

      repository.delete(id)
      runCurrent()
      assertThat(repository.state.value.downloads).isEmpty()
      assertThat(files.read(downloadId = id, offset = 0, maxBytes = 1)).isNull()
    }

  @Test
  fun `losing access stops active transfers and restoring access restarts all pending downloads`() =
    runTestWithScope { scope ->
      val repository = scope.openRepository()
      for (number in 1..3) {
        repository.download(episode(number))
      }
      runCurrent()
      assertThat(http.requests.size).isEqualTo(2)

      gate.setAccess(DownloadGate.Access.LOCKED)
      runCurrent()
      http.release.complete(Unit)
      runCurrent()
      assertThat(repository.state.value.downloads.map { it.status })
        .isEqualTo(List(3) { Status.Pending })
      assertThat(http.requests.size).isEqualTo(2)

      for (request in repository.state.value.downloads) {
        assertThat(files.partialSize(request.id)).isEqualTo(0L)
      }
      gate.setAccess(DownloadGate.Access.ENABLED)
      runCurrent()
      assertThat(repository.state.value.downloads.map { it.status })
        .isEqualTo(List(3) { Status.Complete(2, "audio/mpeg") })
      assertThat(http.requests.size).isEqualTo(5)
    }

  @Test
  fun `restored requests wait for access without requiring a new command`() =
    runTestWithScope { scope ->
      database.requestDownload(episode(1), Origin.AUTOMATIC)
      gate.setAccess(DownloadGate.Access.LOCKED)
      val repository = scope.openRepository()
      runCurrent()
      assertThat(repository.state.value.downloads.single().status).isEqualTo(Status.Pending)
      assertThat(http.requests).isEmpty()
      gate.setAccess(DownloadGate.Access.ENABLED)
      runCurrent()
      assertThat(http.requests).isEqualTo(listOf(episode(1).episode.enclosure.url))
      repository.cancel(repository.state.value.downloads.single().id)
      runCurrent()
    }

  @Test
  fun `restored transfers wait for preferences and Wi-Fi without delaying offline playback`() =
    runTestWithScope { scope ->
      val saved = episode(1)
      val completed = publish(saved)
      database.completeDownload(downloadId = completed, byteCount = 1, contentType = null)
      database.requestDownload(episode(2), Origin.AUTOMATIC)
      preferences.state.value =
        DownloadPreferences.State(network = DownloadPreferences.Network.WIFI)
      val repository = scope.openRepository()
      runCurrent()

      assertThat(http.requests).isEmpty()
      assertThat(repository.openAudio(saved.episodeKey)).isNotNull()
      preferences.state.value =
        DownloadPreferences.State(
          isLoaded = true,
          automaticQueue = true,
          network = DownloadPreferences.Network.OTHER,
        )
      runCurrent()
      assertThat(repository.state.value.downloads.first().status).isEqualTo(Status.WaitingForWifi)
      assertThat(http.requests).isEmpty()
      assertThat(repository.openAudio(saved.episodeKey)).isNotNull()

      preferences.state.value =
        preferences.state.value.copy(network = DownloadPreferences.Network.WIFI)
      http.release.complete(Unit)
      runCurrent()
      assertThat(http.requests).isEqualTo(listOf(episode(2).episode.enclosure.url))
    }

  @Test
  fun `losing Wi-Fi pauses active and waiting requests until cellular data is allowed`() =
    runTestWithScope { scope ->
      val repository = scope.openRepository()
      for (number in 1..3) {
        repository.download(episode(number))
      }
      runCurrent()
      assertThat(http.requests.size).isEqualTo(2)

      preferences.state.value =
        preferences.state.value.copy(network = DownloadPreferences.Network.OTHER)
      runCurrent()
      assertThat(repository.state.value.downloads.map { it.status })
        .isEqualTo(List(3) { Status.WaitingForWifi })

      repository.cancel(repository.state.value.downloads.first().id)
      repository.download(episode(4))
      http.release.complete(Unit)
      runCurrent()
      assertThat(http.requests.size).isEqualTo(2)
      preferences.setWifiOnly(false)
      runCurrent()
      assertThat(repository.state.value.downloads.map { it.status })
        .isEqualTo(List(3) { Status.Complete(2, "audio/mpeg") })
      assertThat(http.requests.size).isEqualTo(5)
    }

  @Test
  fun `cellular downloads wait offline and recover without a manual retry`() =
    runTestWithScope { scope ->
      preferences.state.value =
        DownloadPreferences.State(
          wifiOnly = false,
          isLoaded = true,
          network = DownloadPreferences.Network.OFFLINE,
        )
      val repository = scope.openRepository()
      repository.download(episode(1))
      runCurrent()
      assertThat(http.requests).isEmpty()

      preferences.state.value =
        preferences.state.value.copy(network = DownloadPreferences.Network.OTHER)
      runCurrent()
      assertThat(http.requests.size).isEqualTo(1)
      preferences.state.value =
        preferences.state.value.copy(network = DownloadPreferences.Network.WIFI)
      runCurrent()
      assertThat(http.requests.size).isEqualTo(1)
      preferences.state.value =
        preferences.state.value.copy(network = DownloadPreferences.Network.OFFLINE)
      runCurrent()
      assertThat(repository.state.value.downloads.single().status)
        .isEqualTo(Status.WaitingForNetwork)
      preferences.state.value =
        preferences.state.value.copy(network = DownloadPreferences.Network.WIFI)
      http.release.complete(Unit)
      runCurrent()
      assertThat(http.requests.size).isEqualTo(2)
      assertThat(repository.state.value.downloads.single().status)
        .isEqualTo(Status.Complete(2, "audio/mpeg"))
    }

  @Test
  fun `startup discards stale partials and restarts the same request from byte zero`() =
    runTestWithScope { scope ->
      storage.clock = testScheduler.timeSource.asClock(Instant.fromEpochMilliseconds(0))
      val id = database.requestDownload(episode(1), Origin.MANUAL)
      http.etag = "\"original\""
      files.resetPartial(downloadId = id, etag = http.etag, total = 2)
      files.append(downloadId = id, offset = 0, bytes = byteArrayOf(7))
      advanceTimeBy(2.days)

      preferences.state.value =
        preferences.state.value.copy(network = DownloadPreferences.Network.OFFLINE)
      val repository = scope.openRepository(storage.clock)
      runCurrent()
      assertThat(storage.noBackupFiles.directory("downloads-v1").names()).isEmpty()
      assertThat(repository.state.value.downloads.single().id).isEqualTo(id)

      preferences.state.value =
        preferences.state.value.copy(network = DownloadPreferences.Network.WIFI)
      http.release.complete(Unit)
      runCurrent()
      assertThat(http.lastResume).isNull()
      assertThat(files.read(downloadId = id, offset = 0, maxBytes = 2))
        .isNotNull()
        .isEqualTo(byteArrayOf(1, 2))
    }

  @Test
  fun `after a Wi-Fi interruption and restart the player receives the original bytes`() =
    runTestWithScope { scope ->
      val episode = episode(1)
      http.etag = "\"original\""
      val first = Scope.buildTestScope(this)
      val repository = first.openRepository()
      repository.download(episode)
      runCurrent()
      preferences.state.value =
        preferences.state.value.copy(network = DownloadPreferences.Network.OFFLINE)
      runCurrent()
      first.destroy()
      runCurrent()

      val restored = scope.openRepository()
      runCurrent()
      assertThat(http.requests.size).isEqualTo(1)
      preferences.state.value =
        preferences.state.value.copy(network = DownloadPreferences.Network.WIFI)
      runCurrent()
      assertThat(http.lastResume).isEqualTo(EpisodeAudioSource.Resume(1, "\"original\""))
      assertThat(restored.state.value.downloads.single().status)
        .isEqualTo(Status.Downloading(bytes = 1, total = 2))
      assertThat(restored.openAudio(episode.episodeKey)).isNull()

      http.release.complete(Unit)
      runCurrent()
      val audio = checkNotNull(restored.openAudio(episode.episodeKey))
      assertThat(audio.read(offset = 0, maxBytes = 3)).isNotNull().isEqualTo(byteArrayOf(1, 2))
    }

  @Test
  fun `leaving a profile stops its worker before it can publish audio`() =
    runTestWithScope { scope ->
      val repository = scope.openRepository()
      repository.download(episode(1))
      runCurrent()
      val id = repository.state.value.downloads.single().id
      assertThat(files.partialSize(id)).isEqualTo(1L)

      scope.destroy()
      runCurrent()
      http.release.complete(Unit)
      runCurrent()
      assertThat(files.publishedSize(id)).isNull()
      assertThat(database.downloads.value.single().byteCount).isNull()
    }

  private fun Scope.openRepository(clock: Clock = Clock.System): DownloadRepository =
    DownloadRepositoryImpl(
        database = database,
        files = files,
        transfer = EpisodeTransfer(source = http, files = files),
        clock = clock,
        gate = gate,
        preferences = preferences,
      )
      .also { register(it) }

  private suspend fun publish(episode: EpisodeSnapshot): Long {
    val id = database.requestDownload(episode, Origin.MANUAL)
    files.append(downloadId = id, offset = 0, bytes = byteArrayOf(7))
    files.publish(downloadId = id, byteCount = 1)
    return id
  }

  private fun episode(number: Int) =
    EpisodeSnapshot(
      feedUrl = "https://example.test/feed",
      podcastTitle = "Show",
      artworkUrl = null,
      episode =
        PodcastEpisode(
          id = "id-$number",
          title = "Episode $number",
          description = null,
          author = null,
          artworkUrl = null,
          publishedAt = null,
          duration = null,
          enclosure =
            PodcastEnclosure(
              url = "https://example.test/$number.mp3",
              type = "audio/mpeg",
              length = null,
            ),
        ),
    )

  /** Pause each response after the first byte until the test releases all streams. */
  private class Streams : EpisodeAudioSource {
    val requests: List<String>
      field = mutableListOf<String>()
    val release = CompletableDeferred<Unit>()
    var cancelNext = false
    var responseStatus = 200
    var retryAfter: String? = null
    var etag: String? = null
    var lastResume: EpisodeAudioSource.Resume? = null
      private set

    override suspend fun stream(
      url: String,
      resume: EpisodeAudioSource.Resume?,
      onResponse: suspend (HttpClient.StreamResponse) -> Unit,
    ) {
      requests += url
      lastResume = resume
      if (cancelNext) {
        cancelNext = false
        throw CancellationException("Stream closed")
      }
      onResponse(
        object : HttpClient.StreamResponse {
          override val status = if (resume == null) responseStatus else 206
          private var index = resume?.offset?.toInt() ?: 0

          override fun header(name: String): String? =
            when (name.lowercase()) {
              "retry-after" -> retryAfter
              "etag" -> etag
              "content-range" -> if (resume == null) null else "bytes 1-1/2"
              "content-length" -> if (resume == null) "2" else "1"
              "content-type" -> "audio/mpeg"
              else -> null
            }

          override suspend fun read(maxBytes: Int): ByteArray =
            when (index++) {
              0 -> byteArrayOf(1)
              1 -> {
                release.await()
                byteArrayOf(2)
              }
              else -> byteArrayOf()
            }
        },
      )
    }
  }

  /** Keep requests across scope changes, including promotions and interrupted publications. */
  private class Database : EpisodeDownloadDatabase {
    private var nextId = 1L
    var failCompletion = false
    var failRemoval: Long? = null
    override val downloads: StateFlow<List<EpisodeDownload>>
      field = MutableStateFlow(emptyList<EpisodeDownload>())

    private val queued = mutableListOf<EpisodeSnapshot>()
    override val queueNeedsDownloads = MutableStateFlow(false)

    fun enqueue(episode: EpisodeSnapshot) {
      queued += episode
      queueNeedsDownloads.value = true
    }

    override suspend fun clearQueueDownloadExclusions() {
      queueNeedsDownloads.value = queued.any { episode ->
        downloads.value.none { it.snapshot == episode }
      }
    }

    override suspend fun requestQueueDownloads() {
      val existing = downloads.value.mapTo(mutableSetOf()) { it.snapshot.episodeKey }
      val batch =
        queued.filter { existing.add(it.episodeKey) }.map { newRequest(it, Origin.AUTOMATIC) }
      downloads.value = batch + downloads.value
      queueNeedsDownloads.value = false
    }

    override suspend fun cancelPendingQueueDownloads() {
      downloads.value =
        downloads.value.filterNot {
          it.origin == Origin.AUTOMATIC && it.byteCount == null && it.snapshot in queued
        }
    }

    override suspend fun requestDownload(episode: EpisodeSnapshot, origin: Origin): Long {
      val existing = downloads.value.find { it.snapshot.episodeKey == episode.episodeKey }
      if (existing != null) {
        if (origin == Origin.MANUAL) {
          update(existing.downloadId) { it.copy(origin = origin) }
        }
        return existing.downloadId
      }
      val request = newRequest(episode, origin)
      downloads.value = listOf(request) + downloads.value
      return request.downloadId
    }

    private fun newRequest(episode: EpisodeSnapshot, origin: Origin): EpisodeDownload {
      val id = nextId++
      return EpisodeDownload(
        downloadId = id,
        episodeId = LocalEpisodeId(id),
        snapshot = episode,
        sourceUrl = episode.episode.enclosure.url,
        origin = origin,
        byteCount = null,
        contentType = null,
      )
    }

    override suspend fun completeDownload(downloadId: Long, byteCount: Long, contentType: String?) {
      check(!failCompletion)
      update(downloadId) {
        if (it.byteCount == null) {
          it.reset().copy(byteCount = byteCount, contentType = contentType)
        } else {
          it
        }
      }
    }

    override suspend fun failDownload(downloadId: Long, failure: EpisodeDownload.Failure) {
      update(downloadId) { it.copy(failure = failure) }
    }

    override suspend fun resetDownload(downloadId: Long) {
      update(downloadId) { it.reset() }
    }

    private fun EpisodeDownload.reset() = copy(byteCount = null, contentType = null, failure = null)

    override suspend fun removeDownload(downloadId: Long) {
      check(downloadId != failRemoval)
      downloads.value = downloads.value.filterNot { it.downloadId == downloadId }
    }

    fun update(id: Long, change: (EpisodeDownload) -> EpisodeDownload) {
      downloads.value = downloads.value.map { if (it.downloadId == id) change(it) else it }
    }
  }
}
