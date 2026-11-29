package software.ralf.storymile.storage

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import software.ralf.storymile.runtimemode.RuntimeMode
import software.ralf.storymile.runtimemode.RuntimeModeController

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, replaces = [DefaultStorage.Factory::class])
class RuntimeModeStorageFactory(
  private val real: DefaultStorage.Factory,
  private val controller: Lazy<RuntimeModeController>,
  @ForScope(AppScope::class) appCoroutineScope: CoroutineScope,
) : Storage.Factory {
  private val memory by lazy { InMemoryStorageFactory() }
  // Bootstrap reads the mode before app storage is selected. Both use this owner in Real mode.
  private val persistentCommon by lazy {
    real.create(namespace = "common", coroutineScope = appCoroutineScope, mustBePersistent = true)
  }

  override fun create(
    namespace: String,
    coroutineScope: CoroutineScope,
    mustBePersistent: Boolean,
  ): Storage {
    val persistent = mustBePersistent || controller.value.mode == RuntimeMode.Real
    if (namespace == "common" && persistent) {
      return persistentCommon
    }
    return factory(persistent)
      .create(
        namespace = namespace,
        coroutineScope = coroutineScope,
        mustBePersistent = mustBePersistent,
      )
  }

  override suspend fun delete(namespace: String) =
    factory(persistent = controller.value.mode == RuntimeMode.Real).delete(namespace)

  private fun factory(persistent: Boolean): Storage.Factory = if (persistent) real else memory
}
