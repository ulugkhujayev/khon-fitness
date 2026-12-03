package dev.mirzohidkhon.khonfitness.timer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import java.util.Locale
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import dev.mirzohidkhon.khonfitness.KhonApp
import dev.mirzohidkhon.khonfitness.MainActivity
import dev.mirzohidkhon.khonfitness.R
import dev.mirzohidkhon.khonfitness.band.BandConnector
import dev.mirzohidkhon.khonfitness.band.BandKey
import dev.mirzohidkhon.khonfitness.band.BandLink
import dev.mirzohidkhon.khonfitness.band.HeartPoint
import dev.mirzohidkhon.khonfitness.band.LiveHeart
import dev.mirzohidkhon.khonfitness.band.plusSample
import dev.mirzohidkhon.khonfitness.band.RfcommConnector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import dev.mirzohidkhon.khonfitness.data.BandHrSink
import dev.mirzohidkhon.khonfitness.data.Clocks
import dev.mirzohidkhon.khonfitness.data.EndedRun
import dev.mirzohidkhon.khonfitness.data.SystemClocks
import dev.mirzohidkhon.khonfitness.data.KhonRepository
import dev.mirzohidkhon.khonfitness.data.TimerCommit
import dev.mirzohidkhon.khonfitness.data.TimerControl
import dev.mirzohidkhon.khonfitness.data.HaltedRun
import dev.mirzohidkhon.khonfitness.data.newId

