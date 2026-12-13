package software.ralf.storymile.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.internal.SynchronizedObject
import kotlinx.coroutines.internal.synchronized

/** Publishes [Player.state] and [Player.updates] together for player implementations. */
@OptIn(InternalCoroutinesApi::class)
class PlayerStatePublisher {
  private val lock = SynchronizedObject()
  private var latest = Update(Player.State())

  /** Latest snapshot for synchronous reads and playback controls. */
  val state: StateFlow<Player.State>
    field = MutableStateFlow(latest.snapshot)

  /** Each collector starts at the current snapshot and follows changes at its own pace. */
  val updates: Flow<Player.State> = flow {
    var current = synchronized(lock) { latest }
    while (true) {
      emit(current.snapshot)
      current = current.next.await()
    }
  }

  /** Applies [change] to the latest snapshot. Equal snapshots produce no update. */
  fun update(change: (Player.State) -> Player.State) {
    val previous: Update
    val next: Update
    synchronized(lock) {
      previous = latest
      val snapshot = change(previous.snapshot)
      if (snapshot == previous.snapshot) {
        return
      }
      // A state collector can subscribe to updates or issue another command immediately.
      next = Update(snapshot)
      latest = next
      state.value = snapshot
    }
    previous.next.complete(next)
  }

  // Commands cannot suspend. Only collectors that fall behind retain earlier snapshots.
  private class Update(val snapshot: Player.State) {
    val next = CompletableDeferred<Update>()
  }
}
