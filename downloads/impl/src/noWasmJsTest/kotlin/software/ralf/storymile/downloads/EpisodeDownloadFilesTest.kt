package software.ralf.storymile.downloads

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isSameInstanceAs
import kotlin.test.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlin.time.asClock
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import software.ralf.storymile.storage.testing.FakeStorage

class EpisodeDownloadFilesTest {
  @Test
  fun `resumed chunks become readable together after the last byte is verified`() = runTest {
    val storage = FakeStorage()
    val original = EpisodeDownloadFiles(storage)
    original.resetPartial(downloadId = 1, etag = "\"version\"", total = 4)
    original.append(downloadId = 1, offset = 0, bytes = byteArrayOf(1, 2))

    val files = EpisodeDownloadFiles(storage)
    files.reconcile(mapOf(1L to null), storage.clock.now())
    assertThat(files.resume(1))
      .isEqualTo(EpisodeDownloadFiles.Resume(offset = 2, etag = "\"version\"", total = 4))
    assertFailure { files.append(downloadId = 1, offset = 1, bytes = byteArrayOf(3)) }
      .isInstanceOf<IllegalStateException>()
    assertFailure { files.publish(downloadId = 1, byteCount = 4) }
      .isInstanceOf<IllegalStateException>()
    assertThat(files.read(downloadId = 1, offset = 0, maxBytes = 1)).isNull()

    files.append(downloadId = 1, offset = 2, bytes = byteArrayOf(3, 4))
    files.publish(downloadId = 1, byteCount = 4)
    assertThat(storage.noBackupFiles.directory("downloads-v1").names()).isEqualTo(listOf("1.audio"))
    assertFailure { files.append(downloadId = 1, offset = 0, bytes = byteArrayOf(5)) }
      .isInstanceOf<IllegalStateException>()
    assertThat(files.read(downloadId = 1, offset = 1, maxBytes = 2))
      .isNotNull()
      .isEqualTo(byteArrayOf(2, 3))
    assertThat(files.read(downloadId = 1, offset = 4, maxBytes = 2))
      .isNotNull()
      .isEqualTo(byteArrayOf())
  }

  @Test
  fun `a partial expires two days after the last append even across restarts`() = runTest {
    val storage = FakeStorage()
    storage.clock = testScheduler.timeSource.asClock(Instant.fromEpochMilliseconds(0))
    val files = EpisodeDownloadFiles(storage)
    files.resetPartial(downloadId = 1, etag = "\"version\"", total = 3)
    files.append(downloadId = 1, offset = 0, bytes = byteArrayOf(1))
    advanceTimeBy(1.days)
    files.append(downloadId = 1, offset = 1, bytes = byteArrayOf(2))

    val reopened = EpisodeDownloadFiles(storage)
    advanceTimeBy(2.days - 1.milliseconds)
    reopened.reconcile(mapOf(1L to null), storage.clock.now())
    assertThat(reopened.resume(1)?.offset).isEqualTo(2L)

    advanceTimeBy(1.milliseconds)
    reopened.reconcile(mapOf(1L to null), storage.clock.now())
    assertThat(storage.noBackupFiles.directory("downloads-v1").names()).isEmpty()
  }

  @Test
  fun `a replacement response with a weak validator cannot reuse the old prefix`() = runTest {
    val storage = FakeStorage()
    val files = EpisodeDownloadFiles(storage)
    files.resetPartial(downloadId = 1, etag = "\"original\"")
    files.append(downloadId = 1, offset = 0, bytes = byteArrayOf(1))
    assertThat(files.resume(1))
      .isEqualTo(EpisodeDownloadFiles.Resume(offset = 1, etag = "\"original\"", total = null))

    files.resetPartial(downloadId = 1, etag = "W/\"replacement\"")
    files.append(downloadId = 1, offset = 0, bytes = byteArrayOf(2))
    assertThat(files.resume(1)).isNull()
    files.reconcile(mapOf(1L to null), storage.clock.now())
    assertThat(files.partialSize(1)).isEqualTo(0L)
  }

  @Test
  fun `failed writes and renames leave the partial file available to retry or delete`() = runTest {
    val storage = FakeStorage()
    val files = EpisodeDownloadFiles(storage)
    files.append(downloadId = 1, offset = 0, bytes = byteArrayOf(1))
    files.publish(downloadId = 1, byteCount = 1)
    files.append(downloadId = 2, offset = 0, bytes = byteArrayOf(2))
    val failure = Exception("No space left")
    storage.writeFailure = failure
    assertFailure { files.append(downloadId = 2, offset = 1, bytes = byteArrayOf(3)) }
      .isSameInstanceAs(failure)
    assertFailure { files.publish(downloadId = 2, byteCount = 1) }.isSameInstanceAs(failure)
    assertThat(files.read(downloadId = 2, offset = 0, maxBytes = 1)).isNull()
    assertThat(files.partialSize(2)).isEqualTo(1L)

    files.delete(2)
    assertThat(files.partialSize(2)).isEqualTo(0L)
    assertThat(files.read(downloadId = 1, offset = 0, maxBytes = 1))
      .isNotNull()
      .isEqualTo(byteArrayOf(1))
    files.delete(1)
    assertThat(files.read(downloadId = 1, offset = 0, maxBytes = 1)).isNull()
  }

  @Test
  fun `restart drops unverified partials and repairs interrupted publication and stale records`() =
    runTest {
      val storage = FakeStorage()
      val files = EpisodeDownloadFiles(storage)
      files.resetPartial(downloadId = 5, etag = "\"orphan\"")
      for (id in 1L..6L) {
        files.append(downloadId = id, offset = 0, bytes = byteArrayOf(id.toByte()))
        if (id != 2L && id != 5L) {
          files.publish(downloadId = id, byteCount = 1)
        }
      }

      // 1 is ready, 2 is pending and 3 was published just before the app stopped.
      // 4 and 5 have no database row. 6 is truncated and 7 is missing.
      val reopened = EpisodeDownloadFiles(storage)
      val recovery =
        reopened.reconcile(
          expectedSizes = mapOf(1L to 1L, 2L to null, 3L to null, 6L to 2L, 7L to 1L),
          now = storage.clock.now() + 3.days,
        )
      assertThat(recovery.published).isEqualTo(mapOf(3L to 1L))
      assertThat(recovery.missing).isEqualTo(setOf(6L, 7L))
      assertThat(reopened.read(downloadId = 1, offset = 0, maxBytes = 1))
        .isNotNull()
        .isEqualTo(byteArrayOf(1))
      assertThat(reopened.partialSize(2)).isEqualTo(0L)
      assertThat(reopened.read(downloadId = 3, offset = 0, maxBytes = 1))
        .isNotNull()
        .isEqualTo(byteArrayOf(3))
      assertThat(reopened.read(downloadId = 4, offset = 0, maxBytes = 1)).isNull()
      assertThat(reopened.partialSize(5)).isEqualTo(0L)
      assertThat(reopened.read(downloadId = 6, offset = 0, maxBytes = 1)).isNull()
    }
}
