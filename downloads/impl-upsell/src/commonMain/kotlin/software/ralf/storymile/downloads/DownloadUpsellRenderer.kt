package software.ralf.storymile.downloads

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import software.ralf.app.platform.inject.ContributesRenderer
import software.ralf.app.platform.renderer.ComposeRenderer
import software.ralf.storymile.downloads.DownloadUpsellPresenterImpl.Offer
import software.ralf.storymile.downloads.impl.upsell.generated.resources.Res
import software.ralf.storymile.downloads.impl.upsell.generated.resources.download_upsell
import software.ralf.storymile.downloads.impl.upsell.generated.resources.upsell_basic
import software.ralf.storymile.downloads.impl.upsell.generated.resources.upsell_close
import software.ralf.storymile.downloads.impl.upsell.generated.resources.upsell_download
import software.ralf.storymile.downloads.impl.upsell.generated.resources.upsell_guest
import software.ralf.storymile.downloads.impl.upsell.generated.resources.upsell_later
import software.ralf.storymile.downloads.impl.upsell.generated.resources.upsell_plus
import software.ralf.storymile.downloads.impl.upsell.generated.resources.upsell_preview
import software.ralf.storymile.downloads.impl.upsell.generated.resources.upsell_queue
import software.ralf.storymile.downloads.impl.upsell.generated.resources.upsell_sign_in
import software.ralf.storymile.downloads.impl.upsell.generated.resources.upsell_subscribe
import software.ralf.storymile.downloads.impl.upsell.generated.resources.upsell_title
import software.ralf.storymile.screen.LocalScreenSize
import software.ralf.storymile.theme.AppTheme

/** Shows a full-screen offer on phones and a centered dialog in wider windows. */
@ContributesRenderer
class DownloadUpsellRenderer : ComposeRenderer<Offer>() {
  @Composable
  override fun Compose(model: Offer, modifier: Modifier) {
    val wide = LocalScreenSize.current.width >= 600.dp
    Dialog(
      onDismissRequest = model.onDismiss,
      properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
      val bounds =
        if (wide) {
          Modifier.padding(vertical = 16.dp).sizeIn(maxWidth = 480.dp, maxHeight = 800.dp)
        } else {
          Modifier
        }
      Surface(
        modifier = bounds.then(modifier).testTag("download-upsell"),
        shape = if (wide) AppTheme.shapes.extraLarge else RectangleShape,
      ) {
        BoxWithConstraints {
          // Bound the crop so the boat stays in view on both tall and wide screens.
          val imageHeight =
            if (maxHeight < 520.dp || maxHeight < maxWidth) {
              0.dp
            } else {
              (maxHeight * 0.34f).coerceIn(
                minimumValue = maxWidth * 0.51f,
                maximumValue = maxWidth * 0.66f,
              )
            }
          Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Header(model = model, imageHeight = imageHeight)
            Benefits()
            Actions(model)
          }
        }
      }
    }
  }

  @Composable
  private fun Header(model: Offer, imageHeight: Dp) {
    Box {
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth(),
      ) {
        if (imageHeight > 0.dp) {
          Illustration(Modifier.fillMaxWidth().height(imageHeight))
        }
        Text(
          text = stringResource(Res.string.upsell_plus),
          modifier =
            Modifier.padding(horizontal = if (imageHeight > 0.dp) 16.dp else 64.dp)
              .padding(top = 20.dp),
          style = AppTheme.typography.titleMedium,
          color = AppTheme.colorScheme.primary,
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center,
        )
        Text(
          text = stringResource(Res.string.upsell_title),
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).semantics { heading() },
          style =
            if (imageHeight > 220.dp) {
              AppTheme.typography.displayMedium
            } else {
              AppTheme.typography.displaySmall
            },
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center,
        )
        Text(
          text =
            stringResource(if (model.isGuest) Res.string.upsell_guest else Res.string.upsell_basic),
          modifier = Modifier.padding(horizontal = 24.dp).widthIn(max = 344.dp),
          style = AppTheme.typography.bodyLarge,
          color = AppTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )
      }
      FilledIconButton(
        onClick = model.onDismiss,
        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).testTag("download-upsell-close"),
        colors =
          IconButtonDefaults.filledIconButtonColors(
            containerColor = AppTheme.colorScheme.scrim.copy(alpha = 0.55f),
            contentColor = AppTheme.colorScheme.primaryFixed,
          ),
      ) {
        Icon(
          imageVector = Icons.Default.Close,
          contentDescription = stringResource(Res.string.upsell_close),
        )
      }
    }
  }

  /** Fade the waves into the current surface without tinting the paper boat. */
  @Composable
  private fun Illustration(modifier: Modifier) {
    val surface = AppTheme.colorScheme.surface
    Image(
      painter = painterResource(Res.drawable.download_upsell),
      contentDescription = null,
      contentScale = ContentScale.Crop,
      modifier =
        modifier.drawWithCache {
          val fade =
            Brush.verticalGradient(
              colors = listOf(Color.Transparent, surface),
              startY = size.height * 0.82f,
            )
          onDrawWithContent {
            drawContent()
            drawRect(fade)
          }
        },
    )
  }

  @Composable
  private fun Benefits() {
    Column(
      modifier = Modifier.padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Benefit(icon = Icons.Outlined.Download, text = stringResource(Res.string.upsell_download))
      Benefit(
        icon = Icons.AutoMirrored.Outlined.PlaylistPlay,
        text = stringResource(Res.string.upsell_queue),
      )
    }
  }

  @Composable
  private fun Benefit(icon: ImageVector, text: String) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(28.dp),
        tint = AppTheme.colorScheme.primary,
      )
      Text(text = text, style = AppTheme.typography.bodyLarge)
    }
  }

  @Composable
  private fun Actions(model: Offer) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = stringResource(Res.string.upsell_preview),
        style = AppTheme.typography.bodySmall,
        color = AppTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
      Button(
        onClick = model.onContinue,
        modifier =
          Modifier.fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(if (model.isGuest) "download-upsell-sign-in" else "download-upsell-subscribe"),
      ) {
        Text(
          text =
            stringResource(
              if (model.isGuest) Res.string.upsell_sign_in else Res.string.upsell_subscribe,
            ),
          style = AppTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center,
        )
      }
      TextButton(onClick = model.onDismiss, modifier = Modifier.testTag("download-upsell-later")) {
        Text(
          text = stringResource(Res.string.upsell_later),
          style = AppTheme.typography.titleMedium,
        )
      }
    }
  }
}
