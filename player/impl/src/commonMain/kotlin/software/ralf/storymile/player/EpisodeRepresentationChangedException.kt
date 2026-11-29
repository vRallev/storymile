package software.ralf.storymile.player

internal class EpisodeRepresentationChangedException :
  IllegalStateException("The publisher changed this episode. Play the episode again to reload it.")
