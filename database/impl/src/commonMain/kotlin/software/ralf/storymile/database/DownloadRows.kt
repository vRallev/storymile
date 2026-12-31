package software.ralf.storymile.database

import software.ralf.storymile.database.EpisodeDownloadDao.Row

/** Maps one observer's ordered results. Each completion invalidates the entire Room query. */
internal class DownloadRows {
  private var previous = emptyArray<Entry?>()

  fun map(rows: List<Row>): List<EpisodeDownload> {
    // Plain episodes are cheap to convert. Keep no extra state for queues without chapters.
    if (rows.size < 2 || rows.none { it.stored.episode.chaptersJson != null }) {
      if (previous.isNotEmpty()) {
        previous = emptyArray()
      }
      return rows.map { it.toDownload() }
    }
    val pending = rows.any { it.byteCount == null && it.failure == null }
    if (pending && previous.size != rows.size) {
      previous = arrayOfNulls(rows.size)
    }
    val downloads = rows.mapIndexed { index, row ->
      val cached = previous.getOrNull(index)
      // Compare all stored fields before reusing a snapshot and its decoded chapters. Even
      // when IDs and order match, a feed refresh can change the episode or its show.
      if (cached != null && cached.row == row) {
        cached.download
      } else {
        val download = row.toDownload()
        if (pending) {
          previous[index] =
            if (row.stored.episode.chaptersJson == null) null else Entry(row, download)
        }
        download
      }
    }
    // The last completion can still reuse the other rows. Release the raw data afterwards.
    if (!pending && previous.isNotEmpty()) {
      previous = emptyArray()
    }
    return downloads
  }

  private class Entry(val row: Row, val download: EpisodeDownload)
}
