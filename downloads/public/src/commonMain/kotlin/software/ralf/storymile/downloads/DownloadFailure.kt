package software.ralf.storymile.downloads

/** The reason an episode could not be downloaded. */
enum class DownloadFailure {
  /** The connection failed or the server was temporarily unavailable. */
  NETWORK,

  /** The server did not return a complete media file. */
  INVALID_RESPONSE,

  /** The device needs more free space before the transfer can continue. */
  INSUFFICIENT_STORAGE,

  /** The profile's database or files could not be read or updated. */
  STORAGE,
}
