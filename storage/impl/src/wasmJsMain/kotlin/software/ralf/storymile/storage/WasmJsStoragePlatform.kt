package software.ralf.storymile.storage

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.core.okio.WebLocalStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.js.JsAny
import kotlin.js.JsException
import kotlin.js.Promise
import kotlin.js.asJsException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okio.Path

/** Stores preferences in browser local storage and files in origin-private storage. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class WasmJsStoragePlatform : StoragePlatform() {
  private val browser = createBrowserFileStorage(ROOT_DIRECTORY)

  internal override fun files(namespace: String, area: FileStorageArea): FileStorage =
    BrowserFiles(namespace = namespace, area = area.directoryName)

  internal override fun databasePath(namespace: String, name: String): String =
    "${databaseDirectory(namespace)}/$name.db"

  internal override suspend fun deleteNamespace(namespace: String) {
    accessBrowserStorage {
      browser
        .deleteNamespace(namespace = namespace, databaseDirectory = databaseDirectory(namespace))
        .await()
    }
    try {
      deleteBrowserPreferences(preferencesPrefix(namespace))
    } catch (exception: JsException) {
      throw IOException("Browser preferences are unavailable.", exception)
    }
  }

  internal override fun createPreferences(
    namespace: String,
    name: String,
    coroutineScope: CoroutineScope,
  ): DataStore<Preferences> =
    BrowserPreferencesDataStore(
      PreferenceDataStoreFactory.create(
        storage =
          WebLocalStorage(
            serializer = PreferencesSerializer,
            name = "${preferencesPrefix(namespace)}$name",
          ),
        scope = coroutineScope,
      ),
    )

  private fun databaseDirectory(namespace: String): String = "$ROOT_DIRECTORY/$namespace/databases"

  private fun preferencesPrefix(namespace: String): String =
    "storymile.storage/$namespace/preferences/"

  private suspend fun <T> accessBrowserStorage(block: suspend () -> T): T =
    try {
      block()
    } catch (exception: JsException) {
      throw IOException("Browser file storage is unavailable.", exception)
    }

  private suspend fun Promise<JsAny?>.await(onCancellation: (() -> Unit)? = null): JsAny? =
    try {
      awaitResult(onCancellation)
    } catch (exception: CancellationException) {
      // Finish browser work before the scope can release this namespace.
      withContext(NonCancellable) {
        try {
          awaitResult()
        } catch (_: Throwable) {
          // Preserve the original cancellation after browser cleanup.
        }
      }
      throw exception
    }

  private suspend fun Promise<JsAny?>.awaitResult(onCancellation: (() -> Unit)? = null): JsAny? =
    suspendCancellableCoroutine { continuation ->
      if (onCancellation != null) {
        continuation.invokeOnCancellation { onCancellation() }
      }
      val _ =
        then(
          onFulfilled = { value ->
            continuation.resume(value)
            null
          },
          onRejected = { error ->
            continuation.resumeWithException(
              IOException("Browser file storage is unavailable.", error.asJsException()),
            )
            null
          },
        )
    }

  private companion object {
    const val ROOT_DIRECTORY = "/storymile/storage"
  }

  /** OPFS keeps each encoded directory segment beneath the profile's storage area. */
  private inner class BrowserFiles(
    private val namespace: String,
    private val area: String,
    private val relativePath: String = "",
  ) : FileStorage {
    override val path: Path? = null

    override fun directory(name: String): FileStorage =
      BrowserFiles(namespace = namespace, area = area, relativePath = resolve(name))

    override suspend fun read(name: String): ByteArray? = accessBrowserStorage {
      val content =
        browser.readFile(namespace = namespace, area = area, name = resolve(name)).await()
          ?: return@accessBrowserStorage null
      ByteArray(browser.byteLength(content)) { index -> browser.readByte(content, index).toByte() }
    }

    override suspend fun write(name: String, content: ByteArray) {
      accessBrowserStorage {
        val bytes = browser.createBytes(content.size)
        for (index in content.indices) {
          browser.writeByte(content = bytes, index = index, value = content[index].toInt() and 0xff)
        }
        val write =
          browser.writeFile(
            namespace = namespace,
            area = area,
            name = resolve(name),
            content = bytes,
          )
        write.await { browser.cancel(write) }
      }
    }

    override suspend fun delete(name: String) {
      accessBrowserStorage {
        val delete = browser.deleteFile(namespace = namespace, area = area, name = resolve(name))
        delete.await { browser.cancel(delete) }
      }
    }

    override suspend fun deleteAll() {
      accessBrowserStorage {
        val delete = browser.deleteAllFiles(namespace = namespace, area = area, path = relativePath)
        delete.await { browser.cancel(delete) }
      }
    }

    override suspend fun availableBytes(): Long? = null

    override suspend fun names(): List<String> = unsupported()

    override suspend fun size(name: String): Long? = unsupported()

    override suspend fun read(name: String, offset: Long, maxBytes: Int): ByteArray? = unsupported()

    override suspend fun append(name: String, content: ByteArray) {
      unsupported()
    }

    override suspend fun move(source: String, target: String) {
      unsupported()
    }

    private fun resolve(name: String): String =
      if (relativePath.isEmpty()) name else "$relativePath/$name"

    private fun unsupported(): Nothing =
      throw UnsupportedOperationException("Browser storage supports only whole files.")
  }

  private class BrowserPreferencesDataStore(private val delegate: DataStore<Preferences>) :
    DataStore<Preferences> {
    override val data: Flow<Preferences> =
      delegate.data.catch { error ->
        if (error is JsException) {
          throw IOException("Browser preferences are unavailable.", error)
        }
        throw error
      }

    override suspend fun updateData(
      transform: suspend (Preferences) -> Preferences,
    ): Preferences =
      try {
        delegate.updateData(transform)
      } catch (exception: JsException) {
        throw IOException("Browser preferences are unavailable.", exception)
      }
  }
}

@JsFun(
  """(prefix) => {
    for (let index = localStorage.length - 1; index >= 0; index--) {
      const key = localStorage.key(index);
      if (key?.startsWith(prefix)) localStorage.removeItem(key);
    }
  }""",
)
private external fun deleteBrowserPreferences(prefix: String)
