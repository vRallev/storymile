package software.ralf.storymile.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.GppGood
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SdStorage
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import software.ralf.app.platform.inject.ContributesRenderer
import software.ralf.app.platform.renderer.ComposeRenderer
import software.ralf.app.platform.renderer.Render
import software.ralf.storymile.design.PaneDivider
import software.ralf.storymile.design.PlaybackSpeedEditor
import software.ralf.storymile.design.SteppedSlider
import software.ralf.storymile.design.TitleBar
import software.ralf.storymile.downloads.DownloadSizeFormatter
import software.ralf.storymile.player.PlaybackSpeed
import software.ralf.storymile.settings.SettingsPresenterImpl.Section
import software.ralf.storymile.settings.impl.generated.resources.Res
import software.ralf.storymile.settings.impl.generated.resources.account
import software.ralf.storymile.settings.impl.generated.resources.adjust_times_for_speed
import software.ralf.storymile.settings.impl.generated.resources.adjust_times_for_speed_description
import software.ralf.storymile.settings.impl.generated.resources.appearance
import software.ralf.storymile.settings.impl.generated.resources.automatic_queue
import software.ralf.storymile.settings.impl.generated.resources.automatic_queue_description
import software.ralf.storymile.settings.impl.generated.resources.basic
import software.ralf.storymile.settings.impl.generated.resources.decrease_rewind_on_resume
import software.ralf.storymile.settings.impl.generated.resources.decrease_skip_interval
import software.ralf.storymile.settings.impl.generated.resources.default_speed
import software.ralf.storymile.settings.impl.generated.resources.default_speed_description
import software.ralf.storymile.settings.impl.generated.resources.delete_all_downloads
import software.ralf.storymile.settings.impl.generated.resources.delete_downloads_cancel
import software.ralf.storymile.settings.impl.generated.resources.delete_downloads_confirm
import software.ralf.storymile.settings.impl.generated.resources.delete_downloads_description
import software.ralf.storymile.settings.impl.generated.resources.delete_downloads_question
import software.ralf.storymile.settings.impl.generated.resources.download_locked
import software.ralf.storymile.settings.impl.generated.resources.download_preferences_error
import software.ralf.storymile.settings.impl.generated.resources.download_storage
import software.ralf.storymile.settings.impl.generated.resources.download_storage_error
import software.ralf.storymile.settings.impl.generated.resources.downloads
import software.ralf.storymile.settings.impl.generated.resources.fake_user
import software.ralf.storymile.settings.impl.generated.resources.guest
import software.ralf.storymile.settings.impl.generated.resources.increase_rewind_on_resume
import software.ralf.storymile.settings.impl.generated.resources.increase_skip_interval
import software.ralf.storymile.settings.impl.generated.resources.interval_seconds
import software.ralf.storymile.settings.impl.generated.resources.interval_seconds_short
import software.ralf.storymile.settings.impl.generated.resources.no_settings_available
import software.ralf.storymile.settings.impl.generated.resources.notifications
import software.ralf.storymile.settings.impl.generated.resources.playback
import software.ralf.storymile.settings.impl.generated.resources.plus
import software.ralf.storymile.settings.impl.generated.resources.privacy
import software.ralf.storymile.settings.impl.generated.resources.rewind_on_resume
import software.ralf.storymile.settings.impl.generated.resources.rewind_on_resume_description
import software.ralf.storymile.settings.impl.generated.resources.settings
import software.ralf.storymile.settings.impl.generated.resources.sign_in_to_sync
import software.ralf.storymile.settings.impl.generated.resources.sign_out
import software.ralf.storymile.settings.impl.generated.resources.skip_interval
import software.ralf.storymile.settings.impl.generated.resources.skip_interval_description
import software.ralf.storymile.settings.impl.generated.resources.theme
import software.ralf.storymile.settings.impl.generated.resources.theme_dark
import software.ralf.storymile.settings.impl.generated.resources.theme_light
import software.ralf.storymile.settings.impl.generated.resources.theme_system
import software.ralf.storymile.settings.impl.generated.resources.wifi_only
import software.ralf.storymile.settings.impl.generated.resources.wifi_only_description
import software.ralf.storymile.theme.AppTheme
import software.ralf.storymile.theme.ThemeMode
import software.ralf.storymile.user.SubscriptionTier

