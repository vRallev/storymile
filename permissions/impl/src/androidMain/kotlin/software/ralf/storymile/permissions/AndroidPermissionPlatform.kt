package software.ralf.storymile.permissions

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import kotlinx.coroutines.flow.first
import software.ralf.storymile.storage.Storage

/** Runtime grants and automatic prompt history belong to the installation, across user scopes. */
@ContributesBinding(AppScope::class)
class AndroidPermissionPlatform(
  private val application: Application,
  @ForScope(AppScope::class) private val storage: Storage,
) : PermissionPlatform {
  private val history by lazy { storage.preferences("permissions") }

  override fun check(permission: Permission): PermissionState {
    val name = permission.manifestName ?: return PermissionState.NOT_REQUIRED
    return if (application.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED) {
      PermissionState.GRANTED
    } else {
      PermissionState.NOT_GRANTED
    }
  }

  override suspend fun previouslyAsked(): Set<Permission> {
    val preferences = history.data.first()
    return Permission.entries.filterTo(mutableSetOf()) { preferences[askedKey(it)] == true }
  }

  override suspend fun recordPrompt(permission: Permission) {
    history.edit { it[askedKey(permission)] = true }
  }

  private fun askedKey(permission: Permission) = booleanPreferencesKey("asked_${permission.name}")
}

/** Keep Android strings out of the feature-facing API. */
internal val Permission.manifestName: String?
  get() =
    when (this) {
      Permission.NOTIFICATIONS ->
        if (Build.VERSION.SDK_INT >= 33) {
          Manifest.permission.POST_NOTIFICATIONS
        } else {
          null
        }
    }
