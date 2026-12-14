package software.ralf.storymile.player

/** A pending seek or unverified estimate cannot establish a resume checkpoint. */
internal val Player.State.isPositionConfirmed: Boolean
  get() =
    requestedSeekPositionMillis == null &&
      (positionMillis <= seekablePositionMillis || (durationMillis > 0 && !isDurationEstimated))