/** Foreground service that owns the countdown. UI observes [TimerService.state]. */
class TimerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loop: Job? = null
    private var tone: ToneGenerator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val cues = CueGate()
    private var cueJob: Job? = null
    private var lastTickNanos = 0L
    private var finishing = false
    private var teardown: Job? = null
    private var restoring: Job? = null
    private var beginning: Job? = null
    private var beginningRun: String? = null
    private var commands: Job? = null
    private var link: BandLink? = null
    private var linking: Job? = null
    private var linkRun: String? = null
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                silence()
                state.value?.takeIf { !it.done && !it.awaitingStart }?.let {
                    state.value = it.copy(paused = true, instant = SystemClock.elapsedRealtime())
                    updateNotification(state.value!!)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        live = this
        androidx.core.content.ContextCompat.registerReceiver(this, noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        // Persist on transitions only (phase, pause, start, countdown, speed); the remaining time follows from the wall clock.
        scope.launch {
            var saved: List<Any?>? = null
            state.collect { s ->
                if (s == null || s.done) { saved = null; return@collect }
                val key = listOf(s.sessionId, s.runId, s.index, s.paused, s.awaitingStart, s.preparing, s.speed, s.clock?.number, s.clock?.broken)
                if (key != saved) { saved = key; TimerSnapshots.save(this@TimerService, s, wall.wallMs()) }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastTickNanos = SystemClock.elapsedRealtimeNanos()
        when (intent?.action) {
            ACTION_START -> {
                if (continueExisting(intent.getStringExtra("sessionId") ?: "", stretch = false)) return START_STICKY
                if (!admits(intent.getStringExtra("sessionId") ?: "")) return refused()
                val phases = buildPhases(intent.getIntExtra("warmup", 0), intent.getIntExtra("work", 240), intent.getIntExtra("rest", 180), intent.getIntExtra("rounds", 4))
                val s = TimerState(intent.getStringExtra("sessionId") ?: "", intent.getStringExtra("title") ?: "Timer", phases, remaining = phases.firstOrNull()?.seconds?.toDouble() ?: 0.0, speed = intent.getDoubleExtra("speed", 1.0), awaitingStart = true, startedAt = wall.wallMs(), runId = newId())
                if (phases.isEmpty()) { stopSelf(); return START_NOT_STICKY }
                stopLink()
                finished.value = null
                state.value = s
                startInForeground(s)
                runLoop()
            }
            ACTION_START_STRETCH -> {
                if (continueExisting(intent.getStringExtra("sessionId") ?: "", stretch = true)) return START_STICKY
                if (!admits(intent.getStringExtra("sessionId") ?: "")) return refused()
                val phases = Json.decodeFromString<List<Phase>>(intent.getStringExtra("steps") ?: "[]")
                val s = TimerState(intent.getStringExtra("sessionId") ?: "", intent.getStringExtra("title") ?: "Stretching", phases, remaining = phases.firstOrNull()?.seconds?.toDouble() ?: 0.0, speed = intent.getDoubleExtra("speed", 1.0), stretch = true, startedAt = wall.wallMs(), runId = newId())
                if (phases.isEmpty()) { stopSelf(); return START_NOT_STICKY }
                stopLink()
                finished.value = null
                state.value = s
                startInForeground(s)
                runLoop()
            }
            ACTION_BEGIN -> {
                val s = state.value ?: return START_NOT_STICKY
                if (s.stretch) {
                    val next = s.beginRun(null, wall.wallMs(), SystemClock.elapsedRealtime())
                    if (next != s) { state.value = next; silence(); beep(short = true); updateNotification(next) }
                } else beginRun(s)
            }
            ACTION_SKIP -> forLiveRun { s ->
                if (!s.done) {
                    silence()
                    val next = s.skipAt(SystemClock.elapsedRealtime())
                    state.value = next
                    if (next.done) finish(early = false)
                    else { say("Ready for ${phaseSpeech(next)}"); updateNotification(next) }
                }
            }
            ACTION_BACK -> forLiveRun { s ->
                val next = s.back()
                if (next != s) { silence(); state.value = next; say("Ready for ${phaseSpeech(next)}"); updateNotification(next) }
            }
            ACTION_PAUSE -> forLiveRun { s ->
                if (!s.done && !s.awaitingStart) {
                    state.value = s.copy(paused = true, instant = SystemClock.elapsedRealtime()); silence(); updateNotification(state.value!!)
                }
            }
            ACTION_RESUME -> forLiveRun { s ->
                if (s.paused && !s.awaitingStart && !s.done) {
                    lastTickNanos = SystemClock.elapsedRealtimeNanos()
                    state.value = s.copy(paused = false, instant = lastTickNanos / 1_000_000L); updateNotification(state.value!!)
                }
            }
            ACTION_STOP -> if (state.value == null) finish(early = true) else forLiveRun { finish(early = true) }
            // A null intent is the system restarting the sticky service after it killed the process.
            ACTION_RESTORE, null -> restore(intent?.getStringExtra(EXTRA_RUN))
        }
        return if (state.value?.done == false || restoring?.isActive == true) START_STICKY else START_NOT_STICKY
    }

    /**
     * A screen that starts the timer already running, or the one a snapshot holds (the screen came back from Recents
     * after process death), continues it instead of starting over. Stretch runs match by routine.
     */
    private fun continueExisting(sessionId: String, stretch: Boolean): Boolean {
        fun same(id: String) = if (stretch) id.substringBefore(":") == sessionId.substringBefore(":") else id == sessionId
        state.value?.takeIf { !it.done && it.stretch == stretch && same(it.sessionId) }?.let { startInForeground(it); return true }
        if (state.value != null) return false
        val now = wall.wallMs()
        val snap = TimerSnapshots.load(this)?.takeIf { it.state.stretch == stretch && same(it.state.sessionId) && !it.expired(now) } ?: return false
        if (!admits(snap.state.sessionId)) return false
        restoring?.cancel()
        val s = snap.advancedAt(now, SystemClock.elapsedRealtime())
        finished.value = null
        state.value = s
        startInForeground(s)
        runLoop()
        if (s.done) finish(early = false) else { updateNotification(s); startLink(s) }
        return true
    }

    /** Whether a run of [sessionId] may start or come back now: no delete, Replace or reset holds it ([KhonRepository.admitsTimer]). */
    private fun admits(sessionId: String): Boolean = (applicationContext as KhonApp).repo.admitsTimer(sessionId)

    private fun refused(): Int {
        if (state.value == null) stopSelf()
        return if (state.value?.done == false) START_STICKY else START_NOT_STICKY
    }

    /**
     * Brings back the live timer from its snapshot, advanced by the time the process was dead, then commits every
     * pending result once. A run that reached its end while the process was dead ends as a live run does ([endRun]),
     * and that end commits them together with its own. A run that a delete, Replace or reset holds stays in its
     * snapshot. The run [trusted] that a failed removal stopped comes back without the open-session check: a Merge
     * meanwhile may have finished its session.
     */
    private fun restore(trusted: String? = null) {
        if (state.value != null) return
        if (restoring?.isActive == true) { if (trusted == null) return else restoring?.cancel() }
        val app = applicationContext as KhonApp
        val snap = TimerSnapshots.load(this)
        if (snap == null) { drainPending(app); return stopIfIdle() }
        restoring = scope.launch {
            val open = if (snap.state.runId == trusted) true else runCatching { withContext(Dispatchers.IO) { stillOpen(app.repo, snap.state) } }.getOrNull()
            val s = when {
                open == null || state.value != null || !admits(snap.state.sessionId) -> null
                !open || snap.expired(wall.wallMs()) -> { TimerSnapshots.clearRun(app, snap.state); null }
                else -> snap.advancedAt(wall.wallMs(), SystemClock.elapsedRealtime())
            }
            when {
                s == null -> drainPending(app)
                s.done -> { TimerSnapshots.save(app, s, wall.wallMs()); app.scope.launch { endRun(app, s) } }
                // Android can refuse a foreground start from the background; the snapshot stays for the next app open.
                runCatching { startInForeground(s) }.isFailure -> drainPending(app)
                else -> { finished.value = null; state.value = s; runLoop(); updateNotification(s); startLink(s); drainPending(app) }
            }
            stopIfIdle()
        }
    }

    private fun drainPending(app: KhonApp) { if (TimerSnapshots.hasPending(app)) app.scope.launch { drain(app.repo, app) } }

    private fun stopIfIdle() { if (state.value == null) stopSelf() }

    /**
     * A command that can act later than it was given (Stop, Skip, Back, Pause, Resume): it waits for the Start write
     * and for the commands given before it, then acts only while the live run is the one it was given for. A run that
     * got its number during the wait is the same run.
     */
    private fun forLiveRun(act: (TimerState) -> Unit) {
        val given = state.value ?: return
        val waits = listOfNotNull(beginning, commands).filter { it.isActive }
        if (waits.isEmpty()) return act(given)
        commands = scope.launch {
            waits.joinAll()
            state.value?.takeIf { sameRunId(it, given) }?.let(act)
        }
    }

    /**
     * The Start action of a cardio run, from the screen or the notification: the session gives the run its number,
     * then the run begins with the anchor of that instant. Without a number (the session is gone, the write failed)
     * it begins without a clock.
     */
    private fun beginRun(s: TimerState) {
        if (s.done || !s.awaitingStart || (beginning?.isActive == true && beginningRun == s.runId)) return
        val app = applicationContext as KhonApp
        beginningRun = s.runId
        beginning = scope.launch {
            val start = runCatching { withContext(Dispatchers.IO) { app.repo.startTimerRun(s.sessionId) } }.getOrNull()
            val current = state.value?.takeIf { sameRunId(it, s) && it.awaitingStart && !it.done } ?: return@launch
            val elapsed = SystemClock.elapsedRealtime()
            val next = current.beginRun(start, wall.wallMs(), elapsed)
            lastTickNanos = elapsed * 1_000_000L
            state.value = next; silence(); beep(short = true); updateNotification(next)
            startLink(next)
        }
    }

    /**
     * The band link of a begun interval run: only with a valid band key and the Bluetooth permission. It follows the
     * stored key for the whole run: a removed key ends the link, a saved one starts it again. It runs on its own
     * threads, sets [heart], and hands each value with the wall time of its arrival to [bandHr] for the run's session,
     * in a pause too; a failure there ends in Off or a reconnect, never in the timer.
     */
    private fun startLink(s: TimerState) {
        if (s.stretch || s.done || s.awaitingStart || linkRun == s.runId) return
        stopLink()
        linkRun = s.runId
        val context = applicationContext
        val connector = bandConnector
        val sink = runCatching { bandHr(context) }.getOrNull()
        linking = scope.launch {
            try {
                val keys = withContext(Dispatchers.IO) { BandKey.of(context) }
                keys.flow.flowOn(Dispatchers.IO).collect { hex ->
                dropLink()
                val permitted = hex != null && runCatching { withContext(Dispatchers.IO) { RfcommConnector.permitted(context) } }.getOrDefault(false)
                if (!permitted || hex == null || linkRun != s.runId) return@collect
                runCatching {
                    BandLink(BandKey.secretOf(hex), connector(context), onHeart = { heartState.value = it }, phoneName = Build.MODEL.orEmpty(),
                        sdk = Build.VERSION.SDK_INT, now = SystemClock::elapsedRealtime, log = { Log.i(BAND_TAG, it) },
                        onSample = { bpm -> sink?.let { k -> runCatching { k.record(s.sessionId, wall.wallMs(), bpm) } }; addSample(s.runId, bpm) }).also { link = it }.start()
                }.onFailure { dropLink() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                dropLink()
            }
        }
    }

    private fun stopLink() {
        linking?.cancel()
        linking = null
        linkRun = null
        dropLink()
        traceState.value = emptyList()
    }

    /** Ends the current band link and shows Off; the run, and the wish for a link, stay. */
    private fun dropLink() {
        link?.let { runCatching { it.stop() } }
        link = null
        heartState.value = LiveHeart.Off
    }

    /**
     * Ends the live timer without its result, for a delete, a Replace import and a reset: the snapshot stays, saved as
     * the run stands now. Returns the run it stopped.
     */
    private fun halt(): HaltedRun? {
        val s = state.value
        if (s != null && !s.done) TimerSnapshots.save(this, s, wall.wallMs())
        restoring?.cancel()
        beginning?.cancel()
        commands?.cancel()
        loop?.cancel()
        teardown?.cancel()
        stopLink()
        finishing = true
        silence()
        state.value = null
        finished.value = null
        wakeLock?.let { if (it.isHeld) it.release() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        return s?.let { HaltedRun(it.sessionId, it.runId) }
    }

    private fun runLoop() {
        loop?.cancel()
        teardown?.cancel()
        finishing = false
        tone?.release()
        tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 80) }.getOrNull()
        if (wakeLock == null) wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "khon:timer").apply { setReferenceCounted(false) }
        state.value?.let { syncWakeLock(it) }
        if (tts == null) tts = TextToSpeech(this) { status ->
            scope.launch {
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    tts?.language = Locale.US
                    tts?.setAudioAttributes(workoutSpeechAttributes())
                }
            }
        }
        state.value?.takeIf { it.active }?.let { say(phaseSpeech(it)) }
        lastTickNanos = state.value?.instant?.let { it * 1_000_000L } ?: SystemClock.elapsedRealtimeNanos()
        loop = scope.launch {
            while (true) {
                delay(50)
                val now = SystemClock.elapsedRealtimeNanos()
                val dt = (now - lastTickNanos) / 1e9
                lastTickNanos = now
                val before = state.value ?: break
                if (before.done) break
                val ticked = before.tickAt(dt, now / 1_000_000L)
                val next = if (ticked.index != before.index) ticked.checkClock(wall.wallMs(), now / 1_000_000L) else ticked
                if (next == before) continue
                state.value = next
                if (next.done) { finish(early = false); break }
                when {
                    next.index != before.index -> {
                        beep(short = false)
                        say(if (next.awaitingStart) "Stretch complete. Next, ${phaseSpeech(next)}" else phaseSpeech(next))
                        updateNotification(next)
                    }
                    before.preparing -> {
                        if (!next.preparing) { vibrate(200); say("Go"); updateNotification(next) }
                        else if (kotlin.math.ceil(next.preparation) != kotlin.math.ceil(before.preparation)) beep(short = true)
                    }
                    next.active -> {
                        val whole = kotlin.math.ceil(next.remaining).toInt()
                        val previousWhole = kotlin.math.ceil(before.remaining).toInt()
                        if (whole != previousWhole) {
                            if (whole in 1..3) beep(short = true)
                            if (whole == 10 && next.phase.seconds > 20 && next.phase.reps == 0) say("ten seconds")
                            if (next.phase.reps > 0) {
                                val per = next.phase.seconds.toDouble() / next.phase.reps
                                val rep = ((next.phase.seconds - next.remaining) / per).toInt()
                                val previousRep = ((before.phase.seconds - before.remaining) / per).toInt()
                                if (rep in 1..next.phase.reps && rep != previousRep) say(rep.toString())
                            }
                        }
                    }
                }
            }
        }
    }
    private fun silence() { if (cues.cancel()) runCatching { tts?.stop() }; tone?.stopTone() }

    private fun phaseSpeech(s: TimerState): String = if (s.stretch) s.phase.label + (if (s.phase.side.isNotEmpty()) ", " + s.phase.side.lowercase() else "") + (if (s.phase.reps > 0) ", ${s.phase.reps} reps" else "") else when (s.phase.kind) {
        PhaseKind.WARMUP -> "Warm up, ${minutesWords(s.phase.seconds)}"
        PhaseKind.WORK -> "Round ${s.phase.round} of ${s.rounds}. Go"
        PhaseKind.REST -> "Rest, ${minutesWords(s.phase.seconds)}"
        PhaseKind.DONE -> "Done"
    }
    private fun minutesWords(sec: Int): String = if (sec % 60 == 0) "${sec / 60} minute" + (if (sec / 60 == 1) "" else "s") else "$sec seconds"
    /** Rapid skips must not hammer the speech engine: cues closer than 300 ms collapse into the latest one. */
    private fun say(text: String) {
        if (!ttsReady) return
        val now = cues.offer(text, SystemClock.elapsedRealtime())
        if (now != null) speak(now) else if (cueJob?.isActive != true) cues.dueAt()?.let { due ->
            cueJob = scope.launch { delay(due - SystemClock.elapsedRealtime()); cues.poll(SystemClock.elapsedRealtime())?.let(::speak) }
        }
    }
    private fun speak(text: String) { if (ttsReady) runCatching { tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "khon") } }

    private fun finish(early: Boolean) {
        if (finishing) return
        finishing = true
        loop?.cancel()
        stopLink()
        silence()
        val s = state.value
        if (s != null) {
            val elapsed = s.elapsed.toInt()
            val done = s.finishedAt(wall.wallMs(), SystemClock.elapsedRealtime())
            state.value = done
            // Before any later command: a cardio result moves to the pending store, a stretch stays in the live slot.
            TimerSnapshots.save(this, done, wall.wallMs())
            if (!early) { beep(short = false); say(if (s.stretch) "Routine done" else "All rounds done") }
            // The service writes the duration itself, so it survives even when no screen is watching.
            val app = applicationContext as KhonApp
            app.scope.launch {
                endRun(app, done)
                withContext(Dispatchers.Main) {
                    if (sameRun(state.value, done)) {
                        finished.value = FinishedTimer(s.sessionId, elapsed, early)
                        state.value = null
                    }
                }
            }
        }
        wakeLock?.let { if (it.isHeld) it.release() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        teardown = scope.launch { if (!early) delay(1800); stopSelf() }
    }

    private fun beep(short: Boolean) {
        runCatching { tone?.startTone(if (short) ToneGenerator.TONE_PROP_BEEP else ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, if (short) 150 else 900) }
        vibrate(if (short) 60 else 500)
    }

    private fun vibrate(ms: Long) {
        val v = if (Build.VERSION.SDK_INT >= 31) (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator else @Suppress("DEPRECATION") getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        runCatching { v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)) }
    }

    private fun startInForeground(s: TimerState) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Interval timer", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false); lockscreenVisibility = Notification.VISIBILITY_PUBLIC })
        val n = notification(s)
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(NOTIFICATION_ID, n)
    }

    private fun syncWakeLock(s: TimerState) {
        wakeLock?.let {
            if (s.done || s.paused || s.awaitingStart) { if (it.isHeld) it.release() }
            else if (!it.isHeld) it.acquire(3 * 60 * 60 * 1000L)
        }
    }

    private fun updateNotification(s: TimerState) {
        syncWakeLock(s)
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, notification(s))
    }

    private fun notification(s: TimerState): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP }, PendingIntent.FLAG_IMMUTABLE)
        fun action(a: String) = PendingIntent.getService(this, a.hashCode(), Intent(this, TimerService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
        val phase = if (s.done) "Done" else if (s.stretch) s.phase.label + (if (s.phase.side.isNotEmpty()) " · " + s.phase.side else "") else when (s.phase.kind) { PhaseKind.WARMUP -> "Warm-up"; PhaseKind.WORK -> "Work ${s.phase.round}/${s.rounds}"; PhaseKind.REST -> "Rest ${s.phase.round}/${s.rounds}"; PhaseKind.DONE -> "Done" }
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_timer)
            .setContentTitle(if (s.done) s.title else "$phase · ${s.title}")
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
        when {
            s.done -> b.setContentText("Done")
            s.awaitingStart -> b.setContentText("Ready · ${mmss(s.remaining)}")
            s.paused -> b.setContentText("Paused · ${mmss(if (s.preparing) s.preparation else s.remaining)}")
            else -> b.setUsesChronometer(true).setChronometerCountDown(true)
                .setWhen(System.currentTimeMillis() + (if (s.preparing) s.preparation * 1000 else s.remaining * 1000 / s.speed).toLong()).setShowWhen(true)
        }
        if (!s.done) {
            b.addAction(0, when { s.awaitingStart -> "Start"; s.paused -> "Resume"; else -> "Pause" },
                action(when { s.awaitingStart -> ACTION_BEGIN; s.paused -> ACTION_RESUME; else -> ACTION_PAUSE }))
            if (s.stretch) b.addAction(0, "Skip", action(ACTION_SKIP))
            b.addAction(0, "Stop", action(ACTION_STOP))
        }
        return b.build()
    }

    override fun onDestroy() {
        if (live === this) live = null
        unregisterReceiver(noisyReceiver)
        stopLink()
        scope.cancel()
        tone?.release()
        wakeLock?.let { if (it.isHeld) it.release() }
        ttsReady = false
        tts?.let { runCatching { it.stop(); it.shutdown() } }
        tts = null
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "timer"; const val NOTIFICATION_ID = 41
        const val ACTION_START = "start"; const val ACTION_PAUSE = "pause"; const val ACTION_RESUME = "resume"; const val ACTION_STOP = "stop"
        const val ACTION_START_STRETCH = "start_stretch"; const val ACTION_SKIP = "skip"; const val ACTION_BACK = "back"
        const val ACTION_BEGIN = "begin"; const val ACTION_RESTORE = "restore"
        private const val EXTRA_RUN = "runId"
        val state = MutableStateFlow<TimerState?>(null)
        val finished = MutableStateFlow<FinishedTimer?>(null)
        private val heartState = MutableStateFlow<LiveHeart>(LiveHeart.Off)
        /** The band's heart rate during an interval run; [LiveHeart.Off] whenever no band link is wanted. */
        val heart: StateFlow<LiveHeart> = heartState.asStateFlow()
        private val traceState = MutableStateFlow<List<HeartPoint>>(emptyList())
        /**
         * The band's values of the current interval run, on its run time. Memory only: it is never stored, and it is
         * empty again when the link of the run ends (Stop, the run's end, a new run, the service's end).
         */
        val trace: StateFlow<List<HeartPoint>> = traceState.asStateFlow()

        /** A value from the band link of run [runId]; it joins [trace] only while that run is counting. */
        private fun addSample(runId: String, bpm: Int) {
            runCatching {
                val s = state.value
                if (acceptsSample(s, runId)) traceState.update { it.plusSample(s!!.elapsed.toFloat(), bpm) }
            }
        }
        private const val BAND_TAG = "KhonBand"
        /** How the service reaches the band; tests put a fake socket here. */
        @Volatile internal var bandConnector: (Context) -> BandConnector = ::RfcommConnector
        /** Where the service stores each band value of a run; tests put a fake writer here. */
        @Volatile internal var bandHr: (Context) -> BandHrSink = { (it.applicationContext as KhonApp).bandHrWriter }
        @Volatile private var live: TimerService? = null
        /** The wall clock of every clock fact the service takes; elapsed realtime comes from [SystemClock]. */
        @Volatile internal var wall: Clocks = SystemClocks

        /** Stops the live timer without writing its result ([halt]); its snapshot stays. Returns the run it stopped. */
        suspend fun halt(): HaltedRun? = withContext(Dispatchers.Main.immediate) { haltLive() }

        private fun haltLive(): HaltedRun? =
            live?.halt() ?: state.value?.let { HaltedRun(it.sessionId, it.runId) }.also { state.value = null }

        /**
         * [halt] when the live run is [sessionId]'s; the run it stopped. Another session's delete does not wait for the
         * main thread: a run of [sessionId] that starts after it checked is refused by the repository's block.
         */
        suspend fun haltFor(sessionId: String): HaltedRun? {
            if (state.value?.sessionId != sessionId) return null
            return withContext(Dispatchers.Main.immediate) {
                if (state.value?.sessionId != sessionId) null else haltLive()
            }
        }

        fun start(context: Context, sessionId: String, title: String, warmup: Int, work: Int, rest: Int, rounds: Int, speed: Double = 1.0) {
            val i = Intent(context, TimerService::class.java).setAction(ACTION_START)
                .putExtra("sessionId", sessionId).putExtra("title", title).putExtra("warmup", warmup).putExtra("work", work).putExtra("rest", rest).putExtra("rounds", rounds).putExtra("speed", speed)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        }
        /** sessionId is "routineId:sessionId". */
        fun startStretch(context: Context, sessionId: String, title: String, steps: List<Phase>, speed: Double = 1.0) {
            val i = Intent(context, TimerService::class.java).setAction(ACTION_START_STRETCH)
                .putExtra("sessionId", sessionId).putExtra("title", title).putExtra("steps", Json.encodeToString(steps)).putExtra("speed", speed)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        }
        /** App start: if the system killed the process mid-workout, the service restores the timer. */
        fun restore(context: Context) {
            if (state.value == null && TimerSnapshots.exists(context)) runCatching { context.startService(Intent(context, TimerService::class.java).setAction(ACTION_RESTORE)) }
        }
        /** After a failed removal: brings back run [runId] from its snapshot, also when its session is finished now. */
        fun resumeRun(context: Context, runId: String) {
            runCatching { context.startService(Intent(context, TimerService::class.java).setAction(ACTION_RESTORE).putExtra(EXTRA_RUN, runId)) }
        }
        fun send(context: Context, action: String) { context.startService(Intent(context, TimerService::class.java).setAction(action)) }
    }
}

