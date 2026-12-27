package software.ralf.storymile.workers

import androidx.work.workDataOf
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test

class AndroidWorkerTest {
  @Test
  fun `persisted work distinguishes app and profile ownership for the same key`() {
    val key = WorkKey("refresh")
    val app = WorkId(key, storageId = null)
    val profile = WorkId(key, storageId = "01234")

    assertThat(AndroidWorker.workId(AndroidWorker.input(app))).isEqualTo(app)
    assertThat(AndroidWorker.workId(AndroidWorker.input(profile))).isEqualTo(profile)
  }

  @Test
  fun `missing input can never select the app or current user by default`() {
    assertThat(AndroidWorker.workId(workDataOf("key" to "refresh"))).isNull()
    assertThat(AndroidWorker.workId(workDataOf("owner" to "01234"))).isNull()
  }
}
