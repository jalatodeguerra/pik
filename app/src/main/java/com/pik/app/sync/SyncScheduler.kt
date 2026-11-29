package com.pik.app.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Starts [SyncWorker]. One unique one-time work ([SOON]) serves "after a local change" (a new request replaces the
 * waiting one, which makes it a debounce) and "app opened"; one unique periodic work runs every 6 hours.
 */
@Singleton
class SyncScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Sync after [delaySeconds]; calling it again before that restarts the wait. */
    fun requestSoon(delaySeconds: Long = DEBOUNCE_SECONDS) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(online)
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(SOON, ExistingWorkPolicy.REPLACE, request)
    }

    /** The 6 hour background sync. KEEP: an existing schedule is left alone. */
    fun schedulePeriodic() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(PERIOD_HOURS, TimeUnit.HOURS)
            .setConstraints(online)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun cancelAll() {
        val work = WorkManager.getInstance(context)
        work.cancelUniqueWork(SOON)
        work.cancelUniqueWork(PERIODIC)
    }

    companion object {
        const val SOON = "pik_sync_soon"
        const val PERIODIC = "pik_sync_periodic"
        const val DEBOUNCE_SECONDS = 10L
        private const val PERIOD_HOURS = 6L
    }
}