@ContributesRenderer
class SettingsRenderer : ComposeRenderer<SettingsPresenterImpl.Model>() {
  private val downloadSizeFormatter = DownloadSizeFormatter()

  private val ThemeMode.titleResource: StringResource
    get() =
      when (this) {
        ThemeMode.SYSTEM -> Res.string.theme_system
        ThemeMode.LIGHT -> Res.string.theme_light
        ThemeMode.DARK -> Res.string.theme_dark
      }

  @Composable
  override fun Compose(model: SettingsPresenterImpl.Model, modifier: Modifier) {
    val overviewScroll = rememberScrollState()
    val sectionsScroll = rememberScrollState()
    val detailScroll = key(model.selectedSection) { rememberScrollState() }
    // Keep open editors when Playback moves between the overview and the detail pane.
    val playback = remember {
      movableContentOf<SettingsPresenterImpl.Model, Boolean> { current, detailed ->
        Playback(model = current, detailed = detailed)
      }
    }
    BoxWithConstraints(modifier.fillMaxSize().testTag("settings-screen")) {
      val wide = maxWidth / LocalDensity.current.fontScale >= 760.dp
      val sidePadding = if (maxWidth < 600.dp) 20.dp else 32.dp
      Column(Modifier.fillMaxSize()) {
        TitleBar(title = stringResource(Res.string.settings), onBack = model.onBack)
        if (wide) {
          Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = sidePadding),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
          ) {
            Column(
              modifier =
                Modifier.weight(0.85f)
                  .fillMaxHeight()
                  .verticalScroll(sectionsScroll)
                  .testTag("settings-sections")
                  .padding(vertical = 16.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Account(model)
              Section.entries
                .filter { it != Section.DOWNLOADS || model.downloads != null }
                .forEach { section ->
                  SectionRow(section = section, selected = model.selectedSection == section) {
                    model.onSelectSection(section)
                  }
                }
            }
            PaneDivider()
            Column(
              Modifier.weight(1.35f)
                .fillMaxHeight()
                .verticalScroll(detailScroll)
                .testTag("settings-detail")
                .padding(vertical = 16.dp),
            ) {
              when (model.selectedSection) {
                Section.PLAYBACK -> playback(model, true)
                Section.DOWNLOADS -> model.downloads?.let { Downloads(it) }
                Section.APPEARANCE ->
                  Appearance(
                    themeMode = model.themeMode,
                    onSelectThemeMode = model.onSelectThemeMode,
                  )
                Section.NOTIFICATIONS -> EmptySection(stringResource(Res.string.notifications))
                Section.PRIVACY -> EmptySection(stringResource(Res.string.privacy))
              }
            }
          }
        } else {
          Column(
            modifier =
              Modifier.fillMaxSize()
                .verticalScroll(overviewScroll)
                .testTag("settings-overview")
                .padding(horizontal = sidePadding, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Account(model)
            playback(model, false)
            model.downloads?.let { Downloads(it) }
            Appearance(themeMode = model.themeMode, onSelectThemeMode = model.onSelectThemeMode)
            Group {
              SectionRow(Section.NOTIFICATIONS)
              Divider()
              SectionRow(Section.PRIVACY)
            }
          }
        }
      }
    }
    model.signOutDialog?.let { Render(model = it, modifier = Modifier) }
  }

  @Composable
  private fun Account(model: SettingsPresenterImpl.Model) {
    val (title, action) =
      if (model.signedInTier == null) {
        Res.string.guest to Res.string.sign_in_to_sync
      } else {
        Res.string.fake_user to Res.string.sign_out
      }
    Group(title = stringResource(Res.string.account)) {
      SettingRow(
        title = stringResource(title),
        icon = Icons.Filled.AccountCircle,
        description =
          when (model.signedInTier) {
            null -> null
            SubscriptionTier.BASIC -> stringResource(Res.string.basic)
            SubscriptionTier.PLUS -> stringResource(Res.string.plus)
          },
        value = stringResource(action),
        onLongClick = model.onAccountLongClick,
        onClick = model.onAccountClick,
      )
    }
  }

