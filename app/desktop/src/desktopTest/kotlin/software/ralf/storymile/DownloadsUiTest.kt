package software.ralf.storymile

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isGreaterThan
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isLessThan
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isTrue
import kotlin.test.Test
import software.ralf.app.platform.robot.composeRobot
import software.ralf.app.platform.robot.robot
import software.ralf.storymile.discovery.DiscoveryRobot
import software.ralf.storymile.downloads.DownloadsRobot
import software.ralf.storymile.tabs.TabsPresenter

class DownloadsUiTest {
  private val uiTestRule = DesktopUiTestRule()

  @Test
  fun `Basic listeners can discover podcasts without seeing download instructions`() {
    uiTestRule.runPhoneRobotTest {
      composeRobot<AppShellRobot> { selectTab(TabsPresenter.Tab.DOWNLOADS) }
      waitUntilAtLeastOneExists(matcher = hasTestTag("downloads-locked"), timeoutMillis = 5_000)
      onNodeWithText("Listen offline").assertIsDisplayed()
      onNodeWithText("Download episodes with Storymile Plus. You can still stream for free.")
        .assertIsDisplayed()
      onNodeWithText("Use the download icon on any episode.").assertDoesNotExist()
      onNodeWithTag("downloads-discover").assertIsDisplayed()
      runOnUiThread { onNodeWithTag("downloads-discover").performClick() }
      waitUntilAtLeastOneExists(matcher = hasTestTag("discovery-screen"), timeoutMillis = 5_000)
      onNodeWithTag("discovery-screen").assertIsDisplayed()
      onNodeWithTag("tab-downloads").assertIsSelected()
    }
  }

  @Test
  fun `discovery stays reachable with large text on a short phone`() {
    uiTestRule.runRobotTest(
      windowSize = DpSize(width = 320.dp, height = 480.dp),
      darkTheme = true,
      fontScale = 2f,
    ) {
      composeRobot<AppShellRobot> { selectTab(TabsPresenter.Tab.DOWNLOADS) }
      waitUntilAtLeastOneExists(matcher = hasTestTag("downloads-locked"), timeoutMillis = 5_000)
      runOnUiThread { onNodeWithTag("downloads-discover").performScrollTo() }
      onNodeWithTag("downloads-discover").assertIsDisplayed()
    }
  }

