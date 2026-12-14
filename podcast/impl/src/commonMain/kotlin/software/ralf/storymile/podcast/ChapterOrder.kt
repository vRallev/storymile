package software.ralf.storymile.podcast

/** Keep the first marker at each start time and return chapters in playback order. */
internal fun List<EpisodeChapter>.inPlaybackOrder(): List<EpisodeChapter> {
  // Reuse the publisher's list when every start time is strictly increasing.
  for (index in 1 until size) {
    if (this[index].start <= this[index - 1].start) {
      // A stable sort keeps the publisher's first marker at each repeated time.
      val sorted = sortedWith { a, b -> a.start.compareTo(b.start) }
      return sorted.filterIndexed { i, chapter -> i == 0 || chapter.start != sorted[i - 1].start }
    }
  }
  return this
}
