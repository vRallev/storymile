package software.ralf.storymile.player

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.database.ShowPlaybackSpeedDatabase
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.storage.testing.FakeStorage

class StoredPlaybackPreferencesTest {
  private val preferences = InMemoryPreferences()
  private val database = TestShowDatabase()

  @Test
  fun `adjusting times for speed is opt-in and survives reopening`() = runTest {
    val initial = open()
    runCurrent()
    assertThat(initial.state.value.adjustTimesForSpeed).isFalse()

    initial.setAdjustTimesForSpeed(true)
    assertThat(initial.state.value.adjustTimesForSpeed).isTrue()
    runCurrent()
    val reopened = open()
    runCurrent()
    assertThat(reopened.state.value.adjustTimesForSpeed).isTrue()

    reopened.setAdjustTimesForSpeed(false)
    runCurrent()
    val disabled = open()
    runCurrent()
    assertThat(disabled.state.value.adjustTimesForSpeed).isFalse()
  }

  @Test
  fun `early skip and rewind choices survive reopening without replacing saved speeds`() = runTest {
    preferences.stored.value =
      preferencesOf(
        intPreferencesKey("default_speed_tenths") to 13,
        intPreferencesKey("skip_interval_seconds") to 30,
        intPreferencesKey("rewind_on_resume_seconds") to 5,
      )
    database.showSpeeds.value = mapOf("news" to 18)
    val editing = open()
    editing.setSkipIntervalSeconds(60)
    editing.setSkipIntervalSeconds(20)
    editing.setRewindOnResumeSeconds(25)
    editing.setRewindOnResumeSeconds(60)
    assertThat(editing.state.value.skipIntervalSeconds).isEqualTo(60)
    assertThat(editing.state.value.rewindOnResumeSeconds).isEqualTo(25)
    runCurrent()

    val reopened = open()
    runCurrent()
    assertThat(reopened.state.value)
      .isEqualTo(
        PlaybackPreferences.State(
          defaultSpeed = 1.3f,
          showSpeeds = mapOf("news" to 1.8f),
          skipIntervalSeconds = 60,
          rewindOnResumeSeconds = 25,
        ),
      )
  }

  @Test
  fun `unsupported skip and rewind intervals fall back to their defaults`() = runTest {
    preferences.stored.value =
      preferencesOf(
        intPreferencesKey("skip_interval_seconds") to 20,
        intPreferencesKey("rewind_on_resume_seconds") to 12,
      )
    val restored = open()
    runCurrent()
    assertThat(restored.state.value.skipIntervalSeconds).isEqualTo(15)
    assertThat(restored.state.value.rewindOnResumeSeconds).isEqualTo(0)
  }

  @Test
  fun `a failed initial read lets playback start while the rewind setting retries`() = runTest {
    preferences.stored.value = preferencesOf(intPreferencesKey("rewind_on_resume_seconds") to 20)
    preferences.available = false
    val restored = open()
    assertThat(restored.state.value.isRewindOnResumeReady).isFalse()
    runCurrent()
    assertThat(restored.state.value.isRewindOnResumeReady).isTrue()
    assertThat(restored.state.value.rewindOnResumeSeconds).isEqualTo(0)

    preferences.available = true
    advanceTimeBy(5.seconds)
    runCurrent()
    assertThat(restored.state.value.rewindOnResumeSeconds).isEqualTo(20)
  }

  @Test
  fun `early edits survive reopening and keep unrelated show speeds`() = runTest {
    database.showSpeeds.value = mapOf("news" to 15, "music" to 12, "stories" to 20)
    val editing = open()
    editing.setDefaultSpeed(0.5f)
    editing.setShowSpeed(feedUrl = "news", speed = null)
    editing.setShowSpeed(feedUrl = "music", speed = 1f)
    editing.setShowSpeed(feedUrl = "music", speed = 1.74f)
    editing.setShowSpeed(feedUrl = "music", speed = Float.NaN)
    assertThat(editing.state.value.showSpeeds).isEqualTo(mapOf("music" to 1.7f))
    runCurrent()

    val reopened = open()
    runCurrent()
    assertThat(reopened.state.value)
      .isEqualTo(
        PlaybackPreferences.State(
          defaultSpeed = 0.5f,
          showSpeeds = mapOf("music" to 1.7f, "stories" to 2f),
        ),
      )
    assertThat(database.showSpeeds.value).isEqualTo(mapOf("music" to 17, "stories" to 20))
    assertThat(preferences.stored.value.asMap().mapKeys { it.key.name })
      .isEqualTo(mapOf("default_speed_tenths" to 5))
  }

