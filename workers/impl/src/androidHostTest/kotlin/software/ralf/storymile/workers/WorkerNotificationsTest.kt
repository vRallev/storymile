package software.ralf.storymile.workers

import assertk.assertThat
import assertk.assertions.containsExactly
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.permissions.PermissionState

class WorkerNotificationsTest {
  @Test
  fun `a grant republishes unchanged progress and stopping dismisses the ordinary notification`() =
    runTest {
      val grants = MutableStateFlow(PermissionState.NOT_GRANTED)
      val posts = mutableListOf<Int>()
      val dismissed = mutableListOf<Int>()
      val job = launch {
        WorkerNotifications.publish(
          updates = MutableStateFlow(lazy { 42 }),
          grants = grants,
          promote = { false },
          show = { posts += it },
          dismiss = { dismissed += it },
        )
      }
      runCurrent()
      // The notifications service suppresses the first post. No new bytes arrive after the grant.
      grants.value = PermissionState.GRANTED
      advanceTimeBy(1.seconds)
      runCurrent()
      job.cancelAndJoin()

      assertThat(posts).containsExactly(42, 42)
      assertThat(dismissed).containsExactly(42)
    }

  @Test
  fun `bursts coalesce and later promotion transfers cleanup to WorkManager`() = runTest {
    val prepared = mutableListOf<Int>()
    fun update(number: Int) = lazy {
      prepared.add(number)
      number
    }
    val progress = MutableStateFlow(update(1))
    val attempts = mutableListOf<Int>()
    val posts = mutableListOf<Int>()
    val job = launch {
      WorkerNotifications.publish(
        updates = progress,
        grants = MutableStateFlow(PermissionState.GRANTED),
        promote = {
          attempts += it
          it > 1
        },
        show = { posts += it },
        dismiss = { error("WorkManager owns the foreground notification") },
      )
    }
    runCurrent()
    progress.value = update(2)
    runCurrent()
    progress.value = update(3)
    runCurrent()
    assertThat(attempts).containsExactly(1)

    advanceTimeBy(1.seconds)
    runCurrent()
    progress.value = update(4)
    advanceTimeBy(1.seconds)
    runCurrent()
    job.cancelAndJoin()

    assertThat(prepared).containsExactly(1, 3, 4)
    assertThat(attempts).containsExactly(1, 3)
    assertThat(posts).containsExactly(1, 4)
  }
}
