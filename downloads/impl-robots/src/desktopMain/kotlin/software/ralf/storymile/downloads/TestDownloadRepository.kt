package software.ralf.storymile.downloads

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import software.ralf.storymile.downloads.testing.FakeDownloadRepository
import software.ralf.storymile.user.UserScope

/** Keeps Desktop UI tests independent of transfer timing and audio servers. */
@SingleIn(UserScope::class)
@ContributesBinding(
  UserScope::class,
  binding = binding<DownloadRepository>(),
  replaces = [DownloadRepositoryImpl::class],
)
class TestDownloadRepository : FakeDownloadRepository()