/**
 * The end of a run, live or restored, after [TimerSnapshots.save] took it out of the live slot in memory. A stretch run
 * writes its session and clears its own snapshot. A cardio result is staged on disk ([TimerSnapshots.stage], tried
 * again when the write fails), then every pending result commits ([drain]). False when the result could not be
 * staged: the live snapshot on disk then brings the run back at the next start. Repeating it for the same state
 * changes nothing.
 */
internal suspend fun endRun(app: KhonApp, s: TimerState): Boolean = endRun(app.repo, app, s)

internal suspend fun endRun(repo: KhonRepository, context: Context, s: TimerState, retryMs: Long = STAGE_RETRY_MS): Boolean {
    if (s.stretch) {
        runCatching { stretchResult(s, java.time.LocalDate.now())?.let { repo.recordStretchSession(it) } } // written once per session id
        TimerSnapshots.clearRun(context, s)
        return true
    }
    if (PendingRun.of(s) == null) return true
    repeat(STAGE_TRIES) { attempt ->
        if (attempt > 0) delay(retryMs)
        if (withContext(Dispatchers.IO) { TimerSnapshots.stage(context, s) }) {
            drain(repo, context)
            return true
        }
    }
    return false
}

private const val STAGE_TRIES = 5
private const val STAGE_RETRY_MS = 500L
private const val DRAIN_PASSES = 3
private val draining = Mutex()

