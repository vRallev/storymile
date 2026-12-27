package software.ralf.storymile.workers

/** An app job has no storage ID. A user job belongs to one local profile across launches. */
data class WorkId(val key: WorkKey, val storageId: String?) {
  /** A unique platform name, independent of class names and obfuscation. */
  val name: String = if (storageId == null) "app/${key.value}" else "user/$storageId/${key.value}"
}
