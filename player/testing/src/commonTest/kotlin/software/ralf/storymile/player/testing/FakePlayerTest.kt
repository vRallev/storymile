package software.ralf.storymile.player.testing

import assertk.assertThat
import assertk.assertions.isEqualTo
import kotlin.test.Test
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.player.Player

class FakePlayerTest {
  @Test
  fun `a subscriber sees the current snapshot and every change during a rapid switch`() = runTest {
    val fake = FakePlayer()
    val player: Player = fake
    val playing = Player.State(title = "First", isPlaying = true)
    val completed = playing.copy(isPlaying = false, isComplete = true)
    val next = Player.State(title = "Second")
    fake.publish(playing)

    val snapshots = async(start = CoroutineStart.UNDISPATCHED) { player.updates.take(3).toList() }
    fake.publish(playing)
    fake.publish(completed)
    fake.publish(next)

    assertThat(player.state.value).isEqualTo(next)
    assertThat(snapshots.await()).isEqualTo(listOf(playing, completed, next))
  }
}
