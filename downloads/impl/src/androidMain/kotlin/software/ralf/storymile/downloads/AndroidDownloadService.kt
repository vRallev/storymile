package software.ralf.storymile.downloads

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import software.ralf.storymile.downloads.impl.R
import software.ralf.storymile.user.UserSession

/** Keeps the repository's process running while Android grants background execution time. */
abstract class AndroidDownloadService : JobService() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
  private val observers = mutableMapOf<Int, Job>()
  private val notifications by lazy {
    checkNotNull(getSystemService(NotificationManager::class.java))
  }

  override fun onCreate() {
    super.onCreate()
    notifications.createNotificationChannel(
      NotificationChannel(
        CHANNEL,
        getString(R.string.download_channel),
        NotificationManager.IMPORTANCE_LOW,
      ),
    )
  }

  override fun onStartJob(params: JobParameters): Boolean {
    // User-initiated jobs must post before waiting for app startup, storage, or the first byte.
    notify(params, progress = null)
    observers[params.jobId] = scope.launch {
      val retry =
        try {
          observe(params)
        } catch (_: Exception) {
          // A stopped job must never finish a newer attempt with the same ID.
          currentCoroutineContext().ensureActive()
          true
        }
      observers.remove(params.jobId)
      removeNotification(params.jobId)
      jobFinished(params, retry)
    }
    return true
  }

  override fun onStopJob(params: JobParameters): Boolean {
    observers.remove(params.jobId)?.cancel()
    removeNotification(params.jobId)
    // The repository can continue while the app is visible. Android may resume this job later.
    return Build.VERSION.SDK_INT < 31 || params.stopReason != JobParameters.STOP_REASON_USER
  }

  override fun onDestroy() {
    scope.cancel()
    observers.keys.forEach { removeNotification(it) }
    super.onDestroy()
  }

  /** Initialize the shared graph even when Android starts a job without launching the UI. */
  protected abstract suspend fun activeSession(): UserSession

  private suspend fun observe(params: JobParameters): Boolean {
    val jobs = AndroidDownloadJobs.forSession(activeSession())
    if (jobs.jobId != params.jobId) {
      return false
    }

    return jobs.notifications
      // Coalesce byte-level updates and stay below Android's notification rate limit.
      .conflate()
      .onEach { delay(1.seconds) }
      .transformLatest { work ->
        when {
          work?.progress != null -> notify(params, work.progress)
          work != null && work.request == null -> emit(false)
          else -> {
            // A matching Wi-Fi network might not be the default route. Give the repository time
            // to verify it, then release the job and let Android retry with backoff.
            delay(15.seconds)
            emit(true)
          }
        }
      }
      .first()
  }

  private fun notify(params: JobParameters, progress: DownloadWork.Progress?) {
    val title =
      if (progress == null) {
        getString(R.string.download_starting)
      } else {
        resources.getQuantityString(R.plurals.download_progress, progress.count, progress.count)
      }
    val launcher = packageManager.getLaunchIntentForPackage(packageName)
    val notification =
      Notification.Builder(this, CHANNEL)
        .setContentTitle(title)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setCategory(Notification.CATEGORY_PROGRESS)
        .setOnlyAlertOnce(true)
        .setOngoing(true)
        .setShowWhen(false)
        .setProgress(100, progress?.percent ?: 0, progress?.percent == null)
        .apply {
          if (launcher != null) {
            setContentIntent(
              PendingIntent.getActivity(
                this@AndroidDownloadService,
                0,
                launcher.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
              ),
            )
          }
        }
        .build()
    if (Build.VERSION.SDK_INT >= 34) {
      setNotification(params, params.jobId, notification, JOB_END_NOTIFICATION_POLICY_REMOVE)
    } else if (
      Build.VERSION.SDK_INT < 33 ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
          PackageManager.PERMISSION_GRANTED
    ) {
      notifications.notify(params.jobId, notification)
    }
  }

  private fun removeNotification(id: Int) {
    // On Android 14 and later Android removes the notification when the job ends.
    if (Build.VERSION.SDK_INT < 34) {
      notifications.cancel(id)
    }
  }

  private companion object {
    const val CHANNEL = "episode_downloads"
  }

  /** The application shell supplies the service that initializes its graph. */
  interface Component {
    val service: Class<out AndroidDownloadService>
  }
}
