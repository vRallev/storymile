package software.ralf.storymile.user

import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import software.ralf.storymile.logging.Logger.Companion.logger
import software.ralf.storymile.storage.Storage

@Inject
@SingleIn(UserScope::class)
class UserState(
  @StorageId storageId: String,
  @ForScope(UserScope::class) storage: Storage,
  @ForScope(UserScope::class) coroutineScope: CoroutineScope,
) {
  private val preferences = storage.preferences("account")
  private val changes = Channel<(LocalUser) -> LocalUser>(Channel.UNLIMITED)
  private val currentUser =
    MutableStateFlow(
      LocalUser(storageId = storageId, isGuest = true, subscriptionTier = SubscriptionTier.BASIC),
    )
  val user: StateFlow<User> = currentUser.asStateFlow()

  init {
    coroutineScope
      .launch {
        for (change in changes) {
          val current = currentUser.value
          val updated = change(current)
          if (updated != current) {
            save(updated)
          }
        }
      }
      .invokeOnCompletion { changes.cancel() }
  }

  internal suspend fun restore() {
    val saved = preferences.data.first()[userKey] ?: return
    val persisted =
      try {
        json.decodeFromString<PersistedUser>(saved)
      } catch (exception: SerializationException) {
        logger.w(exception) { "Could not decode the saved account state" }
        return
      }
    val isGuest = !persisted.signedIn
    val tier = SubscriptionTier.entries.firstOrNull { it.name == persisted.subscriptionTier }
    currentUser.value =
      currentUser.value.copy(
        isGuest = isGuest,
        subscriptionTier = if (isGuest) SubscriptionTier.BASIC else tier ?: SubscriptionTier.BASIC,
      )
  }

  internal fun setSignedIn(signedIn: Boolean) {
    changes.trySend { user ->
      if (signedIn) {
        user.copy(isGuest = false)
      } else {
        user.copy(isGuest = true, subscriptionTier = SubscriptionTier.BASIC)
      }
    }
  }

  internal fun setSubscriptionTier(tier: SubscriptionTier) {
    changes.trySend { user ->
      if (user.isGuest) user else user.copy(subscriptionTier = tier)
    }
  }

  private suspend fun save(user: LocalUser) {
    try {
      val persisted =
        PersistedUser(signedIn = !user.isGuest, subscriptionTier = user.subscriptionTier.name)
      preferences.edit { it[userKey] = json.encodeToString(persisted) }
      currentUser.value = user
    } catch (exception: IOException) {
      logger.w(exception) { "Could not save the account state" }
    }
  }

  private companion object {
    val userKey = stringPreferencesKey("user")
    val json = Json { ignoreUnknownKeys = true }
  }

  @BindingContainer
  @ContributesTo(UserScope::class)
  object Bindings {
    @Provides fun user(state: UserState): StateFlow<User> = state.user
  }
}
