package software.ralf.storymile.downloads

import dev.zacsweers.metro.ForScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.Path
import software.ralf.storymile.storage.Storage
import software.ralf.storymile.user.UserScope

/**
 * Stores audio by download request ID. A replacement request has a fresh ID, so callbacks for an
 * older transfer cannot modify its files. Storage failures propagate to the transfer owner.
 */
@Inject
@SingleIn(UserScope::class)
internal class EpisodeDownloadFiles(@ForScope(UserScope::class) storage: Storage) {
  private val files = storage.noBackupFiles.directory("downloads-v1")

  // Keep each size check and the write it guards together across concurrent callbacks.
  private val writes = Mutex()

  /** Estimates free space before a transfer. A null estimate means the capacity is unknown. */
  suspend fun availableBytes(): Long? = files.availableBytes()

  /** Returns the next write offset for the current transfer. */
  suspend fun partialSize(downloadId: Long): Long = files.size(partial(downloadId)) ?: 0L

  /** Destination for a native download callback. Only [publish] makes the file playable. */
  fun partialPath(downloadId: Long): Path? = files.filePath(partial(downloadId))

  /** Discards the old prefix. Pass the new response headers to allow a later resume. */
  suspend fun resetPartial(downloadId: Long, etag: String? = null, total: Long? = null) {
    writes.withLock {
      // Never associate bytes from the previous recording with a new validator.
      files.delete(partial(downloadId))
      if (etag != null && strongTag.matches(etag)) {
        files.write(
          name = metadata(downloadId),
          content = "$etag\n${total ?: ""}".encodeToByteArray(),
        )
      } else {
        files.delete(metadata(downloadId))
      }
    }
  }

  /** Only resume unfinished audio with a strong validator. The file size is the next offset. */
  suspend fun resume(downloadId: Long): Resume? {
    val offset = partialSize(downloadId)
    if (offset == 0L) {
      return null
    }
    // The quoted ETag has no line breaks. An empty second line means unknown length.
    val fields = files.read(metadata(downloadId))?.decodeToString()?.split('\n') ?: return null
    if (fields.size != 2 || !strongTag.matches(fields[0])) {
      return null
    }
    val (etag, length) = fields
    val total = if (length.isEmpty()) null else length.toLongOrNull() ?: return null
    if (total != null && offset >= total) {
      return null
    }
    return Resume(offset = offset, etag = etag, total = total)
  }

  /** Rejects overlapping or out-of-order chunks and writes to an already published file. */
  suspend fun append(downloadId: Long, offset: Long, bytes: ByteArray) {
    require(bytes.isNotEmpty())
    writes.withLock {
      check(files.size(audio(downloadId)) == null) { "Download already published." }
      check(partialSize(downloadId) == offset) { "Unexpected download offset." }
      files.append(name = partial(downloadId), content = bytes)
    }
  }

  /**
   * Makes the file readable after the transfer reaches a verified end. Pass the final byte count
   * even if the server did not declare a length. Update the database only after this succeeds.
   */
  suspend fun publish(downloadId: Long, byteCount: Long) {
    require(byteCount > 0)
    writes.withLock {
      check(partialSize(downloadId) == byteCount) { "Incomplete download." }
      files.move(source = partial(downloadId), target = audio(downloadId))
      files.delete(metadata(downloadId))
    }
  }

  /** Checks the published file without loading its contents. */
  suspend fun publishedSize(downloadId: Long): Long? = files.size(audio(downloadId))

  /** Reads published audio only. Returns null for a missing file and an empty array at EOF. */
  suspend fun read(downloadId: Long, offset: Long, maxBytes: Int): ByteArray? =
    files.read(name = audio(downloadId), offset = offset, maxBytes = maxBytes)

  /** Discards partial and published audio. Stop the transfer before deleting its files. */
  suspend fun delete(downloadId: Long) {
    writes.withLock {
      files.delete(partial(downloadId))
      files.delete(metadata(downloadId))
      files.delete(audio(downloadId))
    }
  }

  /**
   * Run once before starting transfers with all request IDs and their recorded byte counts. A null
   * count identifies a pending request. Remove orphaned files, unverified partials and partials
   * with no progress for two days. Report any database entries that need repair.
   */
  suspend fun reconcile(expectedSizes: Map<Long, Long?>, now: Instant): Recovery = writes.withLock {
    val published = mutableMapOf<Long, Long>()
    val missing = mutableSetOf<Long>()
    val retained = mutableSetOf<String>()
    for ((id, expected) in expectedSizes) {
      val name = audio(id)
      val size = files.size(name)
      when {
        // The process can exit between the rename and the database update.
        expected == null && size != null && size > 0 -> {
          published[id] = size
          retained += name
        }
        expected != null && expected > 0 && size == expected -> retained += name
        expected != null -> missing += id
        shouldKeepPartial(id, now) -> {
          retained += partial(id)
          retained += metadata(id)
        }
      }
    }

    // Restrict cleanup to files created by this store, even if another tool added files here.
    for (name in files.names()) {
      if (name !in retained && downloadName.matches(name)) {
        files.delete(name)
      }
    }
    Recovery(published = published, missing = missing)
  }

  private suspend fun shouldKeepPartial(downloadId: Long, now: Instant): Boolean {
    if (resume(downloadId) == null) {
      return false
    }
    // Only new audio bytes count as progress. Keep resumable bytes if the timestamp is unknown.
    val lastProgress = files.lastModified(partial(downloadId)) ?: return true
    return now - lastProgress < 2.days
  }

  private fun partial(downloadId: Long): String = "$downloadId.part"

  private fun metadata(downloadId: Long): String = "$downloadId.resume"

  private fun audio(downloadId: Long): String = "$downloadId.audio"

  private companion object {
    val downloadName = Regex("""[0-9]+\.(part|resume|audio)""")
    val strongTag = Regex("\"[^\"\r\n]*\"")
  }

  /** The expected size of the complete recording can be unknown until the next response. */
  data class Resume(val offset: Long, val etag: String, val total: Long?)

  /** Discrepancies between the profile database and the files on disk. */
  data class Recovery(
    /** Pending downloads published before an interruption, with their actual lengths. */
    val published: Map<Long, Long>,
    /** Completed downloads whose audio was lost or truncated, for example after a restore. */
    val missing: Set<Long>,
  )
}
