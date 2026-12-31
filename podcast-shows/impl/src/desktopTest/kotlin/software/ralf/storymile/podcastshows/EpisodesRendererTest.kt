package software.ralf.storymile.podcastshows

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import assertk.assertThat
import assertk.assertions.isCloseTo
import assertk.assertions.isEqualTo
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.MutableStateFlow
import software.ralf.storymile.player.EpisodeListPlayback
import software.ralf.storymile.player.EpisodeListPlayback.Progress
import software.ralf.storymile.podcast.EpisodeSnapshot
import software.ralf.storymile.podcast.PodcastEnclosure
import software.ralf.storymile.podcast.PodcastEpisode
import software.ralf.storymile.theme.AppTheme
import software.ralf.storymile.theme.StorymileTheme
import software.ralf.storymile.theme.testing.FakeThemeEnvironment

class EpisodesRendererTest {
  private val themeEnvironment = FakeThemeEnvironment()

  @Test
  fun `episode section renders loading empty and retryable partial failures`() =
    runDesktopComposeUiTest(width = 412, height = 916) {
      var retries = 0
      var playRequests = 0
      var detailsOpened = 0
      val state = mutableStateOf(EpisodesModel(emptyList(), true, false, { retries++ }))
      setContent {
        ThemedContent {
          Column { Episodes("Episodes to try", state.value, Modifier) }
        }
      }
      onNodeWithTag("episodes-loading").assertIsDisplayed()
      runOnIdle { state.value = state.value.copy(loading = false) }
      onNodeWithTag("episodes-empty").assertIsDisplayed()
      runOnIdle {
        val row = episode(0).copy(onPlay = { playRequests++ }, onClick = { detailsOpened++ })
        state.value = state.value.copy(episodes = listOf(row), failed = true)
      }
      onNodeWithTag("episodes-error").assertIsDisplayed()
      onNodeWithText("Episode 0: Stories from the natural world").assertIsDisplayed()
      onNodeWithText("Café & stories.\n\nNext paragraph").assertIsDisplayed()
      onNodeWithText("42:00").assertIsDisplayed()
      onNodeWithTag("episode-play-0").performClick()
      runOnIdle {
        assertThat(playRequests).isEqualTo(1)
        assertThat(detailsOpened).isEqualTo(0)
      }
      onNodeWithTag("episodes-retry").performClick()
      runOnIdle { assertThat(retries).isEqualTo(1) }
    }

  @Test
  fun `recommendations follow playback without changing other episodes`() =
    runDesktopComposeUiTest(width = 640, height = 916) {
      val width = mutableStateOf(640.dp)
      val first = episode(0)
      val position = MutableStateFlow<Progress?>(null)
      val model =
        EpisodesModel(
          episodes = listOf(first, episode(1)),
          loading = false,
          failed = false,
          onRetry = {},
          playback =
            object : EpisodeListPlayback {
              override fun progress(episode: EpisodeSnapshot) =
                if (episode == first.details) position else MutableStateFlow<Progress?>(null)
            },
        )
      setContent {
        ThemedContent {
          Column(Modifier.fillMaxSize()) {
            Episodes(title = null, model = model, modifier = Modifier.width(width.value))
          }
        }
      }
      onNodeWithTag("episode-duration-0", useUnmergedTree = true).assertIsDisplayed()
      runOnIdle {
        position.value =
          Progress(
            fraction = 0.5f,
            remaining = 21.minutes,
            isPlaying = false,
            isCompleted = false,
          )
      }
      // The description below the bar must not pull the cover down.
      val bar = onNodeWithText("21 min left").assertIsDisplayed()
      val cover = onNodeWithTag("episode-artwork-0", useUnmergedTree = true)
      assertThat(bar.getUnclippedBoundsInRoot().bottom)
        .isEqualTo(cover.getUnclippedBoundsInRoot().bottom)

      // Wrapping the title centers the cover against the whole row, including the description.
      runOnIdle { width.value = 340.dp }
      val row = onNodeWithTag("episode-0").getUnclippedBoundsInRoot()
      val centered = cover.getUnclippedBoundsInRoot()
      assertThat((centered.top + centered.bottom).value).isCloseTo((row.top + row.bottom).value, 1f)
      runOnIdle { width.value = 640.dp }
      assertThat(bar.getUnclippedBoundsInRoot().bottom)
        .isEqualTo(cover.getUnclippedBoundsInRoot().bottom)
      onNodeWithTag("episode-duration-1", useUnmergedTree = true).assertIsDisplayed()
      onNodeWithText("42:00").assertIsDisplayed()
    }

  @Test
  fun `show episodes scroll across widths and large text layouts`() {
    listOf(
        Triple(412, 916, 1f),
        Triple(759, 600, 1f),
        Triple(760, 600, 1f),
        Triple(1100, 360, 1f),
        Triple(480, 1000, 2f),
      )
      .forEach { (width, height, fontScale) ->
        runDesktopComposeUiTest(width = width, height = height) {
          val podcast =
            ShowPreview(
              id = "show",
              title = "The Quiet Current",
              author = "A publisher",
              artworkUrl = null,
            )
          val model =
            ShowContentPresenter.Model(
              podcast = podcast,
              pane = ShowListPane.Discovery(podcasts = emptyList(), onSelect = {}),
              source = ShowSource.Browse,
              episodes = EpisodesModel(List(100) { episode(it) }, false, false, {}),
              descriptionExpanded = false,
              followed = false,
              followEnabled = true,
              onToggleFollow = {},
              onToggleDescription = {},
              onBack = {},
            )
          setContent {
            ThemedContent(fontScale) {
              ShowContentRenderer().renderCompose(model, Modifier.fillMaxSize())
            }
          }
          onNodeWithTag("show-detail").performScrollToNode(hasTestTag("episode-0"))
          onNodeWithTag("episode-play-0").assertIsDisplayed().assertIsEnabled()
          onNodeWithText("Sample episode 1").assertDoesNotExist()
          if (width == 412) {
            val file = File("build/reports/screenshots/feed-episodes-phone.png")
            file.parentFile.mkdirs()
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
          }
          onNodeWithTag("show-detail").performScrollToNode(hasTestTag("episode-99"))
          onNodeWithTag("episode-99").assertIsDisplayed()
        }
      }
  }

  @Composable
  private fun ThemedContent(fontScale: Float = 1f, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
      StorymileTheme(environment = themeEnvironment, darkTheme = false) {
        Surface(color = AppTheme.colorScheme.background, content = content)
      }
    }
  }

  private fun episode(index: Int) =
    EpisodesModel.Episode(
      details =
        EpisodeSnapshot(
          feedUrl = "feed",
          podcastTitle = "The Quiet Current",
          artworkUrl = null,
          episode =
            PodcastEpisode(
              id = "$index",
              title = "Episode $index: Stories from the natural world",
              description = "<p title=\"1 > 0\">Caf&eacute; &amp; stories.<p>Next paragraph",
              author = "A storyteller",
              artworkUrl = null,
              publishedAt = "Sun, 18 Oct 2026 08:00:00 GMT",
              duration = 42.minutes,
              enclosure =
                PodcastEnclosure(
                  url = "https://audio.test/$index.mp3",
                  type = "audio/mpeg",
                  length = null,
                ),
            ),
        ),
      onClick = {},
      onPlay = {},
    )
}
