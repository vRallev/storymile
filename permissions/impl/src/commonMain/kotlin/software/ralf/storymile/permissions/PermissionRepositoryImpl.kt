package software.ralf.storymile.permissions

import androidx.datastore.core.IOException
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.internal.SynchronizedObject
import kotlinx.coroutines.internal.synchronized
import kotlinx.coroutines.launch
import software.ralf.storymile.permissions.PermissionDialogs.Prompt

/** Shares a single queue between background callers and the permission presenter. */
@OptIn(InternalCoroutinesApi::class)
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<PermissionRepository>())
@ContributesBinding(AppScope::class, binding = binding<PermissionDialogs>())
class PermissionRepositoryImpl(
  private val platform: PermissionPlatform,
  @ForScope(AppScope::class) private val scope: CoroutineScope,
) : PermissionRepository, PermissionDialogs {
  private val lock = SynchronizedObject()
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
      synchronized(lock) {
        asked.addAll(previous)
        historyLoaded = true
        publish()
      }
    }

  override val next: StateFlow<Prompt?>
    field = MutableStateFlow(null)

  override fun state(permission: Permission): StateFlow<PermissionState> =
    grants.getValue(permission)

  override fun request(permission: Permission, policy: RequestPolicy): PermissionRequest =
    synchronized(lock) {
      refreshGrants()
      if (state(permission).value.isGranted || active?.permission == permission) {
        // An open dialog already covers this caller, including an explicit retry.
        return@synchronized PermissionRequest {}
      }
      if (policy == RequestPolicy.ASK_ONCE) {
        history.start()
      }
      val prompt = Prompt(id = Uuid.random().toString(), permission = permission)
      requests += Request(prompt, policy)
      publish()
      PermissionRequest {
        synchronized(lock) {
          requests.removeAll { it.prompt == prompt }
          publish()
        }
      }
    }

  override fun refresh() {
    synchronized(lock) { refreshGrants() }
  }

  override fun claim(prompt: Prompt): Boolean =
    synchronized(lock) {
      // A profile can disappear or another host can launch the dialog after composition.
      refreshGrants()
      if (next.value != prompt) {
        return@synchronized false
      }
      active = prompt
      requests.removeAll { it.prompt.permission == prompt.permission }
      next.value = null
      true
    }

  override fun launched(prompt: Prompt) {
    val record = synchronized(lock) { active == prompt && asked.add(prompt.permission) }
    if (record) {
      scope.launch {
        try {
          platform.recordPrompt(prompt.permission)
        } catch (_: IOException) {
          // Preserve the in-memory history even when a full disk prevents persistence.
        }
      }
    }
  }

  override fun finish(id: String) {
    synchronized(lock) {
      if (active?.id == id) {
        active = null
      }
      // The system is authoritative, including after recreation or a dismissed prompt.
      refreshGrants()
    }
  }

  private fun refreshGrants() {
    grants.forEach { (permission, state) -> state.value = platform.check(permission) }
    publish()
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
