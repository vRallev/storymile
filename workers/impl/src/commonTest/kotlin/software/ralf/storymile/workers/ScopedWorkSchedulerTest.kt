package software.ralf.storymile.workers

import assertk.assertThat
import assertk.assertions.containsExactly
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

class ScopedWorkSchedulerTest {
  private val key = WorkKey("refresh")
  private val request = WorkRequest(key)

  @Test
  fun `cancelling one key supersedes a failed submission without blocking other jobs`() = runTest {
    val backend = FakeBackend()
    val scheduler: WorkScheduler = ScopedWorkScheduler(null, backgroundScope, backend)
    backend.failOnce = true
    scheduler.schedule(request)
    testScheduler.runCurrent()
    scheduler.schedule(WorkRequest(WorkKey("index")))
    scheduler.cancel(key)
    testScheduler.advanceTimeBy(60_000)
    assertThat(backend.calls)
      .containsExactly("schedule app/refresh", "schedule app/index", "cancel app/refresh")
  }

  @Test
  fun `profile teardown retires pending work and ignores late requests`() = runTest {
    val backend = FakeBackend()
    val scheduler = ScopedWorkScheduler("12345", backgroundScope, backend)
    val work: WorkScheduler = scheduler
    work.schedule(request)
    testScheduler.runCurrent()
    scheduler.close()
    work.schedule(request)
    testScheduler.runCurrent()
    assertThat(backend.calls)
      .containsExactly("schedule user/12345/refresh", "cancel user/12345/refresh")
  }

  private class FakeBackend : WorkBackend {
    val calls = mutableListOf<String>()
    var failOnce = false

    override suspend fun schedule(id: WorkId, request: WorkRequest) {
      calls += "schedule ${id.name}"
      if (failOnce) {
        failOnce = false
        error("Platform unavailable")
      }
    }

    override suspend fun cancel(id: WorkId) {
      calls += "cancel ${id.name}"
    }
  }
}
