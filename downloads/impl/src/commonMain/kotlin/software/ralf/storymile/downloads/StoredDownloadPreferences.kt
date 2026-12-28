package software.ralf.storymile.downloads

import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.SingleIn
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import software.ralf.storymile.downloads.DownloadPreferences.State
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.util.mapStateFlow

/** Keeps the active route and the profile's download choices together for scheduling. */
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class StoredDownloadPreferences(
  @ForScope(UserScope::class) storage: Storage,
  @ForScope(UserScope::class) coroutineScope: CoroutineScope,
  network: DownloadNetwork,
) : DownloadPreferences {
  private val route = network.route
  private val policy = MutableStateFlow(Policy())

  override val state: StateFlow<State> = policy.mapStateFlow { current ->
    State(
      wifiOnly = route != null && current.choices.wifiOnly != false,
      automaticQueue = current.choices.automaticQueue == true,
      isLoaded = current.choices.wifiOnly != null && current.choices.automaticQueue != null,
      isSupported = route != null,
      hasError = current.hasError,
      network = if (route == null) DownloadPreferences.Network.UNSUPPORTED else current.network,
    )
  }

  init {
    if (route != null) {
      coroutineScope.launch {
        route.collect { network -> policy.update { it.copy(network = network) } }
      }
    }
    // Desktop also stores the queue choice, even though route detection is unavailable.
    coroutineScope.launch { sync(storage) }
  }

  override fun setWifiOnly(enabled: Boolean) {
    if (route != null) {
      policy.update { it.copy(choices = it.choices.copy(wifiOnly = enabled)) }
    }
  }

  override fun setAutomaticQueue(enabled: Boolean) {
    policy.update { it.copy(choices = it.choices.copy(automaticQueue = enabled)) }
  }

  private suspend fun sync(storage: Storage) {
    val preferences = storage.preferences("downloads")
    val wifiKey = booleanPreferencesKey("wifi_only")
    val queueKey = booleanPreferencesKey("automatic_queue")
    val stored = retry { preferences.data.first() }
    val restored =
      Choices(wifiOnly = stored[wifiKey] ?: true, automaticQueue = stored[queueKey] ?: false)
    var saved: Choices? = restored
    // An early edit overrides only its own key. Never reset the other preference on startup.
    policy.update {
      it.copy(
        choices =
          Choices(
            wifiOnly = it.choices.wifiOnly ?: restored.wifiOnly,
            automaticQueue = it.choices.automaticQueue ?: restored.automaticQueue,
          ),
      )
    }

    policy
      .map { it.choices }
      .distinctUntilChanged()
      .collectLatest { choice ->
        if (choice != saved) {
          // A newer choice can cancel a write just after it commits. Always save its replacement.
          saved = null
          retry {
            preferences.edit {
              it[wifiKey] = checkNotNull(choice.wifiOnly)
              it[queueKey] = checkNotNull(choice.automaticQueue)
            }
          }
          saved = choice
        }
      }
  }

  private suspend fun <T> retry(operation: suspend () -> T): T {
    while (true) {
      try {
        val result = operation()
        policy.update { it.copy(hasError = false) }
        return result
      } catch (_: IOException) {
        policy.update { it.copy(hasError = true) }
        delay(5.seconds)
      }
    }
  }

  /** A null choice has not yet been read or edited. */
  private data class Choices(val wifiOnly: Boolean? = null, val automaticQueue: Boolean? = null)

  private data class Policy(
    val choices: Choices = Choices(),
    val hasError: Boolean = false,
    val network: DownloadPreferences.Network = DownloadPreferences.Network.OFFLINE,
  )
}
