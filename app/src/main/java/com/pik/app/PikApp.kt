package com.pik.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.pik.app.data.prefs.PikPreferences
import com.pik.app.data.repo.LegacyDeviceIdClaimer
import com.pik.app.reminders.ReminderScheduler
import com.pik.app.reminders.ReminderWorker
import com.pik.app.sync.SyncManager
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * WorkManager is configured here (Configuration.Provider) so that workers can be created by Hilt; the
 * default WorkManager initializer is removed in the manifest.
 */
@HiltAndroidApp
class PikApp : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var reminderScheduler: ReminderScheduler
    @Inject lateinit var preferences: PikPreferences
    @Inject lateinit var legacyDeviceIdClaimer: LegacyDeviceIdClaimer
    @Inject lateinit var syncManager: SyncManager

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        ReminderWorker.ensureChannel(this)
        // Sync with Google Drive: follows its on/off switch, schedules the background work, watches local writes.
        syncManager.start()
        // Rows from before version 7 carry a placeholder device id: give them this device's id.
        appScope.launch {
            try {
                legacyDeviceIdClaimer.claim()
            } catch (e: Exception) {
                // best effort; it is tried again the next time the app starts
            }
        }
        // Make sure the daily reminder is scheduled (KEEP: an existing schedule is left alone).
        appScope.launch {
            try {
                reminderScheduler.schedule(preferences.reminderHour.first(), replace = false)
            } catch (e: Exception) {
                // scheduling is best effort; it is tried again the next time the app starts
            }
        }
    }
}
