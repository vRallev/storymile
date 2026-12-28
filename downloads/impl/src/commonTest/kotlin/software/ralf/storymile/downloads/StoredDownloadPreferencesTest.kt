package software.ralf.storymile.downloads

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.storage.testing.FakeStorage

class StoredDownloadPreferencesTest {
  private val dataStore = ProfilePreferences()
  private val network =
    object : DownloadNetwork {
      override val route = MutableStateFlow(DownloadPreferences.Network.OFFLINE)
    }

  @Test
  fun `Wi-Fi only defaults on and the saved selection survives route changes and restart`() =
    runTest {
      val preferences = open()
      runCurrent()
      assertThat(preferences.state.value.wifiOnly).isTrue()

      preferences.setWifiOnly(false)
      network.route.value = DownloadPreferences.Network.WIFI
      runCurrent()
      val restored = open()
      runCurrent()
      assertThat(restored.state.value.isLoaded).isTrue()
      assertThat(restored.state.value.wifiOnly).isFalse()
      assertThat(restored.state.value.canTransfer).isTrue()
      network.route.value = DownloadPreferences.Network.OFFLINE
      runCurrent()
      assertThat(restored.state.value.canTransfer).isFalse()
      assertThat(restored.state.value.wifiOnly).isFalse()
    }

  @Test
  fun `an early edit replaces a failed read and persists when storage recovers`() = runTest {
    dataStore.available = false
    val preferences = open()
    runCurrent()
    assertThat(preferences.state.value.hasError).isTrue()
    assertThat(preferences.state.value.isLoaded).isFalse()

    preferences.setWifiOnly(false)
    runCurrent()
    assertThat(preferences.state.value.wifiOnly).isFalse()
    assertThat(preferences.state.value.hasError).isTrue()
    dataStore.available = true
    advanceTimeBy(5.seconds)
    runCurrent()
    assertThat(preferences.state.value.hasError).isFalse()
    val restored = open()
    runCurrent()
    assertThat(restored.state.value.wifiOnly).isFalse()
  }

  @Test
  fun `queue opt-in survives restart without route detection`() = runTest {
    val desktop =
      object : DownloadNetwork {
        override val route = null
      }
    val preferences = open(desktop)
    runCurrent()
    assertThat(preferences.state.value.automaticQueue).isFalse()
    preferences.setAutomaticQueue(true)
    runCurrent()
    val restored = open(desktop)
    runCurrent()
    assertThat(restored.state.value.automaticQueue).isTrue()
    assertThat(restored.state.value.wifiOnly).isFalse()
    assertThat(restored.state.value.isSupported).isFalse()
  }

  @Test
  fun `changing queue downloads before startup keeps the saved network choice`() = runTest {
    val preferences = open()
    runCurrent()
    preferences.setWifiOnly(false)
    runCurrent()
    open().setAutomaticQueue(true)
    runCurrent()
    val restored = open()
    runCurrent()
    assertThat(restored.state.value.automaticQueue).isTrue()
    assertThat(restored.state.value.wifiOnly).isFalse()
  }

  private fun TestScope.open(
    network: DownloadNetwork = this@StoredDownloadPreferencesTest.network,
  ): DownloadPreferences =
    StoredDownloadPreferences(
      storage =
        object : Storage by FakeStorage() {
          override fun preferences(name: String): DataStore<Preferences> = dataStore
        },
      coroutineScope = backgroundScope,
      network = network,
    )

  private class ProfilePreferences : DataStore<Preferences> {
    private val stored = MutableStateFlow(emptyPreferences())
    var available = true
    override val data = stored.onStart { checkStorage() }

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
      checkStorage()
      stored.value = transform(stored.value)
      return stored.value
    }

    private fun checkStorage() {
      if (!available) {
        throw IOException("Storage unavailable")
      }
    }
  }
}
