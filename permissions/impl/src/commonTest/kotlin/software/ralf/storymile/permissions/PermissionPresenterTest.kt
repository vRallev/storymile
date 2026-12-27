package software.ralf.storymile.permissions

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import kotlin.test.Test
import kotlinx.coroutines.test.runTest
import software.ralf.app.platform.presenter.compose.test

class PermissionPresenterTest {
  @Test
  fun `a recreated host can deliver the original result without relaunching the dialog`() =
    runTest {
      val platform = FakePermissionPlatform()
      val queue = PermissionRepositoryImpl(platform = platform, scope = backgroundScope)
      val permissions: PermissionRepository = queue
      permissions.request(Permission.NOTIFICATIONS, RequestPolicy.USER_INITIATED)

      val presenter = PermissionPresenter(queue)
      lateinit var original: PermissionPresenter.Request
      presenter.test(this) {
        original = checkNotNull(awaitItem().request)
        assertThat(original.claim()).isTrue()
        original.onLaunched()
        assertThat(awaitItem().request).isNull()
      }

      PermissionPresenter(queue).test(this) {
        val restored = awaitItem()
        assertThat(restored.request).isNull()
        assertThat(original.claim()).isFalse()
        platform.grant = PermissionState.GRANTED
        restored.onResult(original.id)
        assertThat(permissions.state(Permission.NOTIFICATIONS).value)
          .isEqualTo(PermissionState.GRANTED)
      }
    }

  @Test
  fun `resuming after a Settings grant dismisses a stale request before launch`() = runTest {
    val platform = FakePermissionPlatform()
    val queue = PermissionRepositoryImpl(platform = platform, scope = backgroundScope)
    val permissions: PermissionRepository = queue
    permissions.request(Permission.NOTIFICATIONS, RequestPolicy.USER_INITIATED)

    PermissionPresenter(queue).test(this) {
      val pending = awaitItem()
      platform.grant = PermissionState.GRANTED
      pending.onResume()
      assertThat(awaitItem().request).isNull()
      assertThat(checkNotNull(pending.request).claim()).isFalse()
    }
  }
}