/** A cardio run's end: its result; once the outcome settles, only this run's pending entry and live snapshot go. */
internal suspend fun recordRun(repo: KhonRepository, context: Context, s: TimerState, generation: Long?): TimerCommit =
    repo.endTimerRun(generation) {
        EndedRun(s.runResult(), valid = { !TimerSnapshots.revoked(context, s.runId) }) { TimerSnapshots.settle(context, s); TimerSnapshots.clearRun(context, s) }
    }

internal suspend fun commitPending(app: KhonApp): List<TimerCommit> = drain(app.repo, app)

/**
 * Commits every pending result, one drain at a time. A result refused because an import or a reset ran meanwhile
 * ([TimerCommit.RETRY]) is tried again in the same drain, against the data that import left.
 */
internal suspend fun drain(repo: KhonRepository, context: Context): List<TimerCommit> = draining.withLock {
    val outcomes = mutableListOf<TimerCommit>()
    var passes = 0
    do {
        val pass = commitPass(repo, context)
        outcomes += pass
        passes++
    } while (TimerCommit.RETRY in pass && passes < DRAIN_PASSES)
    outcomes
}

/** One pass over the pending results, the outcome of each result tried. */
internal suspend fun commitPending(repo: KhonRepository, context: Context): List<TimerCommit> = draining.withLock { commitPass(repo, context) }

