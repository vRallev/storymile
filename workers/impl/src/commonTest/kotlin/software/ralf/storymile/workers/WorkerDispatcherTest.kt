package software.ralf.storymile.workers

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.scope.RootScopeProvider
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.buildTestScope
import software.ralf.app.platform.scope.di.metro.addMetroDependencyGraph
import software.ralf.storymile.user.SubscriptionTier
import software.ralf.storymile.user.User
import software.ralf.storymile.user.UserManager
import software.ralf.storymile.user.UserSession

class WorkerDispatcherTest {
  private val key = WorkKey("refresh")

  @Test
  fun `the same key resolves in the correct graph and retired work is ignored`() = runTest {
    var calls = 0
    val fixture =
      Fixture(this) {
        calls++
        Worker.Result.RETRY
      }
    val dispatcher = fixture.workerDispatcher
    assertThat(dispatcher.run(WorkId(key, null))).isEqualTo(Worker.Result.SUCCESS)
    assertThat(dispatcher.run(WorkId(key, "12345"))).isEqualTo(Worker.Result.RETRY)
    assertThat(dispatcher.run(WorkId(key, "56789"))).isEqualTo(Worker.Result.SUCCESS)
    assertThat(calls).isEqualTo(1)
    assertThat(dispatcher.run(WorkId(WorkKey("removed"), "12345"))).isEqualTo(Worker.Result.FAILURE)
  }

  @Test
  fun `destroying the user scope stops its running worker`() = runTest {
    val started = CompletableDeferred<Unit>()
    val fixture =
      Fixture(this) {
        started.complete(Unit)
        awaitCancellation()
      }
    val job = launch { fixture.workerDispatcher.run(WorkId(key, "12345")) }
    started.await()
    fixture.scope.destroy()
    job.join()
    assertThat(job.isCancelled).isTrue()
  }

  @Test
  fun `platform cancellation stops work without destroying the user scope`() = runTest {
    val started = CompletableDeferred<Unit>()
    val stopped = CompletableDeferred<Unit>()
    val fixture =
      Fixture(this) {
        try {
          started.complete(Unit)
          awaitCancellation()
        } finally {
          stopped.complete(Unit)
        }
      }
    val job = launch { fixture.workerDispatcher.run(WorkId(key, "12345")) }
    started.await()
    job.cancelAndJoin()
    stopped.await()
    assertThat(fixture.scope.isDestroyed()).isEqualTo(false)
  }

  private inner class Fixture(test: TestScope, worker: Worker) :
    RootScopeProvider,
    UserManager,
    UserSession,
    WorkerDispatcher.Graph,
    WorkerDispatcher.UserGraph {
    override val rootScope = Scope.buildTestScope(test) { addMetroDependencyGraph(this@Fixture) }
    override val scope = Scope.buildTestScope(test) { addMetroDependencyGraph(this@Fixture) }
    override val workerDispatcher =
      WorkerDispatcher(this, this, StandardTestDispatcher(test.testScheduler))
    override val userWorkers = mapOf(key.value to worker)
    override val appWorkers = mapOf(key.value to Worker { Worker.Result.SUCCESS })
    override val storageId = "12345"
    override val userSession = MutableStateFlow<UserSession>(this)
    override val profileWipeState = MutableStateFlow(UserManager.ProfileWipeState.IDLE)
    override val user: StateFlow<User>
      get() = error("Worker ownership is independent of account state.")

    override fun signOutAndWipeStorage(storageId: String) = Unit

    override fun setSignedIn(signedIn: Boolean) = Unit

    override fun setSubscriptionTier(tier: SubscriptionTier) = Unit
  }
}
