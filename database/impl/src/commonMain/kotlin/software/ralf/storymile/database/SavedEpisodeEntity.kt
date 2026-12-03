package software.ralf.storymile.database

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey

@Entity(
  tableName = "saved_episodes",
  foreignKeys =
    [
      ForeignKey(
        entity = EpisodeEntity::class,
        parentColumns = [EpisodeEntity::id.name],
        childColumns = [SavedEpisodeEntity::episodeId.name],
        onDelete = ForeignKey.RESTRICT,
      ),
    ],
  indices = [Index(value = [SavedEpisodeEntity::episodeId.name], unique = true)],
)
data class SavedEpisodeEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val episodeId: Long,
)
