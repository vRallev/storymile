package software.ralf.storymile

import android.app.Application
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import software.ralf.app.platform.scope.Scope
import software.ralf.storymile.deeplinks.DeepLink

class MainActivityViewModelTest {
  @Test
  fun `a late startup callback cannot replay an older tap`() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val graph = StartupTestGraph(dispatcher)
    val releaseFirstTap = CompletableDeferred<Unit>()
    val app =
      object : Application(), KmpApplication.Provider {
        override val kmpApplication = KmpApplication(dispatcher) { graph }
        var waits = 0

        override suspend fun awaitRootScope(): Scope {
          val firstTap = ++waits == 1
          val scope = super.awaitRootScope()
          if (firstTap) releaseFirstTap.await()
          return scope
        }
      }
    Dispatchers.setMain(dispatcher)
    try {
      val viewModel = MainActivityViewModel(app)
      viewModel.openDeepLink(DeepLink.Settings, initial = true)
      runCurrent()
      assertThat(app.waits).isEqualTo(0)

      viewModel.openDeepLink(DeepLink.Library.History, initial = false)
      runCurrent()
      assertThat(graph.deepLinks.pending.value).isNull()

      viewModel.openDeepLink(DeepLink.Downloads, initial = false)
      runCurrent()
      val latest = checkNotNull(graph.deepLinks.pending.value)
      assertThat(latest.destination).isEqualTo(DeepLink.Downloads)
      graph.deepLinks.consume(latest)

      releaseFirstTap.complete(Unit)
      runCurrent()
      assertThat(graph.deepLinks.pending.value).isNull()
    } finally {
      releaseFirstTap.complete(Unit)
      app.kmpApplication.destroy()
      Dispatchers.resetMain()
    }
  }
}