/**
 * Commits the pending results in the order their runs ended. A result of a session whose earlier result did not
 * settle waits for it, so two results of one session commit in the order of their ends.
 */
private suspend fun commitPass(repo: KhonRepository, context: Context): List<TimerCommit> {
    val unsettled = mutableSetOf<String>()
    return TimerSnapshots.pending(context).mapNotNull { entry ->
        if (entry.sessionId in unsettled) return@mapNotNull null
        repo.endTimerRun { TimerSnapshots.pending(context).find { it == entry }?.let { EndedRun(it.result()) { TimerSnapshots.settle(context, it) } } }
            .also { if (!it.settled) unsettled += entry.sessionId }
    }
}

/** The timer as [KhonRepository] stops, clears and brings back for a delete, a Replace import and a reset. */
class ServiceTimerControl(private val context: Context) : TimerControl {
    override suspend fun halt(): HaltedRun? = TimerService.halt()
    override fun clear() = TimerSnapshots.clearAll(context)
    override fun resume(halted: HaltedRun?) = if (halted != null) TimerService.resumeRun(context, halted.runId) else TimerService.restore(context)
    override fun resultPending(): Boolean = TimerService.wall.let { TimerSnapshots.resultPending(context, it.wallMs(), it.elapsedMs()) }
    override suspend fun haltFor(sessionId: String): HaltedRun? = TimerService.haltFor(sessionId)
    override fun clearFor(sessionId: String, halted: HaltedRun?) = TimerSnapshots.clear(context, sessionId, halted?.runId)
}

