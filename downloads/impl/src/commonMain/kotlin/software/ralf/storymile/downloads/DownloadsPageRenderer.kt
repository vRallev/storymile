package software.ralf.storymile.downloads

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import software.ralf.app.platform.inject.ContributesRenderer
import software.ralf.app.platform.renderer.ComposeRenderer
import software.ralf.storymile.design.TabHeader
import software.ralf.storymile.downloads.DownloadsPresenterImpl.Page
import software.ralf.storymile.downloads.impl.generated.resources.Res
import software.ralf.storymile.downloads.impl.generated.resources.discover_podcasts
import software.ralf.storymile.downloads.impl.generated.resources.download_illustration
import software.ralf.storymile.downloads.impl.generated.resources.download_summary_single
import software.ralf.storymile.downloads.impl.generated.resources.downloads
import software.ralf.storymile.downloads.impl.generated.resources.downloads_description
import software.ralf.storymile.downloads.impl.generated.resources.downloads_hint
import software.ralf.storymile.downloads.impl.generated.resources.downloads_locked_description
import software.ralf.storymile.downloads.impl.generated.resources.downloads_locked_illustration
import software.ralf.storymile.downloads.impl.generated.resources.downloads_locked_title
import software.ralf.storymile.downloads.impl.generated.resources.downloads_options
import software.ralf.storymile.downloads.impl.generated.resources.downloads_storage_error
import software.ralf.storymile.downloads.impl.generated.resources.downloads_summary
import software.ralf.storymile.downloads.impl.generated.resources.downloads_unavailable
import software.ralf.storymile.downloads.impl.generated.resources.listen_anywhere
import software.ralf.storymile.presenternavigation.LocalEntryCovered
import software.ralf.storymile.screen.LocalScreenSize
import software.ralf.storymile.theme.AppTheme

@ContributesRenderer
class DownloadsPageRenderer : ComposeRenderer<Page>() {
  private val sizeFormatter = DownloadSizeFormatter()

