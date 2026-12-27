package software.ralf.storymile.permissions

import androidx.datastore.core.IOException
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import software.ralf.storymile.permissions.PermissionDialogs.Prompt

/** Shares a single queue between background callers and the activity's permission presenter. */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<PermissionRepository>())
@ContributesBinding(AppScope::class, binding = binding<PermissionDialogs>())
class PermissionRepositoryImpl(
  private val platform: PermissionPlatform,
  @ForScope(AppScope::class) private val scope: CoroutineScope,
) : PermissionRepository, PermissionDialogs {
  private val grants = Permission.entries.associateWith { MutableStateFlow(platform.check(it)) }
  private val requests = mutableListOf<Request>()
  private var active: Prompt? = null
  private val asked = mutableSetOf<Permission>()
  private var historyLoaded = false
  private val history =
    scope.launch(start = CoroutineStart.LAZY) {
      val previous =
        try {
          platform.previouslyAsked()
        } catch (_: IOException) {
          // If storage is unavailable, only an explicit user action should open a dialog.
          Permission.entries
        }
      synchronized(this@PermissionRepositoryImpl) {
        asked.addAll(previous)
        historyLoaded = true
        publish()
      }
    }

  override val next: StateFlow<Prompt?>
    field = MutableStateFlow(null)

  override fun state(permission: Permission): StateFlow<PermissionState> =
    grants.getValue(permission)

  @Synchronized
  override fun request(permission: Permission, policy: RequestPolicy): PermissionRequest {
    if (active?.permission == permission) {
      // The open dialog already covers this request, including an explicit retry.
      return PermissionRequest {}
    }
    if (policy == RequestPolicy.ASK_ONCE) {
      history.start()
    }
    val prompt = Prompt(id = UUID.randomUUID().toString(), permission = permission)
    requests += Request(prompt, policy)
    refresh()
    return PermissionRequest {
      synchronized(this) {
        requests.removeAll { it.prompt == prompt }
        publish()
      }
    }
  }

  @Synchronized
  override fun refresh() {
    grants.forEach { (permission, state) -> state.value = platform.check(permission) }
    publish()
  }

  @Synchronized
  override fun claim(prompt: Prompt): Boolean {
    // A profile can disappear or another activity can launch the dialog after composition.
    refresh()
    if (next.value != prompt) {
      return false
    }
    active = prompt
    requests.removeAll { it.prompt.permission == prompt.permission }
    next.value = null
    return true
  }

  @Synchronized
  override fun launched(prompt: Prompt) {
    if (active == prompt && asked.add(prompt.permission)) {
      scope.launch {
        try {
          platform.recordPrompt(prompt.permission)
        } catch (_: IOException) {
          // Preserve the in-memory history even when a full disk prevents persistence.
        }
      }
    }
  }

  @Synchronized
  override fun finish(id: String) {
    if (active?.id == id) {
      active = null
    }
    // Android is authoritative, including after process recreation or a dismissed prompt.
    refresh()
  }

  /** Called under the queue lock. Never hold the lock across storage or UI work. */
  private fun publish() {
    requests.removeAll {
      val permission = it.prompt.permission
      state(permission).value.isGranted ||
        (it.policy == RequestPolicy.ASK_ONCE && permission in asked)
    }
    next.value =
      if (active == null) {
        requests.firstOrNull { historyLoaded || it.policy == RequestPolicy.USER_INITIATED }?.prompt
      } else {
        null
      }
  }

  private data class Request(val prompt: Prompt, val policy: RequestPolicy)
}