/**
 * A stretch run's session, with the routine name captured when the run started. Stretch runs count only after one
 * completed stretch or 30 s of stretching; skipping through the list is not a session (null).
 */
internal fun stretchResult(s: TimerState, date: java.time.LocalDate): dev.mirzohidkhon.khonfitness.data.StretchSession? =
    if (s.completed > 0 || s.elapsed >= 30.0) dev.mirzohidkhon.khonfitness.data.StretchSession(
        id = s.sessionId, routineId = s.sessionId.substringBefore(":"), routineName = s.title, date = date.format(dev.mirzohidkhon.khonfitness.data.ISO),
        startedAt = s.startedAt, totalSec = s.elapsed.toInt(), completed = s.completed, skipped = s.skipped,
    ) else null

/** A snapshot is stale once its cardio session is gone or finished, or its stretch routine is gone or already recorded. */
internal suspend fun stillOpen(repo: dev.mirzohidkhon.khonfitness.data.KhonRepository, s: TimerState): Boolean =
    if (s.stretch) repo.stretchRoutines.first().any { it.id == s.sessionId.substringBefore(":") } && repo.stretchSessions.first().none { it.id == s.sessionId }
    else repo.session(s.sessionId).first()?.finished == false

data class FinishedTimer(val sessionId: String, val elapsedSec: Int, val early: Boolean)

/** A band value of run [runId] counts for the trace only while that run is counting: not paused, not before Start, not in get ready, not done. */
internal fun acceptsSample(s: TimerState?, runId: String): Boolean = s != null && s.active && s.runId == runId

fun mmss(seconds: Double): String { val s = kotlin.math.ceil(seconds).toInt().coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }

/** Workout speech follows the user's media output and volume, including Bluetooth headphones. */
internal fun workoutSpeechAttributes(): AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
    .build()
