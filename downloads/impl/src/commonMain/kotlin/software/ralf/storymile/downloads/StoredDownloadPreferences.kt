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

/** Keeps the active route and the profile's last Wi-Fi choice together for scheduling. */
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class StoredDownloadPreferences(
  @ForScope(UserScope::class) storage: Storage,
  @ForScope(UserScope::class) coroutineScope: CoroutineScope,
  network: DownloadNetwork,
) : DownloadPreferences {
  override val state: StateFlow<State>
    field = MutableStateFlow(State())

  init {
    val wifi = network.wifi
    if (wifi == null) {
      state.value = State(wifiOnly = false, isLoaded = true, isSupported = false)
    } else {
      coroutineScope.launch {
        wifi.collect { available -> state.update { it.copy(wifiAvailable = available) } }
      }
      coroutineScope.launch { sync(storage) }
    }
  }

  override fun setWifiOnly(enabled: Boolean) {
    if (state.value.isSupported) {
      state.update { it.copy(wifiOnly = enabled, isLoaded = true) }
    }
  }

  private suspend fun sync(storage: Storage) {
    val preferences = storage.preferences("downloads")
    val key = booleanPreferencesKey("wifi_only")
    var saved: Boolean? = null
    state
      .map { if (it.isLoaded) it.wifiOnly else null }
      .distinctUntilChanged()
      .collectLatest { choice ->
        if (choice == null) {
          val restored = retry { preferences.data.first()[key] ?: true }
          saved = restored
          // An edit made before storage opens wins over the previous session's choice.
          state.update { if (it.isLoaded) it else it.copy(wifiOnly = restored, isLoaded = true) }
        } else if (choice != saved) {
          // A newer choice can cancel a write just after it commits. Always save its replacement.
          saved = null
          retry { preferences.edit { it[key] = choice } }
          saved = choice
        }
      }
  }

  private suspend fun <T> retry(operation: suspend () -> T): T {
    while (true) {
      try {
        val result = operation()
        state.update { it.copy(hasError = false) }
        return result
      } catch (_: IOException) {
        state.update { it.copy(hasError = true) }
        delay(5.seconds)
      }
    }
  }
}
