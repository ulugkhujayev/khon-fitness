package dev.mirzohidkhon.khonfitness.sync

import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import dev.mirzohidkhon.khonfitness.KhonApp
import dev.mirzohidkhon.khonfitness.band.MiFitness
import dev.mirzohidkhon.khonfitness.data.HrReread
import dev.mirzohidkhon.khonfitness.data.MiScan
import dev.mirzohidkhon.khonfitness.data.Session
import dev.mirzohidkhon.khonfitness.health.HealthImport
import java.time.ZoneOffset
import dev.mirzohidkhon.khonfitness.timer.TimerService
import dev.mirzohidkhon.khonfitness.timer.TimerSnapshots
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal interface MiSyncHost {
    fun canLaunch(): Boolean
    fun launchMiFitness(): Boolean
    fun returnToKhon()
}

internal interface MiChartReader {
    val interruption: Long
    fun onMiScreen(): Boolean
    fun readyForScan(): Boolean
    fun stop()
    suspend fun read(
        scan: MiScan, open: (() -> Boolean)?, allowed: () -> Boolean, save: suspend (Map<Int, Int>) -> Int,
    ): MiResult
}

internal data class MiResult(val status: MiSyncStatus, val count: Int = 0)

internal class MiSync(
    private val app: KhonApp,
    private val access: suspend () -> MiSyncAccess = { MiSyncAccess.read(app) },
    private val provider: suspend (String, () -> Boolean) -> HrReread = { id, valid -> app.heartFill.refreshMissing(id, valid) },
    private val originalOffset: suspend (Session) -> ZoneOffset? = { HealthImport.originalOffset(app, it) },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = app.getSharedPreferences("automatic_sync", Context.MODE_PRIVATE)
    private val schedule = MiScanSchedule(prefs)
    private val lock = Mutex()
    private val mutable = MutableStateFlow(MiSyncState(
        enabled = prefs.getBoolean("enabled", false),
        lastChecked = prefs.getLong("checked", 0),
        status = MiSyncStatus.entries.find { it.name == prefs.getString("result", null) } ?: MiSyncStatus.IDLE,
        saved = prefs.getInt("saved", 0),
    ))
    val state = mutable.asStateFlow()
    @Volatile private var epoch = 0L
    @Volatile private var reader: MiChartReader? = null
    private var foreground: MiSyncHost? = null
    private var check: Job? = null
    private var refresh: Job? = null
    private var lastEvent: Long? = null
    private var requested = false

    fun setEnabled(enabled: Boolean) {
        if (state.value.enabled == enabled) return
        epoch++
        requested = false
        lastEvent = null
        check?.cancel()
        refresh?.cancel()
        prefs.edit().clear().putBoolean("enabled", enabled).apply()
        mutable.value = state.value.copy(enabled = enabled, status = MiSyncStatus.IDLE, saved = 0, lastChecked = 0, scheduled = false)
        if (!enabled) {
            MiSyncJob.schedule(app, false)
            runCatching { reader?.stop() }
            reader = null
            mutable.value = state.value.copy(connected = false)
        } else {
            refresh()
            request()
        }
    }

    fun refresh() {
        refresh?.cancel()
        refresh = scope.launch { permissions() }
    }

    private suspend fun permissions(): MiSyncAccess {
        val granted = access()
        currentCoroutineContext().ensureActive()
        val previous = state.value
        mutable.value = previous.copy(
            connected = reader != null,
            installed = granted.mi != MiFitness.ABSENT,
            bandConnectedAllowed = granted.mi == MiFitness.HOLDS_BAND,
            heartGranted = if (granted.checkFailed) previous.heartGranted else granted.heart,
            backgroundGranted = if (granted.checkFailed) previous.backgroundGranted else granted.background,
            backgroundSupported = if (granted.checkFailed) previous.backgroundSupported else granted.supportsBackground,
            scheduled = if (previous.enabled && granted.checkFailed) MiSyncJob.scheduled(app)
                else MiSyncJob.schedule(app, previous.enabled && granted.canSchedule),
        )
        return granted
    }

    fun connect(service: MiChartReader) {
        reader = service
        mutable.value = state.value.copy(connected = true)
        request()
    }

    fun disconnect(service: MiChartReader) {
        if (reader !== service) return
        reader = null
        mutable.value = state.value.copy(connected = false)
    }

    fun resumed(host: MiSyncHost) {
        foreground = host
        request()
    }

    fun paused(host: MiSyncHost) {
        if (foreground === host) foreground = null
    }

    fun miVisible(service: MiChartReader, newWindow: Boolean) {
        if (reader !== service || !state.value.enabled || check?.isActive == true) return
        val now = SystemClock.elapsedRealtime()
        if (!newWindow && lastEvent?.let { now - it in 0 until 30_000L } == true) return
        lastEvent = now
        request()
    }

    fun request() {
        if (!state.value.enabled) return
        if (check?.isActive == true) {
            requested = true
            return
        }
        val token = epoch
        check = scope.launch {
            do {
                requested = false
                delay(1_600)
                if (token == epoch) visible()
            } while (requested && token == epoch)
        }
    }

    suspend fun visible() {
        val token = epoch
        lock.withLock { runCheck(token, background = false) }
    }

    suspend fun background() {
        val token = epoch
        if (!state.value.enabled) return
        lock.withLock { runCheck(token, background = true) }
    }

    private fun outcome(result: MiResult) {
        val now = System.currentTimeMillis()
        prefs.edit().putLong("checked", now).putString("result", result.status.name).putInt("saved", result.count).apply()
        mutable.value = state.value.copy(status = result.status, saved = result.count, lastChecked = now)
    }

    private fun timingWorkout() = TimerService.state.value != null || TimerSnapshots.exists(app)

    private suspend fun checkProvider(ids: List<String>, access: MiSyncAccess, valid: () -> Boolean): MiSyncStatus? {
        if (ids.isEmpty()) return null
        if (access.checkFailed) return MiSyncStatus.FAILED
        if (!access.heart || !access.canSchedule && foreground == null) return null
        return withTimeoutOrNull(45_000) {
            var status = MiSyncStatus.UP_TO_DATE
            for (id in ids) {
                if (!valid() || !access.canSchedule && foreground == null) return@withTimeoutOrNull MiSyncStatus.INTERRUPTED
                when (provider(id, valid)) {
                    HrReread.FAILED, HrReread.BAND_FAILED -> status = MiSyncStatus.FAILED
                    HrReread.FILLED -> Unit
                    else -> if (status != MiSyncStatus.FAILED) status = MiSyncStatus.NO_READINGS
                }
            }
            status
        } ?: MiSyncStatus.FAILED
    }

    private suspend fun recoverOffsets(sessions: List<Session>, valid: () -> Boolean) {
        val generation = app.repo.generation
        fun visible() = valid() && foreground != null && reader != null && app.repo.generation == generation && !timingWorkout()
        withTimeoutOrNull(8_000) {
            for (session in sessions) {
                if (!visible()) break
                if (HealthImport.workoutRecordIds(session).isEmpty()) continue
                val offset = try {
                    originalOffset(session)
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    null
                } ?: continue
                app.repo.saveWorkoutOffset(session, offset, ::visible)
            }
        }
    }

    private suspend fun runCheck(token: Long, background: Boolean) {
        val job = currentCoroutineContext().job
        fun valid() = token == epoch && state.value.enabled && job.isActive
        if (!valid()) return
        val previous = state.value.status
        try {
            val granted = permissions()
            if (!valid() || background && !granted.canSchedule && !granted.checkFailed) return
            if (!background && foreground == null && reader?.onMiScreen() != true) return
            if (timingWorkout() || app.repo.unfinishedSessionOnce() != null) return
            mutable.value = state.value.copy(status = MiSyncStatus.CHECKING)
            val work = app.repo.pendingMiSync()
            val result = checkProvider(work.providerIds, granted, ::valid)
            if (!valid()) return
            var pending = app.repo.pendingMiSync()
            if (!background && granted.mi != MiFitness.ABSENT && reader != null) {
                if (granted.exercise && foreground != null && pending.missingOffsets.isNotEmpty()) {
                    recoverOffsets(pending.missingOffsets, ::valid)
                    pending = app.repo.pendingMiSync()
                }
                if (valid() && pending.scans.isNotEmpty()) visit(pending.scans, ::valid)
            }
            if (!valid() || state.value.status != MiSyncStatus.CHECKING) return
            val gaps = pending.providerIds.isNotEmpty() || pending.scans.isNotEmpty() || pending.unverifiedTime
            val status = when {
                result == MiSyncStatus.FAILED || result == MiSyncStatus.INTERRUPTED -> result
                !background && reader != null && granted.mi != MiFitness.ABSENT && pending.scans.isEmpty() &&
                    pending.unverifiedTime -> MiSyncStatus.UNVERIFIED_TIME
                result == MiSyncStatus.UP_TO_DATE && gaps -> MiSyncStatus.NO_READINGS
                else -> result ?: return
            }
            outcome(MiResult(status))
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            if (valid()) outcome(MiResult(MiSyncStatus.INTERRUPTED))
        } catch (_: Exception) {
            if (valid()) outcome(MiResult(MiSyncStatus.FAILED))
        } finally {
            if (token == epoch && state.value.status in setOf(MiSyncStatus.CHECKING, MiSyncStatus.READING_CHART)) {
                mutable.value = state.value.copy(status = previous)
            }
        }
    }

    private suspend fun visit(scans: List<MiScan>, valid: () -> Boolean) {
        val service = reader ?: return
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("lastVisit", 0) in 0 until 2 * 60_000L) return
        val queue = schedule.due(scans, now).take(3)
        if (queue.isEmpty()) return
        val host = if (service.onMiScreen()) {
            if (!service.readyForScan()) return
            null
        } else foreground?.takeIf { it.canLaunch() } ?: return
        val generation = queue.first().generation
        val began = service.interruption
        fun allowed() = valid() && reader === service && service.interruption == began &&
            app.repo.generation == generation && TimerService.state.value == null
        if (timingWorkout() || app.repo.unfinishedSessionOnce() != null || !allowed()) return
        if (host != null && (foreground !== host || !host.canLaunch())) return
        prefs.edit().putLong("lastVisit", now).apply()
        mutable.value = state.value.copy(status = MiSyncStatus.READING_CHART)
        Toast.makeText(app, "Khon is reading heart rate. Leave Mi Fitness to stop.", Toast.LENGTH_SHORT).show()
        val start = SystemClock.elapsedRealtime()
        var saved = 0
        for ((i, target) in queue.withIndex()) {
            if (i > 0 && SystemClock.elapsedRealtime() - start > 25_000) break
            val scan = if (i == 0) target else app.repo.pendingMiSync().scans.singleOrNull {
                it.session == target.session && it.day == target.day && it.zone == target.zone
            } ?: continue
            if (!allowed() || i > 0 && !service.onMiScreen()) return
            schedule.attempted(scan, System.currentTimeMillis())
            val result = withTimeoutOrNull(scan.chartTimeoutMs) {
                val active = currentCoroutineContext().job
                fun reading() = active.isActive && allowed()
                val open = if (i == 0) host?.let { it::launchMiFitness } else null
                service.read(scan, open, ::reading) { values ->
                    app.repo.saveMiScan(scan, values) { reading() && service.onMiScreen() && reading() }
                }
            } ?: MiResult(MiSyncStatus.INTERRUPTED)
            if (!valid()) return
            schedule.attempted(scan, System.currentTimeMillis(), result.status)
            prefs.edit().putLong("lastVisit", System.currentTimeMillis()).apply()
            saved += result.count
            outcome(if (saved > 0) MiResult(MiSyncStatus.SAVED, saved) else result)
            if (result.status != MiSyncStatus.SAVED && result.status != MiSyncStatus.NO_READINGS) return
        }
        if (allowed() && service.onMiScreen()) host?.returnToKhon()
    }
}
