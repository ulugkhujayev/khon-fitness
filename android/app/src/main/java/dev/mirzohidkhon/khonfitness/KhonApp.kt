package dev.mirzohidkhon.khonfitness

import android.app.Application
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import dev.mirzohidkhon.khonfitness.data.BandHrWriter
import dev.mirzohidkhon.khonfitness.data.CombinedHeartSource
import dev.mirzohidkhon.khonfitness.data.HeartFill
import dev.mirzohidkhon.khonfitness.data.HeartSource
import dev.mirzohidkhon.khonfitness.data.KhonDatabase
import dev.mirzohidkhon.khonfitness.data.KhonRepository
import dev.mirzohidkhon.khonfitness.data.MaxHeartRate
import dev.mirzohidkhon.khonfitness.data.NightStore
import dev.mirzohidkhon.khonfitness.data.Targets
import dev.mirzohidkhon.khonfitness.data.SessionOrigins
import dev.mirzohidkhon.khonfitness.data.WindowSince
import dev.mirzohidkhon.khonfitness.health.HealthHeartSource
import dev.mirzohidkhon.khonfitness.health.HealthSleepSource
import dev.mirzohidkhon.khonfitness.timer.ServiceTimerControl
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import dev.mirzohidkhon.khonfitness.widget.TodayWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class KhonApp : Application() {
    val db: KhonDatabase by lazy { KhonDatabase.build(this) }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** App settings outside the database and the backup ([WindowSince], [SessionOrigins]); one store per process. */
    val settings: DataStore<Preferences> by lazy { PreferenceDataStoreFactory.create(scope = scope) { preferencesDataStoreFile("settings") } }
    val maxHeartRate: MaxHeartRate by lazy { MaxHeartRate(settings) }
    val targets: Targets by lazy { Targets(settings) }
    val repo: KhonRepository by lazy {
        KhonRepository(
            db.dao(), WindowSince(settings), SessionOrigins(settings),
            requestFill = { heartFill.fillHeartRate() },
            timer = ServiceTimerControl(this),
            drainBand = { bandHrWriter.drained() },
            importHeart = HeartSource { heartFill.importSource.records(it) },
        )
    }
    /** The one writer of the band's live values in the process. */
    val bandHrWriter: BandHrWriter by lazy { repo.bandHrWriter(scope) }
    val heartFill: HeartFill by lazy { repo.heartFill(CombinedHeartSource(HealthHeartSource(this), repo.bandHeartSource(bandHrWriter)), scope) }
    val nightStore: NightStore by lazy { NightStore(HealthSleepSource(this), scope) }

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            runCatching { removeLegacyMiSync() }
                .onFailure { android.util.Log.w("Khon", "Could not remove old sync settings", it) }
        }
        scope.launch { repo.seedIfEmpty() }
        scope.launch {
            // The widget must follow data changes even when Today navigates away immediately.
            combine(repo.planData, repo.unfinishedSession, repo.stretchSessions) { _, _, _ -> Unit }
                .collect { TodayWidget.refresh(this@KhonApp) }
        }
    }
}

internal fun Context.removeLegacyMiSync() {
    val jobId = 3817
    val scheduler = getSystemService(JobScheduler::class.java)
    if (scheduler?.getPendingJob(jobId)?.service == ComponentName(this, "$packageName.sync.MiSyncJob")) {
        scheduler.cancel(jobId)
    }
    deleteSharedPreferences("automatic_sync")
    deleteSharedPreferences("workout_offsets")
}
