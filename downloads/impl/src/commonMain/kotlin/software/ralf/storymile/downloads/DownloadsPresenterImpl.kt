package software.ralf.storymile.downloads

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import software.ralf.app.platform.presenter.BaseModel
import software.ralf.app.platform.presenter.backstack.nav3.backstack
import software.ralf.app.platform.presenter.backstack.nav3.presenterBackstack
import software.ralf.app.platform.presenter.compose.ComposePresenter
import software.ralf.storymile.discovery.DiscoveryPresenter
import software.ralf.storymile.downloads.DownloadRepository.Download
import software.ralf.storymile.downloads.DownloadRepository.Status
import software.ralf.storymile.episodedetails.EpisodeDetailsPresenter
import software.ralf.storymile.episodedetails.LocalEpisodeListPlayback
import software.ralf.storymile.player.EpisodeListPlayback
import software.ralf.storymile.podcastshows.ShowPresenter
import software.ralf.storymile.user.LocalOpenSettings
import software.ralf.storymile.user.UserScope

/** Existing files stay available when this profile loses permission to start new downloads. */
@Inject
@ContributesBinding(UserScope::class, binding = binding<DownloadsPresenter<*>>())
class DownloadsPresenterImpl(
  private val repository: DownloadRepository,
  private val gate: DownloadGate,
  private val preferences: DownloadPreferences,
  private val episodeDetailsFactory: EpisodeDetailsPresenter.Factory,
  private val discoveryPresenterFactory: DiscoveryPresenter.Factory,
) : DownloadsPresenter<DownloadsPresenterImpl.Model> {
  @Composable
  override fun present(input: Unit): Model {
    val state = repository.state.collectAsState().value
    val access by gate.access.collectAsState()
    val policy by preferences.state.collectAsState()
    val enabled = access == DownloadGate.Access.ENABLED
    val deletions = remember { Deletions(repository) }
    DisposableEffect(deletions) {
      // The tab can close before the renderer displays the snackbar.
      onDispose { deletions.pending?.dismiss() }
    }
    val rows = deletions.visibleRows(state.downloads)
    SideEffect { deletions.reconcile(state.downloads) }
    val root = remember { ComposePresenter<Unit, Selection> { Selection(null) } }

    return presenterBackstack(root) { models ->
      val selection = models.last() as? Selection
      val selectedId = selection?.id
      val selected = selectedId?.let { id -> rows.find { it.id == id } }
      if (selectedId != null && selected == null) {
        // If a selected row disappears, pop only that destination.
        val removed = backstack.last()
        LaunchedEffect(removed) {
          if (backstack.last() === removed) {
            pop()
          }
        }
      }
      val preview = selected ?: rows.firstOrNull()
      val details = preview?.let { row ->
        key(row.id) {
          val presenter = remember(row.episode) { episodeDetailsFactory.create(row.episode) }
          presenter.present(Unit)
        }
      }
      Model(
        page =
          Page(
            onOpenSettings = LocalOpenSettings.current,
            loading = state.isLoading,
            failure = state.failure,
            access = access,
            automaticQueue = policy.automaticQueue,
            preferenceError = enabled && policy.hasError,
            onAutomaticQueueChange =
              if (enabled && policy.isLoaded) {
                { automatic -> setAutomaticQueue(automatic, deletions) }
              } else {
                null
              },
            downloads = rows,
            playback = LocalEpisodeListPlayback.current,
            preview = details,
            previewId = preview?.id,
            onSelect = { id ->
              val destination = ComposePresenter<Unit, Selection> { Selection(id) }
              if (backstack.size == 1) {
                push(destination)
              } else {
                replaceTop(destination)
              }
            },
            onCancel = { repository.cancel(it) },
            onRetry =
              if (enabled) {
                { repository.retry(it) }
              } else {
                null
              },
            onDelete = { deletions.offer(it) },
            onDiscover = { push(discoveryPresenterFactory.create()) },
          ),
        openedEpisode = details.takeIf { selected != null },
        discovery = if (selection == null) models.drop(1) else emptyList(),
        onBack = { pop() },
        onDownloadsSelected = {
          while (backstack.size > 1) {
            pop()
          }
        },
        removal = deletions.pending,
      )
    }
  }

  /** Only an explicit switch from off to on overrides earlier deletions. */
  private fun setAutomaticQueue(enabled: Boolean, deletions: Deletions) {
    // Access can change before the last rendered switch receives a tap.
    if (
      gate.access.value != DownloadGate.Access.ENABLED ||
        preferences.state.value.automaticQueue == enabled
    ) {
      return
    }
    if (enabled) {
      // Finish the deletion first so the Undo timeout cannot exclude the episode again.
      deletions.pending?.dismiss()
      repository.clearQueueDownloadExclusions()
    }
    preferences.setAutomaticQueue(enabled)
  }

  /** Hide a row during Undo. Keep the actual file until the user dismisses the offer. */
  private class Deletions(private val repository: DownloadRepository) {
    var pending by mutableStateOf<Removal?>(null)
      private set

    private var deleting by mutableStateOf(emptySet<Long>())

    /** Keep a row hidden between committing its deletion and receiving the repository update. */
    fun visibleRows(downloads: List<Download>): List<Download> {
      val pendingId = pending?.id
      val committed = deleting
      // Most updates just advance a transfer. Keep the repository's snapshot in that case.
      if (pendingId == null && committed.isEmpty()) {
        return downloads
      }
      return downloads.filterNot { row ->
        row.id == pendingId || (row.status is Status.Complete && row.id in committed)
      }
    }

    /**
     * A failed deletion leaves a retryable row. Surface it immediately, including after a retry.
     */
    fun reconcile(downloads: List<Download>) {
      if (deleting.isNotEmpty()) {
        deleting =
          deleting.filterTo(mutableSetOf()) { id ->
            downloads.any { it.id == id && it.status is Status.Complete }
          }
      }
    }

    fun offer(downloadId: Long) {
      pending?.dismiss()
      pending =
        object : Removal {
          override val id = downloadId

          override fun undo() {
            if (pending === this) {
              pending = null
            }
          }

          override fun dismiss() {
            if (pending === this) {
              pending = null
              deleting = deleting + id
              repository.delete(id)
            }
          }
        }
    }
  }

  private data class Selection(val id: Long?) : BaseModel

  /** Only the current offer can restore or delete a file. */
  interface Removal {
    val id: Long

    fun undo()

    fun dismiss()
  }

  /** Shared row actions and the details to preview beside the list when space permits. */
  data class Page(
    val onOpenSettings: (() -> Unit)?,
    val loading: Boolean,
    val failure: DownloadFailure?,
    val access: DownloadGate.Access,
    val automaticQueue: Boolean,
    val preferenceError: Boolean,
    val onAutomaticQueueChange: ((Boolean) -> Unit)?,
    val downloads: List<Download>,
    val preview: BaseModel?,
    val previewId: Long?,
    val onSelect: (Long) -> Unit,
    val onCancel: (Long) -> Unit,
    val onRetry: ((Long) -> Unit)?,
    val onDelete: (Long) -> Unit,
    val onDiscover: () -> Unit,
    val playback: EpisodeListPlayback? = null,
  ) : BaseModel {
    val enabled = access == DownloadGate.Access.ENABLED
    val showStorageError = failure != null || preferenceError
    val count = downloads.count { it.status is Status.Complete }
    val bytes = downloads.sumOf { (it.status as? Status.Complete)?.byteCount ?: 0L }
  }

  /** A selected episode is a separate destination only on narrow screens. */
  data class Model(
    val page: Page,
    val openedEpisode: BaseModel?,
    val discovery: List<BaseModel>,
    val onBack: () -> Unit,
    override val onDownloadsSelected: () -> Unit,
    val removal: Removal?,
  ) : DownloadsPresenter.Model, ShowPresenter.Host {
    override val currentShow: ShowPresenter.Model?
      get() = discovery.lastOrNull() as? ShowPresenter.Model
  }
}
