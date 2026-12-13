package software.ralf.storymile.util

import app.cash.turbine.test
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class StateWithUpdatesTest {
  @Test
  fun `a state collector can subscribe and publish again without reversing updates`() = runTest {
    val source = StateWithUpdates("A")
    // Publish C before the call that publishes B returns.
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      source.state.first { it == "B" }
      assertThat(source.updates.first()).isEqualTo("B")
      source.update { "C" }
    }

    source.updates.test {
      assertThat(awaitItem()).isEqualTo("A")
      source.update { "B" }
      assertThat(source.state.value).isEqualTo("C")
      assertThat(awaitItem()).isEqualTo("B")
      assertThat(awaitItem()).isEqualTo("C")
    }
  }

  @Test
  fun `a slow collector keeps every change while a new collector starts at the latest value`() =
    runTest {
      val source = StateWithUpdates<Int?>(null)
      val resume = CompletableDeferred<Unit>()
      val delayed = mutableListOf<Int?>()
      backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
        source.updates.collect {
          delayed += it
          resume.await()
        }
      }

      source.update { 1 }
      source.update { 1 }
      source.updates.test {
        assertThat(awaitItem()).isEqualTo(1)
        source.update { null }
        assertThat(awaitItem()).isNull()
      }

      resume.complete(Unit)
      runCurrent()
      assertThat(delayed).isEqualTo(listOf(null, 1, null))
    }
}
