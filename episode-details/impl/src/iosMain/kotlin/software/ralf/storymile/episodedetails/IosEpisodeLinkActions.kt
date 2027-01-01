package software.ralf.storymile.episodedetails

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSURL
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIPasteboard
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController
import software.ralf.storymile.episodedetails.EpisodeLinkActions.CopyResult

/** Presents the system share sheet in the foreground scene. */
@Inject
@ContributesBinding(AppScope::class)
class IosEpisodeLinkActions(private val application: UIApplication) : EpisodeLinkActions {
  @OptIn(ExperimentalForeignApi::class)
  override fun share(title: String, url: String): Boolean {
    val link = NSURL.URLWithString(url) ?: return false
    val root =
      application.connectedScenes
        .filterIsInstance<UIWindowScene>()
        .firstOrNull { it.activationState == UISceneActivationStateForegroundActive }
        ?.keyWindow
        ?.rootViewController ?: return false
    val host = generateSequence(root) { it.presentedViewController }.last()
    val sheet =
      UIActivityViewController(activityItems = listOf(title, link), applicationActivities = null)
    // On iPad a popover needs an anchor that survives dismissal of the episode menu.
    sheet.popoverPresentationController?.apply {
      sourceView = host.view
      sourceRect = host.view.bounds
      permittedArrowDirections = 0uL
    }
    host.presentViewController(viewControllerToPresent = sheet, animated = true, completion = null)
    return true
  }

  override suspend fun copy(url: String): CopyResult {
    UIPasteboard.generalPasteboard.string = url
    return CopyResult.COPIED
  }
}
