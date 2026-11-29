package com.pik.app.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** Runs one sync in the background. A network problem is retried by WorkManager with its back-off. */
@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val manager: SyncManager,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result =
        when (manager.sync()) {
            SyncStatus.NETWORK -> if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.success()
            else -> Result.success()
        }

    private companion object {
        const val MAX_ATTEMPTS = 5
    }
}
