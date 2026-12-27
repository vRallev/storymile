package software.ralf.storymile.notifications

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import kotlin.test.Test
import software.ralf.storymile.notifications.NotificationModel.Channel

class NotificationChannelsTest {
  private val messages = Channel(id = "inbox", name = "Messages", importance = 3)

  @Test
  fun `progress updates reuse the channel and a new language updates its name`() {
    val registered = mutableListOf<Channel>()
    val channels = NotificationChannels { registered.add(it) }
    val reminders = messages.copy(id = "reminders", name = "Reminders")
    val localized = messages.copy(name = "Nachrichten")

    channels.ensureRegistered(messages)
    channels.ensureRegistered(reminders)
    channels.ensureRegistered(messages.copy())
    channels.ensureRegistered(localized)
    channels.ensureRegistered(localized)

    assertThat(registered).isEqualTo(listOf(messages, reminders, localized))
  }

  @Test
  fun `a failed channel registration is retried on the next update`() {
    var available = false
    val registered = mutableListOf<Channel>()
    val channels = NotificationChannels {
      check(available)
      registered.add(it)
    }

    assertFailure { channels.ensureRegistered(messages) }.isInstanceOf<IllegalStateException>()
    available = true
    channels.ensureRegistered(messages)

    assertThat(registered).isEqualTo(listOf(messages))
  }
}
