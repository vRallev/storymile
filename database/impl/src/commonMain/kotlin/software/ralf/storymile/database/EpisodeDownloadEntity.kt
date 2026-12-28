package software.ralf.storymile.database

import androidx.room3.ColumnInfo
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
  val byteCount: Long? = null,
  val contentType: String? = null,
  val failure: EpisodeDownload.Failure? = null,
  // Queue inserts use SQL and cannot rely on a Kotlin default.
  @ColumnInfo(defaultValue = "0") val retryCount: Int = 0,
  val nextRetryAt: Long? = null,
)
