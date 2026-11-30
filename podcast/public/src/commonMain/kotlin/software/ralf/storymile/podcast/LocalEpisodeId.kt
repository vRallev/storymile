package software.ralf.storymile.podcast

import kotlin.jvm.JvmInline

/** Identifies a stored episode within one profile, including after its feed changes the GUID. */
@JvmInline
value class LocalEpisodeId(
  /** The episode's database primary key in this profile. */
  val value: Long,
)
