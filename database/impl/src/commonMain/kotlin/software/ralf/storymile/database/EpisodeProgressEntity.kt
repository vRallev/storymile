package software.ralf.storymile.database

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.PrimaryKey

@Entity(
  tableName = "episode_progress",
  foreignKeys =
    [
      ForeignKey(
        entity = EpisodeEntity::class,
        parentColumns = [EpisodeEntity::id.name],
        childColumns = [EpisodeProgressEntity::episodeId.name],
        onDelete = ForeignKey.RESTRICT,
      ),
    ],
)
data class EpisodeProgressEntity(
  @PrimaryKey val episodeId: Long,
  val positionMillis: Long,
  val isCompleted: Boolean,
)
