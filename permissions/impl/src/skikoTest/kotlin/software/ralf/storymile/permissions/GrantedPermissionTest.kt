package software.ralf.storymile.permissions

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import kotlin.test.Test
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class GrantedPermissionTest {
  @Test
  fun `features can proceed without a dialog host`() = runTest {
    val queue = PermissionRepositoryImpl(GrantedPermissionPlatform(), backgroundScope)
    val repository: PermissionRepository = queue
    val dialogs: PermissionDialogs = queue

    for (permission in Permission.entries) {
      assertThat(repository.state(permission).value).isEqualTo(PermissionState.GRANTED)
      for (policy in RequestPolicy.entries) {
        val request = repository.request(permission, policy)
        runCurrent()
        assertThat(dialogs.next.value).isNull()
        request.cancel()
      }
    }
  }
}
