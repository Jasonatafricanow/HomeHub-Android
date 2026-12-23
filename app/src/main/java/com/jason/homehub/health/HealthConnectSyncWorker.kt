package com.jason.homehub.health

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jason.homehub.band.SportsTrackSyncManager
import com.jason.homehub.data.HubGatewayClient
import com.jason.homehub.data.HubPrefs
import java.util.concurrent.TimeUnit

class HealthConnectSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val appCtx = applicationContext
        val prefs = HubPrefs(appCtx)
        if (!prefs.hasCredentials()) return Result.success()

        val client = HubGatewayClient(appCtx, prefs)
        // Quietly ingest any newly exported Garmin .FIT / .GPX tracks into NAS first,
        // so the immediately following Health Connect delta sync picks up merged workouts too.
        if (prefs.sportsExportTreeUri.isNotBlank()) {
            runCatching {
                SportsTrackSyncManager.syncExportFolder(
                    context = appCtx,
                    prefs = prefs,
                    client = client,
                    triggerHealthConnect = false,
                )
            }
        }

        // Silently skip when Health Connect is unavailable (never crash or retry-loop)
        if (HealthConnectSyncManager.checkAvailability(appCtx) != HealthConnectAvailability.AVAILABLE) {
            return Result.success()
        }

        val res = runCatching {
            HealthConnectSyncManager.syncIncremental(appCtx, prefs, client, maxPages = 6)
        }.getOrElse {
            return Result.retry()
        }
        return if (res.ok || res.skippedReason != null) Result.success() else Result.retry()
    }

    companion object {
        private const val PERIODIC_WORK_NAME = "zhongshu_health_connect_periodic_sync"
        private const val MANUAL_WORK_NAME = "zhongshu_health_connect_manual_sync"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<HealthConnectSyncWorker>(30, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
                )
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun enqueueOneTime(context: Context) {
            val req = OneTimeWorkRequestBuilder<HealthConnectSyncWorker>()
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build(),
                )
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(MANUAL_WORK_NAME, ExistingWorkPolicy.REPLACE, req)
        }
    }
}