  @Test
  fun `profile speed is restored and saved after transient storage failures`() = runTest {
    val speedKey = intPreferencesKey("default_speed_tenths")
    preferences.stored.value = preferencesOf(speedKey to 15)
    preferences.failNextRead = true
    val speeds = open()
    runCurrent()
    advanceTimeBy(5.seconds)
    runCurrent()
    assertThat(speeds.state.value.defaultSpeed).isEqualTo(1.5f)

    preferences.failNextWrite = true
    speeds.setDefaultSpeed(1.3f)
    runCurrent()
    assertThat(speeds.state.value.defaultSpeed).isEqualTo(1.3f)
    assertThat(preferences.stored.value[speedKey]).isEqualTo(15)
    advanceTimeBy(5.seconds)
    runCurrent()
    assertThat(preferences.stored.value[speedKey]).isEqualTo(13)
  }

  @Test
  fun `a newer default speed supersedes a pending retry`() = runTest {
    val speedKey = intPreferencesKey("default_speed_tenths")
    val speeds = open()
    runCurrent()
    preferences.failNextWrite = true
    speeds.setDefaultSpeed(1.4f)
    runCurrent()
    speeds.setDefaultSpeed(0.7f)
    runCurrent()
    assertThat(preferences.stored.value[speedKey]).isEqualTo(7)
    advanceTimeBy(5.seconds)
    runCurrent()
    assertThat(preferences.stored.value[speedKey]).isEqualTo(7)
  }

  @Test
  fun `pending slider and switch edits take precedence until the database catches up`() = runTest {
    val speeds = open()
    runCurrent()
    database.showSpeeds.value = mapOf("show" to 9)
    runCurrent()
    assertThat(speeds.state.value.showSpeeds).isEqualTo(mapOf("show" to 0.9f))

    database.allowWrite = CompletableDeferred()
    speeds.setShowSpeed(feedUrl = "show", speed = 1.4f)
    runCurrent()
    database.showSpeeds.value = mapOf("show" to 8, "other" to 16)
    runCurrent()
    assertThat(speeds.state.value.showSpeeds["show"]).isEqualTo(1.4f)

    speeds.setShowSpeed(feedUrl = "show", speed = null)
    assertThat(speeds.state.value.showSpeeds["show"]).isEqualTo(null)
    database.allowWrite.complete(Unit)
    runCurrent()
    assertThat(speeds.state.value.showSpeeds).isEqualTo(mapOf("other" to 1.6f))
    assertThat(database.showSpeeds.value).isEqualTo(mapOf("other" to 16))
  }

  private fun TestScope.open(): PlaybackPreferences =
    StoredPlaybackPreferences(
      storage =
        object : Storage by FakeStorage() {
          override fun preferences(name: String): DataStore<Preferences> = preferences
        },
      database = database,
      coroutineScope = backgroundScope,
    )

  private class TestShowDatabase : ShowPlaybackSpeedDatabase {
    override val showSpeeds = MutableStateFlow<Map<String, Int>>(emptyMap())
    var allowWrite = CompletableDeferred(Unit)

    override suspend fun setShowSpeed(feedUrl: String, speedTenths: Int?) {
      allowWrite.await()
      showSpeeds.update { if (speedTenths == null) it - feedUrl else it + (feedUrl to speedTenths) }
    }
  }

  private class InMemoryPreferences : DataStore<Preferences> {
    val stored = MutableStateFlow(emptyPreferences())
    var available = true
    var failNextRead = false
    var failNextWrite = false
    override val data = stored.onStart {
      if (!available || failNextRead) {
        failNextRead = false
        throw IOException("Read unavailable")
      }
    }

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
      if (failNextWrite) {
        failNextWrite = false
        throw IOException("Write unavailable")
      }
      stored.value = transform(stored.value)
      return stored.value
    }
  }
}
