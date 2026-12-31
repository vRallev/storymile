package software.ralf.storymile

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThanOrEqualTo
import assertk.assertions.isNotEqualTo
import assertk.assertions.isTrue
import kotlin.test.Test
import software.ralf.app.platform.robot.composeRobot
import software.ralf.app.platform.robot.robot
import software.ralf.storymile.discovery.DiscoveryRobot
import software.ralf.storymile.downloads.DownloadsRobot
import software.ralf.storymile.tabs.TabsPresenter.Tab
import software.ralf.storymile.theme.StorymileColorSchemes

class SettingsUiTest {
  @Test
  fun `retained downloads count toward storage and require confirmation to delete without Plus`() {
    DesktopUiTestRule().runRobotTest(windowSize = DesktopWindowSizes.desktop) {
      robot<DownloadsRobot> { addSamples() }
      runOnUiThread { onNodeWithTag("tab-profile").performClick() }
      val section = hasText("Downloads") and hasAnyAncestor(hasTestTag("settings-sections"))
      waitUntilAtLeastOneExists(matcher = section, timeoutMillis = 5_000)
      runOnUiThread { onNode(section).performClick() }
      onNodeWithTag("settings-wifi-only").assertDoesNotExist()
      onNodeWithTag("settings-automatic-queue").assertDoesNotExist()
      onNodeWithText("109.5 MB").assertIsDisplayed()
      val delete = onNodeWithTag("settings-delete-downloads")
      runOnUiThread { delete.performClick() }
      waitUntilAtLeastOneExists(matcher = hasText("Cancel"), timeoutMillis = 5_000)
      runOnUiThread { onNodeWithText("Cancel").performClick() }
      waitUntilDoesNotExist(matcher = hasText("Cancel"), timeoutMillis = 5_000)
      onNodeWithText("109.5 MB").assertIsDisplayed()

      runOnUiThread { delete.performClick() }
      waitUntilAtLeastOneExists(matcher = hasText("Delete"), timeoutMillis = 5_000)
      runOnUiThread { onNodeWithText("Delete").performClick() }
      waitUntilAtLeastOneExists(matcher = hasText("0 B"), timeoutMillis = 5_000)
      delete.assertDoesNotExist()
    }
  }

  @Test
  fun `playback sliders start collapsed and the speed editor stays open across layouts`() {
    val size = mutableStateOf(DesktopWindowSizes.phone)
    DesktopUiTestRule().runRobotTest(windowSize = DesktopWindowSizes.desktop, contentSize = size) {
      runOnUiThread { onNodeWithTag("tab-profile").performClick() }
      val row = hasTestTag("settings-default-speed")
      waitUntilAtLeastOneExists(matcher = row, timeoutMillis = 5_000)
      fun awaitSpeed(value: String) {
        waitUntilAtLeastOneExists(
          matcher = hasText(value) and (row or hasAnyAncestor(row)),
          timeoutMillis = 5_000,
        )
      }

      onNode(row).assertTextContains("1.0×")
      onNodeWithTag("settings-skip-interval").assertTextContains("15 seconds")
      onNodeWithTag("settings-rewind-on-resume").assertTextContains("0 seconds")
      val slider = onNode(hasContentDescription("Playback speed"))
      slider.assertDoesNotExist()
      onNode(hasContentDescription("Skip interval")).assertDoesNotExist()
      onNode(hasContentDescription("Rewind on resume")).assertDoesNotExist()

      runOnUiThread { onNode(row).performClick() }
      slider.assertIsDisplayed()
      val increase = onNode(hasContentDescription("Increase playback speed")).assertIsDisplayed()
      val decrease = onNode(hasContentDescription("Decrease playback speed")).assertIsDisplayed()
      onNodeWithTag("settings-screen").captureToImage().saveScreenshot("settings-playback-speed")

      slider.performSemanticsAction(SemanticsActions.SetProgress) { assertThat(it(1.2f)).isTrue() }
      awaitSpeed("1.2×")

      slider.performSemanticsAction(SemanticsActions.SetProgress) { assertThat(it(2f)).isTrue() }
      awaitSpeed("2.0×")
      increase.assertIsNotEnabled()
      runOnUiThread { decrease.performClick() }
      awaitSpeed("1.9×")

      runOnIdle { size.value = DesktopWindowSizes.desktop }
      slider.assertIsDisplayed()
      awaitSpeed("1.9×")
      slider.performSemanticsAction(SemanticsActions.SetProgress) { assertThat(it(0.5f)).isTrue() }
      awaitSpeed("0.5×")
      decrease.assertIsNotEnabled()
      runOnUiThread { increase.performClick() }
      awaitSpeed("0.6×")

      val help = onNodeWithText("Applies to shows without a custom speed.")
      help.assertIsDisplayed()
      onNode(row).performSemanticsAction(SemanticsActions.Collapse)
      help.assertDoesNotExist()
      slider.assertDoesNotExist()
      onNode(row).assertTextContains("0.6×")
      onNode(row).performSemanticsAction(SemanticsActions.Expand)
      runOnIdle { size.value = DesktopWindowSizes.phone }
      slider.assertIsDisplayed()
      awaitSpeed("0.6×")
    }
  }

