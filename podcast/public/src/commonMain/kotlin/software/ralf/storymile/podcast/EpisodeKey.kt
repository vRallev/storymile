package software.ralf.storymile.podcast

/** Identifies an episode in its source feed. Different feeds can publish the same episode ID. */
data class EpisodeKey(
  /** URL of the feed that published the episode. */
  val feedUrl: String,
  /** Episode GUID, or the enclosure URL if the feed omits the GUID. */
  val sourceEpisodeId: String,
) {
  /**
   * Encodes both parts for string-only keys. The feed length separates arbitrary URLs and GUIDs.
   */
  fun encode(): String = "${feedUrl.length}:$feedUrl$sourceEpisodeId"
}
