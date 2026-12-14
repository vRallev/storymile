package software.ralf.storymile.player

import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.SingleIn
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import software.ralf.storymile.database.ShowPlaybackSpeedDatabase
import software.ralf.storymile.logging.Logger.Companion.logger
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.util.mapStateFlow

/** Combines profile preferences in user storage with custom speeds from the shows table. */
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class StoredPlaybackPreferences(
  @ForScope(UserScope::class) storage: Storage,
  private val database: ShowPlaybackSpeedDatabase,
  @ForScope(UserScope::class) coroutineScope: CoroutineScope,
) : PlaybackPreferences {
  private val preferences = storage.preferences("playback")
  private val selections = MutableStateFlow(Selections())
  override val state: StateFlow<PlaybackPreferences.State> = selections.mapStateFlow {
    PlaybackPreferences.State(
      defaultSpeed = (it.defaultTenths ?: 10) / 10f,
      showSpeeds = it.showSpeeds,
      adjustTimesForSpeed = it.adjustTimesForSpeed ?: false,
      skipIntervalSeconds =
        it.skipIntervalSeconds ?: PlaybackPreferences.DEFAULT_SKIP_INTERVAL_SECONDS,
      rewindOnResumeSeconds =
        it.rewindOnResumeSeconds ?: PlaybackPreferences.DEFAULT_REWIND_ON_RESUME_SECONDS,
      isRewindOnResumeReady = it.rewindOnResumeSeconds != null || it.storageUnavailable,
    )
  }

  init {
    // Keep retries independent so editing one setting cannot cancel a pending save for another.
    coroutineScope.launch {
      syncPreference(
        key = intPreferencesKey("default_speed_tenths"),
        supported = PlaybackSpeed.tenths,
        fallback = 10,
        selection = { it.defaultTenths },
        restore = { current, value -> current.copy(defaultTenths = value) },
      )
    }
    coroutineScope.launch {
      syncPreference(
        key = booleanPreferencesKey("adjust_times_for_speed"),
        fallback = false,
        selection = { it.adjustTimesForSpeed },
        restore = { current, value -> current.copy(adjustTimesForSpeed = value) },
      )
    }
    coroutineScope.launch {
      syncPreference(
        key = intPreferencesKey("skip_interval_seconds"),
        supported = PlaybackPreferences.skipIntervalsInSeconds,
        fallback = PlaybackPreferences.DEFAULT_SKIP_INTERVAL_SECONDS,
        selection = { it.skipIntervalSeconds },
        restore = { current, value -> current.copy(skipIntervalSeconds = value) },
      )
    }
    coroutineScope.launch {
      syncPreference(
        key = intPreferencesKey("rewind_on_resume_seconds"),
        supported = PlaybackPreferences.rewindOnResumeOptionsInSeconds,
        fallback = PlaybackPreferences.DEFAULT_REWIND_ON_RESUME_SECONDS,
        selection = { it.rewindOnResumeSeconds },
        restore = { current, value -> current.copy(rewindOnResumeSeconds = value) },
      )
    }
    coroutineScope.launch { syncShows() }
  }

  override fun setDefaultSpeed(speed: Float) {
    if (speed.isFinite()) {
      selections.update { it.copy(defaultTenths = PlaybackSpeed.toTenths(speed)) }
    }
  }

  override fun setShowSpeed(feedUrl: String, speed: Float?) {
    if (speed != null && !speed.isFinite()) {
      return
    }
    val tenths = speed?.let { PlaybackSpeed.toTenths(it) }
    selections.update {
      // Publish the edit before Room completes so another button press sees the new speed.
      it.copy(
        showSpeeds =
          if (tenths == null) it.showSpeeds - feedUrl
          else it.showSpeeds + (feedUrl to tenths / 10f),
        pending = ShowEdits(it.pending?.values.orEmpty() + (feedUrl to tenths)),
      )
    }
  }

  override fun setAdjustTimesForSpeed(enabled: Boolean) {
    selections.update { it.copy(adjustTimesForSpeed = enabled) }
  }

  override fun setSkipIntervalSeconds(seconds: Int) {
    if (seconds in PlaybackPreferences.skipIntervalsInSeconds) {
      selections.update { it.copy(skipIntervalSeconds = seconds) }
    }
  }

  override fun setRewindOnResumeSeconds(seconds: Int) {
    if (seconds in PlaybackPreferences.rewindOnResumeOptionsInSeconds) {
      selections.update { it.copy(rewindOnResumeSeconds = seconds) }
    }
  }

  /** A null selection means the profile has not loaded and no edit has replaced it yet. */
  private suspend fun <T : Any> syncPreference(
    key: Preferences.Key<T>,
    supported: Iterable<T>? = null,
    fallback: T,
    selection: (Selections) -> T?,
    restore: (Selections, T) -> Selections,
  ) {
    var saved: T? = null
    selections
      .map { selection(it) }
      .distinctUntilChanged()
      .collectLatest { selected ->
        if (selected == null) {
          val restored =
            retryStorage("read") {
              preferences.data.first()[key]?.takeIf { supported == null || it in supported }
                ?: fallback
            }
          saved = restored
          // An edit made before DataStore opens takes precedence over the restored value.
          selections.update { if (selection(it) == null) restore(it, restored) else it }
        } else if (selected != saved) {
          // A replacement can cancel a write after DataStore commits. Write the next choice
          // even if it matches the value we read before the interrupted write.
          saved = null
          retryStorage("save") { preferences.edit { it[key] = selected } }
          saved = selected
        }
      }
  }

  private suspend fun <T> retryStorage(action: String, operation: suspend () -> T): T {
    while (true) {
      try {
        return operation()
      } catch (exception: IOException) {
        // Let playback start with defaults while the profile store is unavailable.
        selections.update { it.copy(storageUnavailable = true) }
        logger.w(exception) { "Could not $action playback preferences" }
        delay(5.seconds)
      }
    }
  }

  private suspend fun syncShows() {
    selections
      .map { it.pending }
      .distinctUntilChanged()
      .collectLatest { pending ->
        if (pending == null) {
          observeShows()
        } else {
          // Each replacement contains every unfinished edit, including explicit clears.
          for ((feedUrl, tenths) in pending.values) {
            try {
              database.setShowSpeed(feedUrl = feedUrl, speedTenths = tenths)
            } catch (exception: CancellationException) {
              throw exception
            } catch (exception: Exception) {
              logger.w(exception) { "Could not save the show's playback speed" }
            }
          }
          // Start a fresh query after the writes. It also restores the stored rate if a write
          // failed.
          selections.update { if (it.pending === pending) it.copy(pending = null) else it }
        }
      }
  }

  private suspend fun observeShows() {
    database.showSpeeds
      .retryWhen { cause, _ ->
        if (cause !is Exception || cause is CancellationException) {
          throw cause
        }
        logger.w(cause) { "Could not read show playback speeds" }
        delay(5.seconds)
        true
      }
      .collect { stored ->
        val speeds =
          stored
            .filterValues { it in PlaybackSpeed.tenths }
            .mapValues { (_, tenths) -> tenths / 10f }
        // An invalidation already in flight must yield to a newer slider or switch edit.
        selections.update { if (it.pending == null) it.copy(showSpeeds = speeds) else it }
      }
  }

  /** Each batch has its own identity, even if a later edit repeats the same speed. */
  private class ShowEdits(val values: Map<String, Int?>)

  private data class Selections(
    val storageUnavailable: Boolean = false,
    val defaultTenths: Int? = null,
    val adjustTimesForSpeed: Boolean? = null,
    val skipIntervalSeconds: Int? = null,
    val rewindOnResumeSeconds: Int? = null,
    val showSpeeds: Map<String, Float> = emptyMap(),
    val pending: ShowEdits? = null,
  )
}