  @Composable
  override fun Compose(model: Page, modifier: Modifier) {
    val window = LocalScreenSize.current
    BoxWithConstraints(modifier.fillMaxSize().testTag("downloads-screen")) {
      val pageHeight = maxHeight
      val short = pageHeight / LocalDensity.current.fontScale < 600.dp
      val compact = window.width < 600.dp || short
      val horizontal = short && maxWidth >= 560.dp
      val sidePadding = if (maxWidth < 600.dp) 20.dp else 32.dp
      val unavailable = model.access == DownloadGate.Access.UNAVAILABLE
      val failed = model.downloads.isEmpty() && model.failure != null
      Column(Modifier.fillMaxSize()) {
        Header(
          model = model,
          pageHeight = pageHeight,
          sidePadding = sidePadding,
          compact = compact,
          showContent = !unavailable && !model.loading && !failed,
        )
        when {
          unavailable ->
            Box(
              Modifier.fillMaxSize().padding(horizontal = sidePadding),
              contentAlignment = Alignment.Center,
            ) {
              Text(stringResource(Res.string.downloads_unavailable), textAlign = TextAlign.Center)
            }
          model.loading ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
              CircularProgressIndicator()
            }
          failed -> Unit
          else -> {
            if (model.downloads.isNotEmpty()) {
              DownloadsList(model)
            } else {
              Empty(
                model = model,
                short = short,
                compact = compact,
                horizontal = horizontal,
                modifier =
                  Modifier.weight(1f)
                    .padding(horizontal = sidePadding, vertical = if (short) 12.dp else 24.dp),
              )
            }
          }
        }
      }
    }
  }

  @Composable
  private fun Header(
    model: Page,
    pageHeight: Dp,
    sidePadding: Dp,
    compact: Boolean,
    showContent: Boolean,
  ) {
    // Leave room for the list or discovery when large text makes the options taller.
    Column(Modifier.heightIn(max = pageHeight * 0.6f).verticalScroll(rememberScrollState())) {
      TabHeader(
        title = stringResource(Res.string.downloads),
        windowWidth = LocalScreenSize.current.width,
        // The shared header uses the available height to decide whether to show the brand.
        modifier = Modifier.heightIn(max = pageHeight),
        // Leave room for the expanded options on short phones.
        minHeightForBrand = 480.dp,
        onOpenSettings = model.onOpenSettings,
      )
      if (model.showStorageError) {
        Text(
          text = stringResource(Res.string.downloads_storage_error),
          modifier = Modifier.padding(horizontal = sidePadding, vertical = 8.dp),
          color = AppTheme.colorScheme.error,
        )
      }
      if (showContent && (model.enabled || model.downloads.isNotEmpty())) {
        Summary(
          model = model,
          modifier = Modifier.padding(horizontal = sidePadding),
          compact = compact,
        )
      }
    }
  }

  @Composable
  private fun Summary(model: Page, modifier: Modifier, compact: Boolean) {
    val size = sizeFormatter.format(model.bytes)
    val change = model.onAutomaticQueueChange
    // Keep options open as downloads arrive. Covering the page used to discard this state.
    var expanded by remember(change != null, LocalEntryCovered.current) { mutableStateOf(false) }
    Column(modifier) {
      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text =
            if (model.count == 1) {
              stringResource(Res.string.download_summary_single, size)
            } else {
              stringResource(Res.string.downloads_summary, model.count, size)
            },
          modifier = Modifier.padding(end = 8.dp),
          style = if (compact) AppTheme.typography.bodyLarge else AppTheme.typography.headlineSmall,
          color = AppTheme.colorScheme.secondary,
        )
        if (change != null) {
          OptionsButton(expanded = expanded, onClick = { expanded = !expanded })
        }
      }
      if (change != null) {
        AnimatedVisibility(visible = expanded) {
          AutomaticQueueSwitch(checked = model.automaticQueue, change = change)
        }
      }
    }
  }

  /** Offer the same expand and collapse actions to touch and accessibility users. */
  @Composable
  private fun OptionsButton(expanded: Boolean, onClick: () -> Unit) {
    TextButton(
      onClick = onClick,
      contentPadding = PaddingValues(horizontal = 4.dp),
      modifier =
        Modifier.testTag("downloads-options").semantics {
          if (expanded) {
            collapse {
              onClick()
              true
            }
          } else {
            expand {
              onClick()
              true
            }
          }
        },
    ) {
      Text(stringResource(Res.string.downloads_options))
      Icon(
        imageVector =
          if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
        contentDescription = null,
      )
    }
  }

  @Composable
  private fun Empty(
    model: Page,
    short: Boolean,
    compact: Boolean,
    horizontal: Boolean,
    modifier: Modifier,
  ) {
    val tag = if (model.enabled) "downloads-empty" else "downloads-locked"
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
      if (horizontal) {
        Row(
          modifier = Modifier.widthIn(max = 760.dp).fillMaxSize().testTag(tag),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(32.dp),
        ) {
          DownloadIllustration(
            compact = true,
            enabled = model.enabled,
            modifier = Modifier.widthIn(max = 240.dp),
          )
          EmptyMessage(model = model, compact = true, tight = true, modifier = Modifier.weight(1f))
        }
      } else {
        Column(
          modifier = Modifier.widthIn(max = 680.dp).fillMaxSize().testTag(tag),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center,
        ) {
          DownloadIllustration(
            compact = compact,
            enabled = model.enabled,
            modifier = Modifier.weight(1f, fill = false),
          )
          Spacer(Modifier.height(if (short) 12.dp else 24.dp))
          EmptyMessage(model = model, compact = compact, tight = short)
        }
      }
    }
  }

  @Composable
  private fun DownloadIllustration(compact: Boolean, enabled: Boolean, modifier: Modifier) {
    if (!enabled) {
      Image(
        painter = painterResource(Res.drawable.downloads_locked_illustration),
        contentDescription = null,
        modifier =
          modifier.widthIn(max = if (compact) 360.dp else 480.dp).testTag("downloads-illustration"),
      )
      return
    }

    BoxWithConstraints(modifier) {
      // The message can use all the available height. Let the illustration shrink to zero.
      val size = minOf(maxWidth, maxHeight, if (compact) 128.dp else 176.dp)
      Box(
        modifier =
          Modifier.size(size)
            .background(AppTheme.colorScheme.primaryContainer, CircleShape)
            .testTag("downloads-illustration"),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          painter = painterResource(Res.drawable.download_illustration),
          contentDescription = null,
          tint = AppTheme.colorScheme.primary,
          modifier = Modifier.fillMaxSize(0.55f),
        )
      }
    }
  }

  @Composable
  private fun EmptyMessage(
    model: Page,
    compact: Boolean,
    tight: Boolean,
    modifier: Modifier = Modifier,
  ) {
    // The expanded options can leave less space than the message needs.
    val messageModifier =
      if (tight) {
        modifier.verticalScroll(rememberScrollState())
      } else {
        modifier
      }
    // Give larger text more line width before taking height from the illustration.
    val descriptionWidth =
      when {
        !model.enabled -> (if (compact) 300.dp else 480.dp) * LocalDensity.current.fontScale
        compact && !tight -> 300.dp
        else -> 600.dp
      }
    Column(messageModifier, horizontalAlignment = Alignment.CenterHorizontally) {
      Text(
        text =
          stringResource(
            if (model.enabled) Res.string.listen_anywhere else Res.string.downloads_locked_title,
          ),
        style =
          if (compact) AppTheme.typography.headlineMedium else AppTheme.typography.displaySmall,
        fontWeight = FontWeight.Bold,
        color = AppTheme.colorScheme.onBackground,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { heading() },
      )
      Spacer(Modifier.height(if (tight) 8.dp else 12.dp))
      Text(
        text =
          stringResource(
            if (model.enabled) Res.string.downloads_description
            else Res.string.downloads_locked_description,
          ),
        style = if (compact) AppTheme.typography.bodyLarge else AppTheme.typography.headlineSmall,
        color = AppTheme.colorScheme.secondary,
        textAlign = TextAlign.Center,
        modifier = Modifier.widthIn(max = descriptionWidth),
      )
      DiscoverButton(model = model, compact = compact, tight = tight)
    }
  }

  @Composable
  private fun DiscoverButton(model: Page, compact: Boolean, tight: Boolean) {
    Spacer(Modifier.height(if (tight) 8.dp else 24.dp))
    Button(
      onClick = model.onDiscover,
      modifier =
        Modifier.widthIn(max = if (compact) 264.dp else 336.dp)
          .fillMaxWidth()
          .heightIn(min = if (compact) 48.dp else 56.dp)
          .testTag("downloads-discover"),
    ) {
      Text(
        stringResource(Res.string.discover_podcasts),
        style = if (compact) AppTheme.typography.titleMedium else AppTheme.typography.headlineSmall,
        textAlign = TextAlign.Center,
      )
    }
    if (model.enabled) {
      Spacer(Modifier.height(if (tight) 8.dp else 20.dp))
      Text(
        text = stringResource(Res.string.downloads_hint),
        style = if (compact) AppTheme.typography.bodyMedium else AppTheme.typography.bodyLarge,
        color = AppTheme.colorScheme.secondary,
        textAlign = TextAlign.Center,
      )
    }
  }
}
