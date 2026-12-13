package software.ralf.storymile.user

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.buildTestScope
import software.ralf.app.platform.scope.coroutine.coroutineScope
import software.ralf.app.platform.scope.coroutine.destroyAndWait
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.storage.testing.FakeStorage

class UserSessionImplTest {
  @Test
  fun `plus survives reopening until the user signs out`() = runTest {
    val preferences = InMemoryPreferences()
    val storage =
      object : Storage by FakeStorage() {
        override fun preferences(name: String): DataStore<Preferences> = preferences
      }
    val originalScope = Scope.buildTestScope(this, name = "original-user")
    val original: UserSession =
      UserSessionImpl(
          storageId = "12345",
          storage = storage,
          coroutineScope = originalScope.coroutineScope(),
        )
        .apply { initialize(scope = originalScope, restoreAccount = false) }

    original.setSubscriptionTier(SubscriptionTier.PLUS)
    original.setSignedIn(signedIn = true)
    runCurrent()

    val signedIn = original.user.value
    assertThat(signedIn.isGuest).isFalse()
    assertThat(signedIn.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)

    original.setSubscriptionTier(SubscriptionTier.PLUS)
    runCurrent()

    assertThat(original.user.value.subscriptionTier).isEqualTo(SubscriptionTier.PLUS)
    assertThat(signedIn.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)
    originalScope.destroyAndWait()

    val reopenedScope = Scope.buildTestScope(this, name = "reopened-user")
    val reopened: UserSession =
      UserSessionImpl(
          storageId = "12345",
          storage = storage,
          coroutineScope = reopenedScope.coroutineScope(),
        )
        .apply { initialize(scope = reopenedScope, restoreAccount = true) }

    assertThat(reopened.user.value.isGuest).isFalse()
    assertThat(reopened.user.value.subscriptionTier).isEqualTo(SubscriptionTier.PLUS)

    reopened.setSignedIn(signedIn = false)
    runCurrent()

    assertThat(reopened.user.value.isGuest).isTrue()
    assertThat(reopened.user.value.subscriptionTier).isEqualTo(SubscriptionTier.BASIC)
  }

  private class InMemoryPreferences : DataStore<Preferences> {
    override val data: StateFlow<Preferences>
      field = MutableStateFlow(emptyPreferences())

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
      data.value = transform(data.value)
      return data.value
    }
  }
}