  @Composable
  private fun Playback(model: SettingsPresenterImpl.Model, detailed: Boolean) {
    Group(title = stringResource(Res.string.playback)) {
      SliderSetting(
        title = stringResource(Res.string.default_speed),
        icon = Icons.Outlined.Speed,
        value = PlaybackSpeed.format(model.defaultSpeed),
        description = stringResource(Res.string.default_speed_description),
        modifier = Modifier.testTag("settings-default-speed"),
      ) {
        PlaybackSpeedEditor(
          speed = model.defaultSpeed,
          rates = PlaybackSpeed.rates,
          formatSpeed = { PlaybackSpeed.format(it) },
          onSpeedChange = model.onSelectDefaultSpeed,
        )
      }
      Divider()
      SettingRow(
        title = stringResource(Res.string.adjust_times_for_speed),
        icon = Icons.Outlined.Schedule,
        modifier = Modifier.testTag("settings-adjust-times-for-speed"),
        description =
          if (detailed) stringResource(Res.string.adjust_times_for_speed_description) else null,
        checked = model.adjustTimesForSpeed,
        onCheckedChange = model.onAdjustTimesForSpeed,
      )
      Divider()
      IntervalSetting(
        interval = model.skipInterval,
        title = stringResource(Res.string.skip_interval),
        icon = Icons.Outlined.Replay,
        description = stringResource(Res.string.skip_interval_description),
        decreaseDescription = stringResource(Res.string.decrease_skip_interval),
        increaseDescription = stringResource(Res.string.increase_skip_interval),
        modifier = Modifier.testTag("settings-skip-interval"),
      )
      Divider()
      IntervalSetting(
        interval = model.rewindOnResume,
        title = stringResource(Res.string.rewind_on_resume),
        icon = Icons.Outlined.History,
        description = stringResource(Res.string.rewind_on_resume_description),
        decreaseDescription = stringResource(Res.string.decrease_rewind_on_resume),
        increaseDescription = stringResource(Res.string.increase_rewind_on_resume),
        modifier = Modifier.testTag("settings-rewind-on-resume"),
      )
    }
  }

  /** Use one tick per choice, even when the difference in seconds changes. */
  @Composable
  private fun IntervalSetting(
    interval: SettingsPresenterImpl.Interval,
    title: String,
    icon: ImageVector,
    description: String,
    decreaseDescription: String,
    increaseDescription: String,
    modifier: Modifier,
  ) {
    val options = interval.optionsInSeconds
    val value = stringResource(Res.string.interval_seconds, interval.seconds)
    SliderSetting(
      title = title,
      icon = icon,
      value = value,
      description = description,
      modifier = modifier,
    ) {
      SteppedSlider(
        selectedIndex = options.indexOf(interval.seconds),
        lastIndex = options.lastIndex,
        onSelect = { interval.onSelect(options[it]) },
        description = title,
        valueDescription = value,
        decreaseDescription = decreaseDescription,
        increaseDescription = increaseDescription,
        minimumLabel = stringResource(Res.string.interval_seconds_short, options.first()),
        maximumLabel = stringResource(Res.string.interval_seconds_short, options.last()),
      )
    }
  }

