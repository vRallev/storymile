package software.ralf.storymile.permissions

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.permissions.Permission.NOTIFICATIONS
import software.ralf.storymile.permissions.RequestPolicy.ASK_ONCE
import software.ralf.storymile.permissions.RequestPolicy.USER_INITIATED

class PermissionRepositoryTest {
  @Test
  fun `withdrawing one caller preserves the other and invalidates the old model`() = runTest {
    val (repository, dialogs) = queue(backgroundScope)
    val first = repository.request(NOTIFICATIONS, ASK_ONCE)
    val second = repository.request(NOTIFICATIONS, ASK_ONCE)
    runCurrent()
    val stale = checkNotNull(dialogs.next.value)
    first.cancel()
    assertThat(dialogs.claim(stale)).isFalse()
    val current = checkNotNull(dialogs.next.value)
    second.cancel()
    assertThat(dialogs.claim(current)).isFalse()
    assertThat(dialogs.next.value).isNull()
  }

  @Test
  fun `denial suppresses automatic prompts across launches but allows an explicit retry`() =
    runTest {
      val platform = FakePermissionPlatform()
      val (repository, dialogs) = queue(backgroundScope, platform)
      repository.request(NOTIFICATIONS, ASK_ONCE)
      runCurrent()
      val prompt = checkNotNull(dialogs.next.value)
      assertThat(dialogs.claim(prompt)).isTrue()
      dialogs.launched(prompt)
      dialogs.finish(prompt.id)
      runCurrent()

      val (restored, host) = queue(backgroundScope, platform)
      restored.request(NOTIFICATIONS, ASK_ONCE)
      runCurrent()
      assertThat(host.next.value).isNull()
      restored.request(NOTIFICATIONS, USER_INITIATED)
      val retry = checkNotNull(host.next.value)
      assertThat(host.claim(retry)).isTrue()
      platform.grant = PermissionState.GRANTED
      host.finish(retry.id)
      assertThat(restored.state(NOTIFICATIONS).value).isEqualTo(PermissionState.GRANTED)
    }

  @Test
  fun `a prompt is claimed at most once and a failed launch does not consume the attempt`() =
    runTest {
      val (repository, dialogs) = queue(backgroundScope)
      repository.request(NOTIFICATIONS, ASK_ONCE)
      repository.request(NOTIFICATIONS, USER_INITIATED)
      runCurrent()
      val prompt = checkNotNull(dialogs.next.value)
      assertThat(dialogs.claim(prompt)).isTrue()
      assertThat(dialogs.claim(prompt)).isFalse()
      repository.request(NOTIFICATIONS, USER_INITIATED)
      dialogs.finish(prompt.id)
      assertThat(dialogs.next.value).isNull()
      repository.request(NOTIFICATIONS, ASK_ONCE)
      assertThat(dialogs.next.value?.permission).isEqualTo(NOTIFICATIONS)
    }

  @Test
  fun `system settings can grant a pending permission or revoke an existing grant`() = runTest {
    val platform = FakePermissionPlatform()
    val (repository, dialogs) = queue(backgroundScope, platform)
    val state = repository.state(NOTIFICATIONS)
    repository.request(NOTIFICATIONS, USER_INITIATED)
    val prompt = checkNotNull(dialogs.next.value)
    platform.grant = PermissionState.GRANTED
    assertThat(dialogs.claim(prompt)).isFalse()
    assertThat(state.value).isEqualTo(PermissionState.GRANTED)
    platform.grant = PermissionState.NOT_GRANTED
    dialogs.refresh()
    assertThat(state.value).isEqualTo(PermissionState.NOT_GRANTED)
    assertThat(dialogs.next.value).isNull()
  }

  @Test
  fun `unreadable history disables automatic dialogs and a failed write retains the attempt in memory`() =
    runTest {
      val platform = FakePermissionPlatform()
      platform.storageUnavailable = true
      val (repository, dialogs) = queue(backgroundScope, platform)
      repository.request(NOTIFICATIONS, ASK_ONCE)
      runCurrent()
      assertThat(dialogs.next.value).isNull()
      repository.request(NOTIFICATIONS, USER_INITIATED)
      assertThat(dialogs.next.value?.permission).isEqualTo(NOTIFICATIONS)

      platform.storageUnavailable = false
      val (retry, host) = queue(backgroundScope, platform)
      retry.request(NOTIFICATIONS, ASK_ONCE)
      runCurrent()
      val prompt = checkNotNull(host.next.value)
      assertThat(host.claim(prompt)).isTrue()
      platform.storageUnavailable = true
      host.launched(prompt)
      runCurrent()
      host.finish(prompt.id)
      retry.request(NOTIFICATIONS, ASK_ONCE)
      assertThat(host.next.value).isNull()
    }

  private fun queue(
    scope: CoroutineScope,
    platform: PermissionPlatform = FakePermissionPlatform(),
  ): Pair<PermissionRepository, PermissionDialogs> {
    val queue = PermissionRepositoryImpl(platform = platform, scope = scope)
    return queue to queue
  }
}
