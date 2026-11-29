package software.ralf.storymile.player

import androidx.datastore.core.IOException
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

/** Combines the profile default in user storage with custom speeds from the shows table. */
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class StoredPlaybackSpeedPreferences(
  @ForScope(UserScope::class) storage: Storage,
  private val database: ShowPlaybackSpeedDatabase,
  @ForScope(UserScope::class) coroutineScope: CoroutineScope,
) : PlaybackSpeedPreferences {
  private val preferences = storage.preferences("playback")
  private val selections = MutableStateFlow(Selections())
  override val state: StateFlow<PlaybackSpeedPreferences.State> = selections.mapStateFlow {
    PlaybackSpeedPreferences.State(
      defaultSpeed = (it.defaultTenths ?: 10) / 10f,
      showSpeeds = it.showSpeeds,
    )
  }

  init {
    coroutineScope.launch { syncDefault() }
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

  private suspend fun syncDefault() {
    var saved: Int? = null
    selections
      .map { it.defaultTenths }
      .distinctUntilChanged()
      .collectLatest { selected ->
        if (selected == null) {
          val restored =
            retryDefaultStorage("read") {
              preferences.data.first()[defaultSpeedKey]?.takeIf { it in PlaybackSpeed.tenths } ?: 10
            }
          saved = restored
          // An edit made before DataStore opens takes precedence over the restored value.
          selections.update { it.copy(defaultTenths = it.defaultTenths ?: restored) }
        } else if (selected != saved) {
          // A replacement can cancel a write after DataStore commits. Write the next choice
          // even if it matches the value we read before the interrupted write.
          saved = null
          retryDefaultStorage("save") { preferences.edit { it[defaultSpeedKey] = selected } }
          saved = selected
        }
      }
  }

  private suspend fun <T> retryDefaultStorage(action: String, operation: suspend () -> T): T {
    while (true) {
      try {
        return operation()
      } catch (exception: IOException) {
        logger.w(exception) { "Could not $action the default playback speed" }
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

  private companion object {
    val defaultSpeedKey = intPreferencesKey("default_speed_tenths")
  }

  /** Each batch has its own identity, even if a later edit repeats the same speed. */
  private class ShowEdits(val values: Map<String, Int?>)

  private data class Selections(
    val defaultTenths: Int? = null,
    val showSpeeds: Map<String, Float> = emptyMap(),
    val pending: ShowEdits? = null,
  )
}
