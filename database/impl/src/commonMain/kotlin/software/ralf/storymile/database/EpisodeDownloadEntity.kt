package software.ralf.storymile.database

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey

/** A fresh ID keeps delayed transfer callbacks from completing a replacement download. */
@Entity(
  tableName = "episode_downloads",
  foreignKeys =
    [
      ForeignKey(
        entity = EpisodeEntity::class,
        parentColumns = ["id"],
        childColumns = ["episodeId"],
        onDelete = ForeignKey.RESTRICT,
      ),
    ],
  indices = [Index(value = ["episodeId"], unique = true)],
)
data class EpisodeDownloadEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val episodeId: Long,
  val sourceUrl: String,
  val origin: EpisodeDownload.Origin,
  /** Shared sort key for a queue batch. Individual and pre-migration requests use their own ID. */
  val queueBatchId: Long? = null,
  val byteCount: Long? = null,
  val contentType: String? = null,
  val failure: EpisodeDownload.Failure? = null,
)
