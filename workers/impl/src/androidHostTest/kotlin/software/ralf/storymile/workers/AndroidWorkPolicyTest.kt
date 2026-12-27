package software.ralf.storymile.workers

import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import assertk.assertThat
import assertk.assertions.isEqualTo
import java.util.UUID
import kotlin.test.Test
import software.ralf.storymile.workers.WorkRequest.Network

class AndroidWorkPolicyTest {
  @Test
  fun `expediting promotes waiting work once and never interrupts a running worker`() {
    val regular = AndroidWorkPolicy(Network.CONNECTED, expedited = false)
    val urgent = AndroidWorkPolicy(Network.CONNECTED, expedited = true)
    val waiting = WorkInfo(UUID.randomUUID(), WorkInfo.State.ENQUEUED, setOf(regular.networkTag))
    val expedited =
      WorkInfo(
        id = UUID.randomUUID(),
        state = WorkInfo.State.ENQUEUED,
        tags = setOf(urgent.networkTag, AndroidWorkPolicy.EXPEDITED),
      )
    val running = WorkInfo(UUID.randomUUID(), WorkInfo.State.RUNNING, setOf(regular.networkTag))

    assertThat(regular.forExistingWork(waiting)).isEqualTo(ExistingWorkPolicy.KEEP)
    assertThat(urgent.forExistingWork(waiting)).isEqualTo(ExistingWorkPolicy.REPLACE)
    assertThat(urgent.forExistingWork(expedited)).isEqualTo(ExistingWorkPolicy.KEEP)
    assertThat(urgent.forExistingWork(running)).isEqualTo(ExistingWorkPolicy.KEEP)
  }

  @Test
  fun `cold startup replaces running work only when network requirements changed`() {
    val wifi = AndroidWorkPolicy(Network.WIFI, expedited = false)
    val connected = AndroidWorkPolicy(Network.CONNECTED, expedited = false)
    val offline = AndroidWorkPolicy(Network.NONE, expedited = false)
    val restricted = WorkInfo(UUID.randomUUID(), WorkInfo.State.RUNNING, setOf(wifi.networkTag))
    val waiting = WorkInfo(UUID.randomUUID(), WorkInfo.State.ENQUEUED, setOf(connected.networkTag))

    assertThat(wifi.forExistingWork(restricted)).isEqualTo(ExistingWorkPolicy.KEEP)
    assertThat(connected.forExistingWork(restricted)).isEqualTo(ExistingWorkPolicy.REPLACE)
    assertThat(wifi.forExistingWork(waiting)).isEqualTo(ExistingWorkPolicy.REPLACE)
    assertThat(offline.forExistingWork(waiting)).isEqualTo(ExistingWorkPolicy.REPLACE)
  }
}
