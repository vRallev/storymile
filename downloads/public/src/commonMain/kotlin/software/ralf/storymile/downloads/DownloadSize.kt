package software.ralf.storymile.downloads

/** Audio bytes held by completed files and the active partial files in this profile. */
val DownloadRepository.State.storageBytes: Long
  get() = downloads.sumOf { download ->
    when (val status = download.status) {
      is DownloadRepository.Status.Complete -> status.byteCount
      is DownloadRepository.Status.Downloading -> status.bytes
      is DownloadRepository.Status.Pending,
      is DownloadRepository.Status.Failed -> 0L
    }
  }