  @Test
  fun `download labels stay steady as the progress bar advances`() {
    uiTestRule.runPhoneRobotTest {
      composeRobot<AppShellRobot> { selectTab(TabsPresenter.Tab.DOWNLOADS) }
      enablePlus()
      robot<DownloadsRobot> {
        addTransfers()
        advance(bytes = 0L, total = null)
      }
      val bar = hasTestTag("downloads-progress-0")
      waitUntilAtLeastOneExists(
        matcher = bar and hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate),
        timeoutMillis = 5_000,
      )
      onNodeWithText("Downloading").assertIsDisplayed()

      for (percent in listOf(25, 50)) {
        robot<DownloadsRobot> { advance(bytes = percent * 1_000_000L, total = 100_000_000L) }
        val progress = ProgressBarRangeInfo(percent / 100f, 0f..1f)
        waitUntilAtLeastOneExists(
          matcher = bar and hasProgressBarRangeInfo(progress),
          timeoutMillis = 5_000,
        )
        onNodeWithText("Downloading · 100 MB").assertIsDisplayed()
      }
    }
  }

  @Test
  fun `retry cancel and undo affect only the chosen row`() {
    uiTestRule.runPhoneRobotTest {
      composeRobot<AppShellRobot> { selectTab(TabsPresenter.Tab.DOWNLOADS) }
      enablePlus()
      robot<DownloadsRobot> {
        addSamples()
        addTransfers()
      }
      waitUntilAtLeastOneExists(matcher = hasTestTag("downloads-progress-0"), timeoutMillis = 5_000)
      onNodeWithText("Waiting for storage", substring = true).assertIsDisplayed()
      onNodeWithTag("downloads-retry-2").assertDoesNotExist()
      runOnUiThread { onNodeWithTag("downloads-cancel-2").performClick() }
      runOnUiThread { onNodeWithTag("downloads-retry-1").performClick() }
      onNodeWithTag("downloads-retry-1").assertDoesNotExist()
      runOnUiThread { onNodeWithTag("downloads-cancel-1").performClick() }
      onNodeWithTag("downloads-progress-0").assertIsDisplayed()
      runOnUiThread { onNodeWithTag("downloads-delete-1").performClick() }
      onNodeWithText("2 episodes · 73 MB").assertIsDisplayed()
      runOnUiThread { onNodeWithText("Undo").performClick() }
      onNodeWithText("3 episodes · 109.5 MB").assertIsDisplayed()
    }
  }

  @Test
  fun `a guest can sign in and subscribe from episode details then download the episode`() {
    uiTestRule.runPhoneRobotTest {
      composeRobot<AppShellRobot> { selectTab(TabsPresenter.Tab.DOWNLOADS) }
      waitUntilAtLeastOneExists(matcher = hasTestTag("downloads-locked"), timeoutMillis = 5_000)
      runOnUiThread { onNodeWithTag("downloads-discover").performClick() }
      composeRobot<DiscoveryRobot> { seePodcast("quiet-current") }
      runOnUiThread {
        onNodeWithTag("discovery-list").performScrollToNode(hasTestTag("episode-0"))
        onNodeWithTag("episode-0").performClick()
      }
      val action = hasTestTag("episode-details-download")
      val locked = action and hasContentDescription("Download with Storymile Plus")
      val upsell = hasTestTag("download-upsell")
      val signIn = hasTestTag("download-upsell-sign-in")
      val subscribe = hasTestTag("download-upsell-subscribe")
      waitUntilAtLeastOneExists(matcher = locked, timeoutMillis = 5_000)
      runOnUiThread { onNode(locked).performClick() }
      waitUntilAtLeastOneExists(matcher = signIn, timeoutMillis = 5_000)
      runOnUiThread { onNode(signIn).performScrollTo().performClick() }
      waitUntilAtLeastOneExists(matcher = subscribe, timeoutMillis = 5_000)
      runOnUiThread { onNodeWithTag("download-upsell-close").performClick() }
      waitUntilDoesNotExist(matcher = upsell, timeoutMillis = 5_000)

      // A signed-in Basic listener can return to the offer without signing in again.
      runOnUiThread { onNode(locked).performClick() }
      waitUntilAtLeastOneExists(matcher = subscribe, timeoutMillis = 5_000)
      onNode(signIn).assertDoesNotExist()
      runOnUiThread { onNode(subscribe).performScrollTo().performClick() }
      waitUntilDoesNotExist(matcher = upsell, timeoutMillis = 5_000)
      val download = action and hasContentDescription("Download") and isEnabled()
      waitUntilAtLeastOneExists(matcher = download, timeoutMillis = 5_000)
      runOnUiThread { onNode(download).performClick() }
      robot<DownloadsRobot> { advance(18_250_000L) }
      waitUntilAtLeastOneExists(
        matcher = action and hasContentDescription("Cancel download"),
        timeoutMillis = 5_000,
      )
      robot<DownloadsRobot> { completePending() }
      val completed = action and hasContentDescription("Downloaded")
      waitUntilAtLeastOneExists(matcher = completed, timeoutMillis = 5_000)
      onNode(completed).assertIsNotEnabled()
      composeRobot<AppShellRobot> {
        selectTab(TabsPresenter.Tab.HOME)
        selectTab(TabsPresenter.Tab.DOWNLOADS)
      }
      val episode = hasTestTag("downloads-episode-0")
      onAllNodes(hasAnyAncestor(episode) and hasClickAction()).assertCountEquals(1)
      onNodeWithTag("downloads-delete-0").assertIsDisplayed()
      runOnUiThread { onNode(episode).performClick() }
      waitUntilAtLeastOneExists(matcher = completed, timeoutMillis = 5_000)
    }
  }

  @Test
  fun `download options keep the queue preference across collapse and the first download`() {
    uiTestRule.runPhoneRobotTest {
      composeRobot<AppShellRobot> { selectTab(TabsPresenter.Tab.DOWNLOADS) }
      waitUntilAtLeastOneExists(matcher = hasTestTag("downloads-locked"), timeoutMillis = 5_000)
      val options = onNodeWithTag("downloads-options")
      options.assertDoesNotExist()
      enablePlus()
      val toggle = onNodeWithTag("downloads-automatic-queue")
      toggle.assertDoesNotExist()
      runOnUiThread { options.performClick() }
      toggle.assertIsDisplayed().assertIsOff()
      runOnUiThread { toggle.performClick() }
      toggle.assertIsOn()
      options.performSemanticsAction(SemanticsActions.Collapse)
      toggle.assertDoesNotExist()
      options.performSemanticsAction(SemanticsActions.Expand)
      toggle.assertIsOn()
      robot<DownloadsRobot> { addSamples() }
      waitUntilAtLeastOneExists(matcher = hasTestTag("downloads-delete-0"), timeoutMillis = 5_000)
      toggle.assertIsDisplayed().assertIsOn()
      runOnUiThread { toggle.performClick() }
      toggle.assertIsOff()
      onNodeWithText("3 episodes · 109.5 MB").assertIsDisplayed()
    }
  }

  @Test
  fun `expanded download options and discovery remain reachable with large text`() {
    val size = mutableStateOf(DesktopWindowSizes.phone)
    uiTestRule.runRobotTest(
      windowSize = DesktopWindowSizes.phone,
      contentSize = size,
      fontScale = 2f,
    ) {
      composeRobot<AppShellRobot> { selectTab(TabsPresenter.Tab.DOWNLOADS) }
      enablePlus()
      runOnIdle { size.value = DpSize(width = 320.dp, height = 480.dp) }
      onNodeWithTag("downloads-options").performScrollTo().performClick()
      val toggle = onNodeWithTag("downloads-automatic-queue")
      toggle.performScrollTo().assertIsDisplayed().performClick()
      toggle.assertIsOn()
      onNodeWithTag("downloads-discover").performScrollTo().assertIsDisplayed().performClick()
      waitUntilAtLeastOneExists(matcher = hasTestTag("discovery-screen"), timeoutMillis = 5_000)
    }
  }

  @Test
  fun `Settings and Downloads share the automatic queue switch`() {
    uiTestRule.runPhoneRobotTest {
      composeRobot<AppShellRobot> { selectTab(TabsPresenter.Tab.DOWNLOADS) }
      enablePlus()
      val options = onNodeWithTag("downloads-options")
      runOnUiThread { options.performClick() }
      val toggle = onNodeWithTag("downloads-automatic-queue")
      runOnUiThread { toggle.performClick() }
      runOnUiThread { options.performClick() }
      runOnUiThread { onNodeWithTag("tab-profile").performClick() }

      val setting = hasTestTag("settings-automatic-queue")
      waitUntilAtLeastOneExists(matcher = setting, timeoutMillis = 5_000)
      runOnUiThread { onNode(setting).performScrollTo() }
      onNode(setting).assertIsDisplayed().assertIsOn()
      runOnUiThread { onNode(setting).performClick() }
      onNode(setting).assertIsOff()

      returnToDownloads()
      runOnUiThread { options.performClick() }
      toggle.assertIsOff()
    }
  }

  @Test
  fun `empty downloads fits phone tablet and desktop in both themes`() {
    listOf(
        DesktopWindowSizes.phone,
        DpSize(800.dp, 1100.dp),
        DesktopWindowSizes.tablet,
        DesktopWindowSizes.desktop,
      )
      .forEach { size ->
        listOf(false, true).forEach { darkTheme ->
          uiTestRule.runRobotTest(windowSize = size, darkTheme = darkTheme) {
            composeRobot<AppShellRobot> { selectTab(TabsPresenter.Tab.DOWNLOADS) }
            enablePlus()
            assertDownloadsFits()
            onNodeWithTag("app-shell")
              .captureToImage()
              .saveScreenshot(
                "downloads-${size.width.value.toInt()}-${if (darkTheme) "dark" else "light"}",
              )
            runOnUiThread { onNodeWithTag("downloads-discover").performClick() }
            waitUntilAtLeastOneExists(
              matcher = hasTestTag("discovery-screen"),
              timeoutMillis = 5_000,
            )
            onNodeWithTag("discovery-screen").assertIsDisplayed()
            onNodeWithTag("tab-downloads").assertIsSelected()
          }
        }
      }
  }

  @Test
  fun `resizing shrinks the illustration and keeps downloads visible without scrolling`() {
    val size = mutableStateOf(DesktopWindowSizes.phone)
    uiTestRule.runRobotTest(windowSize = DesktopWindowSizes.desktop, contentSize = size) {
      composeRobot<AppShellRobot> { selectTab(TabsPresenter.Tab.DOWNLOADS) }
      enablePlus()
      val tallIllustration = assertDownloadsFits()
      listOf(
          DpSize(320.dp, 480.dp),
          DpSize(480.dp, 559.dp),
          DpSize(480.dp, 680.dp),
          DpSize(480.dp, 681.dp),
          DpSize(480.dp, 600.dp),
          DpSize(900.dp, 400.dp),
          DpSize(1200.dp, 300.dp),
          DesktopWindowSizes.phone,
        )
        .forEach { next ->
          runOnIdle { size.value = next }
          val illustration = assertDownloadsFits()
          if (next == DpSize(320.dp, 480.dp)) {
            // Leave space for a second line of hint text on platforms with wider glyphs.
            assertThat(illustration).isGreaterThanOrEqualTo(24.dp)
            assertThat(illustration).isLessThan(tallIllustration)
          }
        }
    }
  }

  /** Exercise the actual profile gate without bypassing the account controls in fake mode. */
  private fun ComposeUiTest.enablePlus() {
    runOnUiThread { onNodeWithTag("tab-profile").performClick() }
    val signIn = hasText("Sign in to sync") and hasClickAction()
    waitUntilAtLeastOneExists(matcher = signIn, timeoutMillis = 5_000)
    runOnUiThread { onNode(signIn).performTouchInput { longClick() } }
    val basic = hasText("Basic") and hasText("Sign out")
    waitUntilAtLeastOneExists(matcher = basic, timeoutMillis = 5_000)
    runOnUiThread { onNode(basic).performTouchInput { longClick() } }
    waitUntilAtLeastOneExists(
      matcher = hasText("Plus") and hasText("Sign out"),
      timeoutMillis = 5_000,
    )
    returnToDownloads()
  }

  private fun ComposeUiTest.returnToDownloads() {
    runOnUiThread {
      onNode(hasContentDescription("Back") and hasAnyAncestor(hasTestTag("settings-screen")))
        .performClick()
    }
    waitUntilAtLeastOneExists(matcher = hasTestTag("downloads-empty"), timeoutMillis = 5_000)
    waitUntilAtLeastOneExists(matcher = hasTestTag("downloads-options"), timeoutMillis = 5_000)
  }

  private fun ComposeUiTest.assertDownloadsFits(): Dp {
    onNodeWithTag("tab-downloads").assertIsSelected()
    onNodeWithTag("downloads-empty").assertIsDisplayed()
    val screen = onNodeWithTag("downloads-screen").assertIsDisplayed().getUnclippedBoundsInRoot()
    val descendants = hasAnyAncestor(hasTestTag("downloads-screen"))
    onAllNodes(
        descendants and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
        useUnmergedTree = true,
      )
      .fetchSemanticsNodes()
      .forEach { node ->
        assertThat(node.config[SemanticsProperties.VerticalScrollAxisRange].maxValue())
          .isEqualTo(0f)
      }
    val textNodes =
      listOf(
          "Downloads",
          "0 episodes · 0 B",
          "Options",
          "Listen anywhere",
          "Download episodes to listen without a connection.",
          "Discover podcasts",
          "Use the download icon on any episode.",
        )
        .map { onNode(hasText(it) and descendants, useUnmergedTree = true) }
    textNodes.forEach { node ->
      val layouts = mutableListOf<TextLayoutResult>()
      node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
        assertThat(it(layouts)).isTrue()
      }
      val layout = layouts.single()
      assertThat(layout.didOverflowHeight, name = "${layout.layoutInput.text} in $screen").isFalse()
    }
    val illustration = onNodeWithTag("downloads-illustration", useUnmergedTree = true)
    (textNodes + illustration + onNodeWithTag("downloads-discover")).forEach { node ->
      val bounds = node.assertIsDisplayed().getUnclippedBoundsInRoot()
      assertThat(bounds.left).isGreaterThanOrEqualTo(screen.left)
      assertThat(bounds.top).isGreaterThanOrEqualTo(screen.top)
      assertThat(bounds.right).isLessThanOrEqualTo(screen.right)
      assertThat(bounds.bottom).isLessThanOrEqualTo(screen.bottom)
    }
    val bounds = illustration.getUnclippedBoundsInRoot()
    assertThat(bounds.right - bounds.left).isGreaterThan(0.dp)
    assertThat(bounds.right - bounds.left).isEqualTo(bounds.bottom - bounds.top)
    return bounds.right - bounds.left
  }
}
