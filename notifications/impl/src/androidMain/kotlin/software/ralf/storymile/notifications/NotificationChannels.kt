package software.ralf.storymile.notifications

import software.ralf.storymile.notifications.NotificationModel.Channel

/** Registers each channel once per process and updates its name after a language change. */
internal class NotificationChannels(private val register: (Channel) -> Unit) {
  private val registered = mutableMapOf<String, Channel>()

  /** A second worker must wait for registration before it can post on the same channel. */
  @Synchronized
  fun ensureRegistered(channel: Channel) {
    if (registered[channel.id] != channel) {
      register(channel)
      // Remember successful registrations only. A later update can retry a failed one.
      registered[channel.id] = channel
    }
  }
}
