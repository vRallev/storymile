package software.ralf.storymile.downloads

import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.PersistableBundle
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.SingleIn
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import software.ralf.app.platform.inject.metro.ContributesScoped
import software.ralf.app.platform.scope.Scope
import software.ralf.app.platform.scope.Scoped
import software.ralf.app.platform.scope.coroutine.launch
import software.ralf.app.platform.scope.di.metro.metroDependencyGraph
import software.ralf.storymile.user.UserScope
import software.ralf.storymile.user.UserSession

/**
 * Keeps one persisted Android job per profile while the repository has unfinished downloads.
 * Android can restart the process. The repository still owns every transfer and its retry policy.
 */
@SingleIn(UserScope::class)
@ContributesScoped(UserScope::class)
class AndroidDownloadJobs(
  application: Application,
  component: AndroidDownloadService.Component,
  session: UserSession,
  private val repository: DownloadRepository,
  private val gate: DownloadGate,
  private val preferences: DownloadPreferences,
) : Scoped {
  internal val jobId = 100_000 + session.storageId.toInt()
  private val work = MutableStateFlow<DownloadWork?>(null)
  private val notificationPermissionGranted = MutableStateFlow(false)

  // A grant during a transfer must republish the current progress even for unknown lengths.
  internal val notifications =
    combine(work, notificationPermissionGranted) { current, _ -> current }

  private val service = ComponentName(application, component.service)
  private val scheduler = checkNotNull(application.getSystemService(JobScheduler::class.java))
  private var closed = false

  override fun onEnterScope(scope: Scope) {
    scope.launch {
      var previous: DownloadWork? = null
      combine(repository.state, gate.access, preferences.state) { downloads, access, policy ->
          DownloadWork.from(downloads, access, policy)
        }
        .onEach { work.value = it }
        .filterNotNull()
        .map { it.copy(progress = null) }
        .distinctUntilChanged()
        .collectLatest { current ->
          val manual = current.isNewManualRequest(previous)
          previous = current
          while (!update(current.request, manual)) {
            // JobScheduler can temporarily reject work, for example after a burst of changes.
            delay(30.seconds)
          }
        }
    }
  }

  @Synchronized
  override fun onExitScope() {
    // Prevent an in-flight schedule from recreating this profile's job after a wipe.
    closed = true
    work.value = DownloadWork()
    scheduler.cancel(jobId)
  }

  /** Wait for an actual transfer before the activity offers notification permission. */
  suspend fun awaitTransfer() {
    work.first { it?.progress != null }
  }

  /** Show the notification that Android hid while the permission dialog was open. */
  fun onNotificationPermissionGranted() {
    notificationPermissionGranted.value = true
  }

  @Synchronized
  private fun update(request: DownloadWork.Request?, manual: Boolean): Boolean {
    if (closed) {
      return true
    }
    val scheduled = scheduler.getPendingJob(jobId)
    if (request == null) {
      if (scheduled != null) {
        scheduler.cancel(jobId)
      }
      return true
    }

    val promote = Build.VERSION.SDK_INT >= 34 && manual && scheduler.canRunUserInitiatedJobs()
    if (scheduled != null && scheduled.matches(request, promote)) {
      // Rescheduling with the same ID stops a running job, including the one that just woke us.
      return true
    }

    // Android may reject a user-initiated job if the activity lost visibility in the meantime.
    if (promote && schedule(wifiOnly = request.wifiOnly, userInitiated = true)) {
      return true
    }
    return schedule(wifiOnly = request.wifiOnly, userInitiated = false)
  }

  private fun JobInfo.matches(request: DownloadWork.Request, promote: Boolean): Boolean {
    val userInitiated = Build.VERSION.SDK_INT >= 34 && isUserInitiated
    return extras.getBoolean(WIFI_ONLY) == request.wifiOnly &&
      (!promote || userInitiated) &&
      (!userInitiated || request.manualIds.isNotEmpty())
  }

  private fun schedule(wifiOnly: Boolean, userInitiated: Boolean): Boolean {
    val builder =
      JobInfo.Builder(jobId, service)
        .setPersisted(true)
        .setExtras(PersistableBundle().apply { putBoolean(WIFI_ONLY, wifiOnly) })
    if (Build.VERSION.SDK_INT >= 34 && userInitiated) {
      builder.setUserInitiated(true)
    }
    if (wifiOnly && Build.VERSION.SDK_INT >= 28) {
      builder.setRequiredNetwork(
        NetworkRequest.Builder()
          .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
          .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
          .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
          .build(),
      )
    } else {
      // Older releases cannot express transport constraints. The repository checks the default
      // route again before any bytes are transferred.
      builder.setRequiredNetworkType(
        if (wifiOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY,
      )
    }
    return try {
      scheduler.schedule(builder.build()) == JobScheduler.RESULT_SUCCESS
    } catch (_: SecurityException) {
      false
    } catch (_: IllegalStateException) {
      false
    }
  }

  companion object {
    private const val WIFI_ONLY = "wifiOnly"

    /** Resolve a new instance after sign-out with deletion. */
    fun forSession(session: UserSession): AndroidDownloadJobs =
      session.scope.metroDependencyGraph<Graph>().downloadJobs
  }

  /** Service and activity use the same instance that entered the active profile's scope. */
  @ContributesTo(UserScope::class)
  interface Graph {
    val downloadJobs: AndroidDownloadJobs
  }
}