  @Test
  fun `rewind on resume changes in five-second steps without changing the skip interval`() {
    val size = mutableStateOf(DesktopWindowSizes.phone)
    DesktopUiTestRule().runRobotTest(windowSize = DesktopWindowSizes.desktop, contentSize = size) {
      runOnUiThread { onNodeWithTag("tab-profile").performClick() }
      val row = hasTestTag("settings-rewind-on-resume")
      val slider = onNode(hasContentDescription("Rewind on resume"))
      val decrease = onNode(hasContentDescription("Decrease rewind on resume"))
      val increase = onNode(hasContentDescription("Increase rewind on resume"))

      fun awaitRewind(seconds: Int) {
        val label = "$seconds seconds"
        waitUntilAtLeastOneExists(
          matcher = hasText(label) and (row or hasAnyAncestor(row)),
          timeoutMillis = 5_000,
        )
        assertThat(slider.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
          .isEqualTo(label)
      }

      waitUntilAtLeastOneExists(matcher = row, timeoutMillis = 5_000)
      runOnUiThread { onNode(row).performScrollTo().performClick() }
      awaitRewind(0)
      runOnUiThread { slider.performScrollTo() }
      decrease.assertIsNotEnabled()
      for (seconds in 5..30 step 5) {
        runOnUiThread { increase.performClick() }
        awaitRewind(seconds)
      }
      increase.assertIsNotEnabled()
      slider.performTouchInput { click() }
      awaitRewind(15)
      runOnUiThread { decrease.performClick() }
      awaitRewind(10)

      runOnIdle { size.value = DesktopWindowSizes.desktop }
      val skip = onNodeWithTag("settings-skip-interval")
      runOnUiThread { skip.performClick() }
      onNode(hasContentDescription("Skip interval"))
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "15 seconds"))
      // Opening or closing another slider leaves the rewind editor and its value intact.
      awaitRewind(10)
      runOnUiThread { skip.performClick() }
      onNode(hasContentDescription("Skip interval")).assertDoesNotExist()
      slider.assertIsDisplayed()
    }
  }

  @Test
  fun `account long presses cycle through Basic and Plus and keep the Discovery search`() {
    DesktopUiTestRule().runPhoneRobotTest {
      composeRobot<DiscoveryRobot> {
        discover()
        search("Field")
      }

      runOnUiThread { onNodeWithTag("tab-profile").performClick() }
      val settings = hasTestTag("settings-screen")
      waitUntilAtLeastOneExists(matcher = settings, timeoutMillis = 5_000)
      onNodeWithTag("settings-overview").assertIsDisplayed()
      onNodeWithTag("settings-detail").assertDoesNotExist()
      onNodeWithTag("discovery-screen").assertDoesNotExist()

      val signInRow = hasText("Sign in to sync") and hasClickAction()
      val signIn = onNode(signInRow).assertIsDisplayed()
      runOnUiThread { signIn.performClick() }
      signIn.assertIsDisplayed()

      val signedIn = hasText("Fake user") and hasText("Sign out")
      val basic = signedIn and hasText("Basic")
      val plus = signedIn and hasText("Plus")
      runOnUiThread { signIn.performTouchInput { longClick() } }
      waitUntilAtLeastOneExists(matcher = basic, timeoutMillis = 5_000)
      runOnUiThread {
        onNode(hasContentDescription("Back") and hasAnyAncestor(settings)).performClick()
      }
      composeRobot<DiscoveryRobot> { seeQuery("Field") }
      onNode(settings).assertDoesNotExist()

      runOnUiThread { onNodeWithTag("tab-profile").performClick() }
      waitUntilAtLeastOneExists(matcher = basic, timeoutMillis = 5_000)
      runOnUiThread { onNode(basic).performTouchInput { longClick() } }
      waitUntilAtLeastOneExists(matcher = plus, timeoutMillis = 5_000)
      chooseSignOutAction(account = plus, action = hasText("Cancel"))
      onNode(plus).assertIsDisplayed()

      runOnUiThread { onNode(plus).performTouchInput { longClick() } }
      waitUntilAtLeastOneExists(matcher = signInRow, timeoutMillis = 5_000)

      // Signing in again starts at Basic. A tap still offers the profile retention choices.
      runOnUiThread { signIn.performTouchInput { longClick() } }
      waitUntilAtLeastOneExists(matcher = basic, timeoutMillis = 5_000)
      chooseSignOutAction(account = basic, action = hasTestTag("sign-out-keep-data"))
      waitUntilAtLeastOneExists(matcher = signInRow, timeoutMillis = 5_000)

      runOnUiThread {
        onNode(hasContentDescription("Back") and hasAnyAncestor(settings)).performClick()
      }
      composeRobot<DiscoveryRobot> { seeQuery("Field") }
    }
  }

  @Test
  fun `deleting data on sign-out opens a fresh guest profile`() {
    DesktopUiTestRule().runPhoneRobotTest {
      val settings = hasTestTag("settings-screen")
      val signIn = hasText("Sign in to sync") and hasClickAction()
      val signOut = hasText("Fake user") and hasText("Sign out")
      runOnUiThread { onNodeWithTag("tab-profile").performClick() }
      waitUntilAtLeastOneExists(matcher = signIn, timeoutMillis = 5_000)
      runOnUiThread { onNode(signIn).performTouchInput { longClick() } }
      waitUntilAtLeastOneExists(matcher = signOut, timeoutMillis = 5_000)

      chooseSignOutAction(account = signOut, action = hasTestTag("sign-out-delete-data"))
      waitUntilDoesNotExist(matcher = settings, timeoutMillis = 5_000)

      runOnUiThread { onNodeWithTag("tab-profile").performClick() }
      waitUntilAtLeastOneExists(matcher = signIn, timeoutMillis = 5_000)
      onNode(signOut).assertDoesNotExist()
    }
  }

  /** Waits for the sign-out dialog to close before the next interaction with Settings. */
  private fun ComposeUiTest.chooseSignOutAction(
    account: SemanticsMatcher,
    action: SemanticsMatcher,
  ) {
    runOnUiThread { onNode(account).performClick() }
    // The account click can return before the presenter publishes the dialog.
    waitUntilAtLeastOneExists(matcher = action, timeoutMillis = 5_000)
    onNodeWithText("Sign out?").assertIsDisplayed()
    runOnUiThread { onNode(action).performClick() }
    waitUntilDoesNotExist(matcher = action, timeoutMillis = 5_000)
  }

  @Test
  fun `grouped settings row hover follows the card outline`() {
    DesktopUiTestRule().runPhoneRobotTest(darkTheme = true) {
      runOnUiThread { onNodeWithTag("tab-profile").performClick() }
      val notifications = hasText("Notifications") and hasClickAction()
      waitUntilAtLeastOneExists(matcher = notifications, timeoutMillis = 5_000)
      val row = onNode(notifications)
      runOnUiThread { onNodeWithText("Privacy").performScrollTo() }
      val beforeHover = row.captureToImage().toPixelMap()

      runOnUiThread { row.performMouseInput { moveTo(center) } }
      mainClock.advanceTimeBy(64)
      waitForIdle()
      val onHover = row.captureToImage().toPixelMap()

      // The highlight reaches the inside corner by the divider and stays within the card outline.
      val bottom = beforeHover.height - 4
      assertThat(onHover[4, bottom]).isNotEqualTo(beforeHover[4, bottom])
      assertThat(onHover[1, 1]).isEqualTo(beforeHover[1, 1])
    }
  }

  @Test
  fun `theme choices change app colors and System follows the host appearance`() {
    val systemDarkTheme = mutableStateOf<Boolean?>(false)
    DesktopUiTestRule().runRobotTest(
      windowSize = DesktopWindowSizes.phone,
      darkTheme = systemDarkTheme,
    ) {
      val settings = hasTestTag("settings-screen")
      val segments = hasAnyAncestor(hasTestTag("settings-theme-segments"))

      fun assertBackground(color: Color) {
        val pixels = onNode(settings).captureToImage().toPixelMap()
        // Sample the side gutter beyond the Settings cards.
        assertThat(pixels[1, pixels.height / 2]).isEqualTo(color)
      }

      fun chooseTheme(current: String, choice: String) {
        waitUntilAtLeastOneExists(matcher = segments and hasText(current), timeoutMillis = 5_000)
        onNode(segments and hasText(current)).assertIsSelected()
        val option = segments and hasText(choice)
        runOnUiThread { onNode(option).performScrollTo().performClick() }
        waitUntilAtLeastOneExists(matcher = option and isSelected(), timeoutMillis = 5_000)
      }

      runOnUiThread { onNodeWithTag("tab-profile").performClick() }
      waitUntilAtLeastOneExists(matcher = settings, timeoutMillis = 5_000)
      assertBackground(StorymileColorSchemes.paperTide.background)

      chooseTheme(current = "System", choice = "Dark")
      assertBackground(StorymileColorSchemes.harborNight.background)

      runOnIdle { systemDarkTheme.value = true }
      chooseTheme(current = "Dark", choice = "Light")
      assertBackground(StorymileColorSchemes.paperTide.background)

      runOnUiThread {
        onNode(hasContentDescription("Back") and hasAnyAncestor(settings)).performClick()
      }
      onNode(settings).assertDoesNotExist()
      runOnUiThread { onNodeWithTag("tab-profile").performClick() }
      chooseTheme(current = "Light", choice = "System")
      assertBackground(StorymileColorSchemes.harborNight.background)

      runOnIdle { systemDarkTheme.value = false }
      assertBackground(StorymileColorSchemes.paperTide.background)
    }
  }

  @Test
  fun `theme choices adapt to the available width and keep the selection`() {
    val wide = DpSize(width = 1000.dp, height = 480.dp)
    val size = mutableStateOf(DpSize(width = 320.dp, height = 1000.dp))
    DesktopUiTestRule().runRobotTest(
      windowSize = DpSize(width = 1000.dp, height = 1000.dp),
      contentSize = size,
      fontScale = 2f,
    ) {
      runOnUiThread { onNodeWithTag("tab-profile").performClick() }
      val rows = hasTestTag("settings-theme-radio-rows")
      waitUntilAtLeastOneExists(matcher = rows, timeoutMillis = 5_000)
      runOnUiThread { onNode(rows).performScrollTo() }
      onNodeWithTag("settings-theme-segments").assertDoesNotExist()

      val radioButtons =
        hasAnyAncestor(rows) and
          SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
      val system = onNode(radioButtons and hasText("System")).assertIsSelected().assertIsDisplayed()
      val light = onNode(radioButtons and hasText("Light")).assertIsDisplayed()
      val dark = radioButtons and hasText("Dark")
      val darkOption = onNode(dark).assertIsDisplayed()
      assertThat(system.getUnclippedBoundsInRoot().bottom)
        .isLessThanOrEqualTo(light.getUnclippedBoundsInRoot().top)
      assertThat(light.getUnclippedBoundsInRoot().bottom)
        .isLessThanOrEqualTo(darkOption.getUnclippedBoundsInRoot().top)

      runOnUiThread { darkOption.performClick() }
      waitUntilAtLeastOneExists(matcher = dark and isSelected(), timeoutMillis = 5_000)
      system.assertIsNotSelected()

      runOnIdle { size.value = wide }
      val segments = hasTestTag("settings-theme-segments")
      val darkSegment = hasAnyAncestor(segments) and hasText("Dark") and isSelected()
      waitUntilAtLeastOneExists(matcher = darkSegment, timeoutMillis = 5_000)
      runOnUiThread { onNode(darkSegment).performScrollTo() }
      onNode(darkSegment).assertIsDisplayed()
      onNode(rows).assertDoesNotExist()
    }
  }

  @Test
  fun `wide settings switches sections and restores the selection after resizing`() {
    val size = mutableStateOf(DesktopWindowSizes.desktop)
    DesktopUiTestRule(withEpisodes = true).runRobotTest(
      windowSize = DesktopWindowSizes.desktop,
      contentSize = size,
      darkTheme = true,
    ) {
      composeRobot<AppShellRobot> { openPlayback() }
      val expandedPlayer = hasTestTag("playback-screen")
      runOnUiThread {
        onNode(hasContentDescription("Profile") and hasAnyAncestor(expandedPlayer)).performClick()
      }
      waitUntilAtLeastOneExists(matcher = hasTestTag("settings-screen"), timeoutMillis = 5_000)
      onNode(expandedPlayer).assertDoesNotExist()
      onNodeWithTag("playback").assertIsDisplayed()

      val sections = onNodeWithTag("settings-sections")
      val detail = onNodeWithTag("settings-detail")
      for (wideSize in listOf(DesktopWindowSizes.desktop, DesktopWindowSizes.tablet)) {
        runOnIdle { size.value = wideSize }
        assertThat(sections.assertIsDisplayed().getUnclippedBoundsInRoot().right)
          .isLessThanOrEqualTo(detail.assertIsDisplayed().getUnclippedBoundsInRoot().left)
      }

      val inSections = hasAnyAncestor(hasTestTag("settings-sections"))
      val inDetail = hasAnyAncestor(hasTestTag("settings-detail"))
      onNode(hasText("Playback") and inSections).assertIsSelected()
      onNode(hasText("Rewind on resume") and inDetail).assertIsDisplayed()
      for ((category, setting) in
        listOf(
          "Downloads" to "Storage used",
          "Notifications" to "No settings available yet.",
          "Privacy" to "No settings available yet.",
        )) {
        val item = onNode(hasText(category) and inSections)
        runOnUiThread { item.performScrollTo().performClick() }
        item.assertIsSelected()
        onNode(hasText(category) and inDetail).assertIsDisplayed()
        onNode(hasText(setting) and inDetail).assertIsDisplayed()
      }

      val appearance = onNode(hasText("Appearance") and inSections)
      val themeTitle = onNode(hasText("Theme") and inDetail)
      runOnUiThread { appearance.performScrollTo().performClick() }
      appearance.assertIsSelected()
      themeTitle
        .assertIsDisplayed()
        .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
      onNode(hasText("Appearance") and inDetail).assertDoesNotExist()

      runOnIdle { size.value = DesktopWindowSizes.phone }
      onNodeWithTag("settings-overview").assertIsDisplayed()
      detail.assertDoesNotExist()
      val rewind = onNodeWithTag("settings-rewind-on-resume")
      runOnUiThread { rewind.performScrollTo() }
      rewind.assertIsDisplayed()
      runOnUiThread { onNodeWithText("Theme").performScrollTo() }
      onNodeWithText("Theme").assertIsDisplayed()

      runOnIdle { size.value = DesktopWindowSizes.tablet }
      appearance.assertIsSelected()
      themeTitle.assertIsDisplayed()

      composeRobot<AppShellRobot> { selectTab(Tab.DOWNLOADS) }
      onNodeWithTag("settings-screen").assertDoesNotExist()
      onNodeWithTag("playback").assertIsDisplayed()
    }
  }
}
