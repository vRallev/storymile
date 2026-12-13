package software.ralf.storymile.database

import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import kotlin.js.JsAny
import kotlin.js.Promise
import kotlin.test.Test
import kotlinx.coroutines.await
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class BrowserDatabasePersistenceTest {
  @Test
  fun `browser databases persist and can be removed independently by profile`() = runTest {
    val retired = "user-49361"
    val active = "user-49362"
    val retiredPath = "/storymile/storage/$retired/databases/706f646361737473.db"
    val activePath = "/storymile/storage/$active/databases/706f646361737473.db"
    val retiredPodcast = DatabaseFixture.podcast()
    val activePodcast = retiredPodcast.copy(title = "Active profile podcast")

    try {
      DatabaseFixture(activePath).use { activeDatabase ->
        activeDatabase.insert(activePodcast)
        DatabaseFixture(retiredPath).use { database -> database.insert(retiredPodcast) }
        DatabaseFixture(retiredPath).use { database ->
          assertThat(database.podcasts.first()).isEqualTo(listOf(retiredPodcast))
        }

        removeProfileDirectory(retired).await()

        DatabaseFixture(retiredPath).use { database ->
          assertThat(database.podcasts.first()).isEmpty()
        }
        assertThat(activeDatabase.podcasts.first()).isEqualTo(listOf(activePodcast))
      }
      DatabaseFixture().use { database -> assertThat(database.podcasts.first()).isEmpty() }
    } finally {
      removeProfileDirectory(retired).await()
      removeProfileDirectory(active).await()
    }
  }
}

@JsFun(
  """async (namespace) => {
    try {
      const root = await navigator.storage.getDirectory();
      const storymile = await root.getDirectoryHandle("storymile");
      const storage = await storymile.getDirectoryHandle("storage");
      await storage.removeEntry(namespace, { recursive: true });
    } catch (error) {
      if (error.name !== "NotFoundError") throw error;
    }
    return null;
  }""",
)
private external fun removeProfileDirectory(namespace: String): Promise<JsAny?>
