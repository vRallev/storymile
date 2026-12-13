package software.ralf.storymile.util

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.internal.SynchronizedObject
import kotlinx.coroutines.internal.synchronized

/** Publishes the latest value and an ordered stream of changes from the same update. */
@OptIn(InternalCoroutinesApi::class)
class StateWithUpdates<T>(initial: T) {
  private val lock = SynchronizedObject()
  private var latest = Update(initial)

  /** The current value. Collectors can skip intermediate changes. */
  val state: StateFlow<T>
    field = MutableStateFlow(initial)

  /**
   * Each collector receives the current value and every subsequent change in order. A slow
   * collector retains pending values until it catches up or cancels.
   */
  val updates: Flow<T> = flow {
    var current = synchronized(lock) { latest }
    while (true) {
      emit(current.value)
      current = current.next.await()
    }
  }

  /** Applies [change] atomically. Equal values produce no update. */
  fun update(change: (T) -> T) {
    val previous: Update<T>
    val next: Update<T>
    synchronized(lock) {
      previous = latest
      val value = change(previous.value)
      if (value == previous.value) {
        return
      }
      // A state collector can subscribe to updates or publish again before the setter returns.
      next = Update(value)
      latest = next
      state.value = value
    }
    // Link each value to its successor even if a nested update finished first.
    previous.next.complete(next)
  }

  private class Update<T>(val value: T) {
    val next = CompletableDeferred<Update<T>>()
  }
}
