package software.ralf.storymile.workers

import android.app.Application
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.await
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.first
import software.ralf.storymile.workers.WorkRequest.Network

/** Schedules one persisted WorkManager job per key and owner. */
@Inject
@ContributesBinding(AppScope::class)
class AndroidWorkBackend(application: Application) : WorkBackend {
  private val scheduler = WorkManager.getInstance(application)

  override suspend fun schedule(id: WorkId, request: WorkRequest) {
    val existing =
      scheduler.getWorkInfosForUniqueWorkFlow(id.name).first().firstOrNull { !it.state.isFinished }

    // Earlier versions require a foreground service for expedited work.
    val policy =
      AndroidWorkPolicy(
        network = request.network,
        expedited = request.expedited && Build.VERSION.SDK_INT >= 31,
      )
    val builder =
      OneTimeWorkRequestBuilder<AndroidWorker>()
        .setInputData(AndroidWorker.input(id))
        .setConstraints(constraints(request.network))
        .addTag(policy.networkTag)
    if (policy.expedited) {
      builder
        .addTag(AndroidWorkPolicy.EXPEDITED)
        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
    }
    scheduler.enqueueUniqueWork(id.name, policy.forExistingWork(existing), builder.build()).await()
  }

  override suspend fun cancel(id: WorkId) {
    scheduler.cancelUniqueWork(id.name).await()
  }

  /** WorkManager uses unmetered networks as a fallback before Android 9. */
  private fun constraints(network: Network): Constraints {
    val builder = Constraints.Builder()
    when (network) {
      Network.NONE -> Unit
      Network.CONNECTED -> builder.setRequiredNetworkType(NetworkType.CONNECTED)
      Network.WIFI ->
        builder.setRequiredNetworkRequest(
          networkRequest =
            NetworkRequest.Builder()
              .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
              .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
              .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
              .build(),
          networkType = NetworkType.UNMETERED,
        )
    }
    return builder.build()
  }
}
