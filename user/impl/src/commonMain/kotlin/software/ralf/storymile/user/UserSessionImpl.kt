package software.ralf.storymile.user

import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import software.ralf.app.platform.scope.Scope
import software.ralf.storymile.logging.Logger.Companion.logger
import software.ralf.storymile.storage.Storage

@Inject
@SingleIn(UserScope::class)
@ContributesBinding(UserScope::class)
class UserSessionImpl(
  @StorageId override val storageId: String,
  @ForScope(UserScope::class) storage: Storage,
  @ForScope(UserScope::class) coroutineScope: CoroutineScope,
) : UserSession {
  private val preferences = storage.preferences("account")
  private val changes = Channel<(LocalUser) -> LocalUser>(Channel.UNLIMITED)
  private var scopeOrNull: Scope? = null

  override val scope: Scope
    get() = checkNotNull(scopeOrNull) { "The user session has not been initialized." }

  override val user: StateFlow<User>
    field = MutableStateFlow(LocalUser(isGuest = true, subscriptionTier = SubscriptionTier.BASIC))

  init {
    coroutineScope
      .launch {
        for (change in changes) {
          val current = user.value
          val updated = change(current)
          if (updated != current) {
            save(updated)
          }
        }
      }
      .invokeOnCompletion { changes.cancel() }
  }

  /** Binds the new scope and restores account state when reopening a saved profile. */
  internal suspend fun initialize(scope: Scope, restoreAccount: Boolean) {
    check(scopeOrNull == null) { "The user session is already initialized." }
    scopeOrNull = scope
    if (restoreAccount) {
      restore()
    }
  }

  override fun setSignedIn(signedIn: Boolean) {
    changes.trySend { user ->
      if (signedIn) {
        user.copy(isGuest = false)
      } else {
        user.copy(isGuest = true, subscriptionTier = SubscriptionTier.BASIC)
      }
    }
  }

  override fun setSubscriptionTier(tier: SubscriptionTier) {
    changes.trySend { user ->
      if (user.isGuest) user else user.copy(subscriptionTier = tier)
    }
  }

  private suspend fun restore() {
    val saved = preferences.data.first()[userKey] ?: return
    val persisted =
      try {
        json.decodeFromString<PersistedUser>(saved)
      } catch (exception: SerializationException) {
        logger.w(exception) { "Could not decode the saved account state" }
        return
      }
    val isGuest = !persisted.signedIn
    user.value =
      LocalUser(
        isGuest = isGuest,
        subscriptionTier = if (isGuest) SubscriptionTier.BASIC else persisted.subscriptionTier,
      )
  }

  private suspend fun save(updated: LocalUser) {
    try {
      val persisted =
        PersistedUser(signedIn = !updated.isGuest, subscriptionTier = updated.subscriptionTier)
      preferences.edit { it[userKey] = json.encodeToString(persisted) }
      user.value = updated
    } catch (exception: IOException) {
      logger.w(exception) { "Could not save the account state" }
    }
  }

  private companion object {
    val userKey = stringPreferencesKey("user")
    val json = Json {
      ignoreUnknownKeys = true
      coerceInputValues = true
      encodeDefaults = true
    }
  }
}