  /** Keep the current value visible. Only the header toggles the editor. */
  @Composable
  private fun SliderSetting(
    title: String,
    icon: ImageVector,
    value: String,
    description: String,
    modifier: Modifier,
    editor: @Composable () -> Unit,
  ) {
    var expanded by remember { mutableStateOf(false) }
    Column {
      BoxWithConstraints {
        // Stack the value when the chevron and value would crowd the title.
        val stacked = maxWidth / LocalDensity.current.fontScale < 300.dp
        SettingRow(
          title = title,
          icon = icon,
          modifier =
            modifier.semantics {
              if (expanded) {
                collapse {
                  expanded = false
                  true
                }
              } else {
                expand {
                  expanded = true
                  true
                }
              }
            },
          description = if (stacked) value else null,
          value = if (stacked) null else value,
          trailingIcon =
            if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
          onClick = { expanded = !expanded },
        )
      }
      AnimatedVisibility(visible = expanded) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
          Text(
            text = description,
            modifier = Modifier.padding(start = 36.dp, bottom = 8.dp),
            style = AppTheme.typography.bodyMedium,
            color = AppTheme.colorScheme.onSurfaceVariant,
          )
          editor()
        }
      }
    }
  }

  @Composable
  private fun Downloads(model: SettingsPresenterImpl.Downloads) {
    Group(title = stringResource(Res.string.downloads)) {
      if (!model.locked) {
        if (model.wifiOnly != null) {
          SettingRow(
            title = stringResource(Res.string.wifi_only),
            description = stringResource(Res.string.wifi_only_description),
            icon = Icons.Outlined.Wifi,
            modifier = Modifier.testTag("settings-wifi-only"),
            checked = model.wifiOnly,
            enabled = model.preferenceReady,
            onCheckedChange = model.onWifiOnly,
          )
          Divider()
        }
        SettingRow(
          title = stringResource(Res.string.automatic_queue),
          description = stringResource(Res.string.automatic_queue_description),
          icon = Icons.Outlined.Download,
          modifier = Modifier.testTag("settings-automatic-queue"),
          checked = model.automaticQueue,
          enabled = model.preferenceReady,
          onCheckedChange = model.onAutomaticQueue,
        )
        if (model.preferenceError) {
          DownloadError(stringResource(Res.string.download_preferences_error))
        }
        Divider()
      }
      ListItem(
        leadingContent = { Icon(Icons.Outlined.SdStorage, contentDescription = null) },
        supportingContent =
          if (model.locked) {
            { Text(stringResource(Res.string.download_locked)) }
          } else {
            null
          },
        trailingContent = {
          Text(model.storageBytes?.let { downloadSizeFormatter.format(it) } ?: "…")
        },
        modifier = Modifier.testTag("settings-download-storage"),
        colors =
          ListItemDefaults.colors(
            containerColor = Color.Transparent,
            leadingIconColor = AppTheme.colorScheme.primary,
          ),
      ) {
        Text(stringResource(Res.string.download_storage))
      }
      if (model.storageError) {
        DownloadError(stringResource(Res.string.download_storage_error))
      }
      model.onRequestDelete?.let { request ->
        Divider()
        TextButton(
          onClick = request,
          modifier =
            Modifier.align(Alignment.End)
              .padding(horizontal = 8.dp)
              .testTag("settings-delete-downloads"),
        ) {
          Text(stringResource(Res.string.delete_all_downloads), color = AppTheme.colorScheme.error)
        }
      }
    }
    model.onConfirm?.let { confirm ->
      AlertDialog(
        onDismissRequest = model.onDismiss,
        title = { Text(stringResource(Res.string.delete_downloads_question)) },
        text = { Text(stringResource(Res.string.delete_downloads_description)) },
        confirmButton = {
          TextButton(onClick = confirm) {
            Text(
              stringResource(Res.string.delete_downloads_confirm),
              color = AppTheme.colorScheme.error,
            )
          }
        },
        dismissButton = {
          TextButton(onClick = model.onDismiss) {
            Text(stringResource(Res.string.delete_downloads_cancel))
          }
        },
      )
    }
  }

  @Composable
  private fun DownloadError(message: String) {
    Text(
      text = message,
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
      style = AppTheme.typography.bodyMedium,
      color = AppTheme.colorScheme.error,
    )
  }

  @Composable
  private fun Appearance(themeMode: ThemeMode, onSelectThemeMode: (ThemeMode) -> Unit) {
    Group(title = stringResource(Res.string.theme)) {
      BoxWithConstraints(
        Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 12.dp),
      ) {
        val labels = ThemeMode.entries.map { stringResource(it.titleResource) }
        if (themeSegmentsWidthPx(labels) <= constraints.maxWidth) {
          SingleChoiceSegmentedButtonRow(
            Modifier.fillMaxWidth().testTag("settings-theme-segments"),
          ) {
            ThemeMode.entries.forEachIndexed { index, option ->
              SegmentedButton(
                selected = themeMode == option,
                onClick = { onSelectThemeMode(option) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = labels.size),
              ) {
                Text(text = labels[index], maxLines = 1, softWrap = false)
              }
            }
          }
        } else {
          ThemeRadioRows(themeMode = themeMode, onSelectThemeMode = onSelectThemeMode)
        }
      }
    }
  }

  @Composable
  private fun themeSegmentsWidthPx(labels: List<String>): Int {
    val measurer = rememberTextMeasurer()
    val style = AppTheme.typography.labelLarge
    val widestLabelPx = labels.maxOf {
      measurer.measure(text = it, style = style, softWrap = false, maxLines = 1).size.width
    }
    val padding = SegmentedButtonDefaults.ContentPadding
    val direction = LocalLayoutDirection.current
    return with(LocalDensity.current) {
      // Material 3 reserves space for the check icon and its 8 dp gap in each segment.
      val contentWidth =
        widestLabelPx +
          SegmentedButtonDefaults.IconSize.roundToPx() +
          8.dp.roundToPx() +
          padding.calculateLeftPadding(direction).roundToPx() +
          padding.calculateRightPadding(direction).roundToPx()
      val segmentWidth = maxOf(ButtonDefaults.MinWidth.roundToPx(), contentWidth)
      val spacing = (-SegmentedButtonDefaults.BorderWidth).roundToPx()
      segmentWidth * labels.size + spacing * (labels.size - 1)
    }
  }

  @Composable
  private fun ThemeRadioRows(themeMode: ThemeMode, onSelectThemeMode: (ThemeMode) -> Unit) {
    Column(Modifier.testTag("settings-theme-radio-rows").selectableGroup()) {
      ThemeMode.entries.forEach { option ->
        val selected = themeMode == option
        ListItem(
          modifier =
            Modifier.clip(AppTheme.shapes.large)
              .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = { onSelectThemeMode(option) },
              ),
          leadingContent = { RadioButton(selected = selected, onClick = null) },
          colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        ) {
          Text(stringResource(option.titleResource))
        }
      }
    }
  }

  @Composable
  private fun EmptySection(title: String) {
    Group(title = title) {
      Text(
        text = stringResource(Res.string.no_settings_available),
        modifier = Modifier.padding(16.dp),
        style = AppTheme.typography.bodyMedium,
      )
    }
  }

  @Composable
  private fun SectionRow(section: Section, selected: Boolean? = null, onClick: () -> Unit = {}) {
    val (title, icon) =
      when (section) {
        Section.PLAYBACK -> Res.string.playback to Icons.Outlined.Speed
        Section.DOWNLOADS -> Res.string.downloads to Icons.Outlined.Download
        Section.APPEARANCE -> Res.string.appearance to Icons.Outlined.Palette
        Section.NOTIFICATIONS -> Res.string.notifications to Icons.Outlined.Notifications
        Section.PRIVACY -> Res.string.privacy to Icons.Outlined.GppGood
      }
    SettingRow(title = stringResource(title), icon = icon, selected = selected, onClick = onClick)
  }

  @Composable
  private fun Group(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(
      modifier = Modifier.fillMaxWidth(),
      colors =
        CardDefaults.outlinedCardColors(containerColor = AppTheme.colorScheme.surfaceContainer),
      border = BorderStroke(1.dp, AppTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
      if (title != null) {
        Text(
          text = title,
          modifier =
            Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp).semantics { heading() },
          style = AppTheme.typography.titleMedium,
        )
      }
      content()
    }
  }

  @Composable
  private fun Divider() {
    HorizontalDivider(
      modifier = Modifier.padding(horizontal = 16.dp),
      color = AppTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
  }

  @Composable
  private fun SettingRow(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    description: String? = null,
    value: String? = null,
    trailingIcon: ImageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
    checked: Boolean? = null,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit = {},
    selected: Boolean? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit = {},
  ) {
    val action =
      when {
        selected != null ->
          Modifier.clip(AppTheme.shapes.large)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
        checked != null ->
          Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
          )
        onLongClick != null ->
          Modifier.combinedClickable(
            role = Role.Button,
            onClick = onClick,
            onLongClick = onLongClick,
          )
        else -> Modifier.clickable(role = Role.Button, onClick = onClick)
      }
    ListItem(
      modifier = modifier.then(action),
      supportingContent = description?.let { { Text(it) } },
      leadingContent = { Icon(imageVector = icon, contentDescription = null) },
      trailingContent = {
        if (checked == null) {
          Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            if (value != null) {
              Text(text = value, style = AppTheme.typography.bodyMedium)
            }
            Icon(
              imageVector = trailingIcon,
              contentDescription = null,
              tint = AppTheme.colorScheme.primary,
            )
          }
        } else {
          Switch(checked = checked, enabled = enabled, onCheckedChange = null)
        }
      },
      colors =
        ListItemDefaults.colors(
          containerColor =
            if (selected == true) AppTheme.colorScheme.secondaryContainer else Color.Transparent,
          leadingIconColor = AppTheme.colorScheme.primary,
        ),
    ) {
      Text(title)
    }
  }
}
