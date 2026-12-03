package dev.mirzohidkhon.khonfitness.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.mirzohidkhon.khonfitness.BuildConfig
import dev.mirzohidkhon.khonfitness.band.HeartPoint
import dev.mirzohidkhon.khonfitness.band.HeartZones
import dev.mirzohidkhon.khonfitness.band.LiveHeart
import dev.mirzohidkhon.khonfitness.band.MiFitness
import dev.mirzohidkhon.khonfitness.timer.PhaseKind
import dev.mirzohidkhon.khonfitness.timer.TimerService
import dev.mirzohidkhon.khonfitness.timer.TimerState
import dev.mirzohidkhon.khonfitness.timer.mmss
import dev.mirzohidkhon.khonfitness.ui.AppViewModel
import dev.mirzohidkhon.khonfitness.ui.LeaveIfSessionMissing
import dev.mirzohidkhon.khonfitness.ui.Routes
import dev.mirzohidkhon.khonfitness.ui.components.HeadMark
import dev.mirzohidkhon.khonfitness.ui.components.HeartChart
import dev.mirzohidkhon.khonfitness.ui.components.PLEX_BASELINE
import dev.mirzohidkhon.khonfitness.ui.components.baselineAt
import dev.mirzohidkhon.khonfitness.ui.components.zoneColor
import dev.mirzohidkhon.khonfitness.ui.theme.K
import dev.mirzohidkhon.khonfitness.ui.theme.PlexBold
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map

/** Spoken by the battery button. The phone may stop the app in the background; any phone maker can, so it names none. */
const val BATTERY_NOTE = "If the timer stops when the screen is off, allow Khon to run in the background in battery settings."

/** The app's own settings page, where its battery use is set (Battery, then Unrestricted on most phones). */
fun appSettingsIntent(packageName: String) =
    android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null))

/** Full-screen interval countdown over a live heart rate graph. The service owns the clock; this screen only shows it. */
@Composable
fun TimerScreen(vm: AppViewModel, nav: NavHostController, sessionId: String) {
    val context = LocalContext.current
    val state by TimerService.state.collectAsStateWithLifecycle()
    val finished by TimerService.finished.collectAsStateWithLifecycle()
    val sessionState by remember(sessionId) { vm.repo.session(sessionId).map { it to true } }.collectAsStateWithLifecycle(null to false)
    val session = sessionState.first
    LeaveIfSessionMissing(nav, "timer/{id}", sessionId, loaded = sessionState.second, missing = session == null)
    val exercises by vm.exercises.collectAsStateWithLifecycle()
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }

    val s = session
    val ex = exercises.find { it.id == s?.exerciseId }
    // Start the service once for this session if it is not running.
    LaunchedEffect(s?.id, ex?.id) {
        if (s != null && ex != null && state?.sessionId != s.id) TimerService.start(context, s.id, ex.name, ex.warmupSec, ex.workSec, ex.restSec, ex.rounds)
    }
    val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
    var batteryOk by remember { mutableStateOf(pm.isIgnoringBatteryOptimizations(context.packageName)) }
    val batteryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { batteryOk = pm.isIgnoringBatteryOptimizations(context.packageName) }
    // Every exit (the run's end, the safety net, system Back) leaves this screen at most once, and only from the top.
    val exit = rememberExitGuard(nav)
    fun toForm() = exit { exit.leave { nav.navigate(Routes.cardio(sessionId)) { popUpTo(Routes.TODAY) } } }
    // The service stores the duration and then posts [finished]; this screen only leaves.
    // Clear the flag after navigating: clearing first changes this effect's key and cancels it mid-way.
    LaunchedEffect(finished) {
        val f = finished ?: return@LaunchedEffect
        if (f.sessionId == sessionId) {
            toForm()
            TimerService.finished.value = null
        }
    }
    // Safety net: the timer ran here and the service is gone without a report (process death, missed flow). Leave anyway.
    var sawRunning by remember { mutableStateOf(false) }
    LaunchedEffect(state?.sessionId) { if (state?.sessionId == sessionId) sawRunning = true }
    LaunchedEffect(sawRunning, state == null) {
        if (sawRunning && state == null) { delay(1500); if (TimerService.state.value == null) toForm() }
    }

    val heart by TimerService.heart.collectAsStateWithLifecycle()
    val trace by TimerService.trace.collectAsStateWithLifecycle()
    val maxHr = rememberMaxInUse(vm)
    val mi = rememberMiFitness()
    TimerContent(
        state, heart, trace, maxHr, batteryOk,
        miFitnessHolds = mi.bandWanted && mi.state == MiFitness.HOLDS_BAND,
        onMiFitness = mi.open,
        onStop = { TimerService.send(context, TimerService.ACTION_STOP) },
        onBattery = {
            runCatching { batteryLauncher.launch(appSettingsIntent(context.packageName)) }
                .onFailure { batteryLauncher.launch(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        },
        onPrimary = { st -> TimerService.send(context, primaryAction(st)) },
    )
}

/** What the bottom button sends: Start before the run, Resume in a pause, Pause otherwise. */
fun primaryAction(st: TimerState): String = when {
    st.awaitingStart -> TimerService.ACTION_BEGIN
    st.paused -> TimerService.ACTION_RESUME
    else -> TimerService.ACTION_PAUSE
}

/** The bottom button's spoken label. */
fun primaryLabel(st: TimerState): String = when {
    st.awaitingStart -> "Start timer"
    st.paused -> "Resume"
    else -> "Pause"
}

/** The section's spoken name; the countdown node announces it when it changes. */
fun sectionLabel(st: TimerState): String = when {
    st.awaitingStart -> "Ready"
    st.preparing -> "Get ready"
    st.paused -> "Paused"
    st.phase.kind == PhaseKind.WARMUP -> "Warm-up"
    st.phase.kind == PhaseKind.WORK -> "Work, round ${st.phase.round} of ${st.rounds}"
    else -> "Rest, round ${st.phase.round} of ${st.rounds}"
}

/** The bpm's spoken text, or null for [LiveHeart.Off]. */
fun heartSpoken(heart: LiveHeart, maxHr: Int?): String? {
    val bpm = when (heart) {
        LiveHeart.Off -> return null
        LiveHeart.Searching -> return "Heart rate, no signal"
        is LiveHeart.Live -> heart.bpm
        is LiveHeart.Held -> heart.bpm
    }
    val max = maxHr?.takeIf { it > 0 }
    return "Heart rate $bpm beats per minute" + (max?.let { ", ${HeartZones.percentOf(bpm, it)} percent of max" } ?: "")
}

/** The bpm's color: its zone's ink when live, the timer's ink with no max, dimmed when held or when the run waits. */
fun bpmColor(heart: LiveHeart, maxHr: Int?, dim: Boolean): Color = when {
    heart is LiveHeart.Held -> K.TimerInk.copy(alpha = 0.4f)
    dim -> K.TimerInk.copy(alpha = 0.45f)
    heart is LiveHeart.Live && maxHr != null && maxHr > 0 -> zoneColor(HeartZones.zoneOf(heart.bpm.toDouble(), maxHr))
    else -> K.TimerInk
}

const val COUNTDOWN_TAG = "timer-countdown"
const val BPM_TAG = "timer-bpm"

/**
 * The interval timer: Stop and the bpm on top, the countdown, then the run as a heart rate graph and the bottom button.
 * No words on the screen; screen readers get every label through semantics. Sizes are fixed in dp: the system font
 * scale does not change them.
 */
@Composable
fun TimerContent(
    state: TimerState?,
    heart: LiveHeart,
    trace: List<HeartPoint>,
    maxHr: Int?,
    batteryOk: Boolean,
    onStop: () -> Unit,
    onBattery: () -> Unit,
    onPrimary: (TimerState) -> Unit,
    miFitnessHolds: Boolean = false,
    onMiFitness: () -> Unit = {},
) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
        val st = state?.takeIf { !it.done }
        val dim = st != null && (st.paused || st.awaitingStart)
        // Before Start no link runs yet, so the run shows the graph's look, not the no-band one.
        val noBand = st != null && !st.awaitingStart && heart == LiveHeart.Off && trace.isEmpty()
        Column(Modifier.fillMaxSize().background(K.Bg)) {
            Box(Modifier.fillMaxWidth().height(202.dp)) {
                RoundButton("Stop", Modifier.offset(16.dp, 14.dp), onStop) {
                    drawCircle(K.TimerInk.copy(alpha = 0.28f), 23.dp.toPx(), style = Stroke(2.dp.toPx()))
                    val side = 14.dp.toPx()
                    drawRoundRect(K.TimerInk.copy(alpha = 0.75f), Offset(center.x - side / 2, center.y - side / 2), Size(side, side), CornerRadius(2.dp.toPx()))
                }
                if (!batteryOk && st != null) RoundButton(BATTERY_NOTE, Modifier.offset(72.dp, 14.dp), onBattery) { batteryMark() }
                if (miFitnessHolds && st != null) RoundButton(MI_FITNESS_NOTE, Modifier.offset(if (batteryOk) 72.dp else 128.dp, 14.dp), onMiFitness) { bandTakenMark() }
                if (st != null) {
                    Bpm(heart, maxHr, dim, Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 16.dp))
                    val text = if (st.preparing) kotlin.math.ceil(st.preparation).toInt().toString() else mmss(st.remaining)
                    Countdown(text, sectionLabel(st), outlined = dim, large = noBand)
                }
            }
            if (st != null) {
                HeartChart(
                    st.phases, st.index, st.elapsed.toFloat(), trace, maxHr,
                    head = when { noBand || trace.isEmpty() -> HeadMark.NONE; heart is LiveHeart.Live -> HeadMark.FILLED; heart is LiveHeart.Held -> HeadMark.HOLLOW; else -> HeadMark.NONE },
                    dim = dim, noBand = noBand, modifier = Modifier.weight(1f),
                )
                Box(Modifier.fillMaxWidth().height(86.dp)) {
                    PrimaryRound(st, Modifier.align(Alignment.TopCenter)) { onPrimary(st) }
                    if (BuildConfig.DEBUG) SpeedSwitch(st, Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 10.dp))
                }
            }
        }
    }
}

/** The big countdown, left aligned with 12 dp sides; a text too wide for the screen gets a smaller size. */
@Composable
private fun Countdown(text: String, label: String, outlined: Boolean, large: Boolean) {
    val size = if (large) 156f else 136f
    val spacing = if (large) -7f else -6f
    val measurer = rememberTextMeasurer()
    val px = LocalDensity.current.density
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp).offset(y = if (large) 48.dp else 62.dp)) {
        val room = maxWidth.value
        val style = countdownStyle(size, spacing)
        val natural = remember(text, size, px) { measurer.measure(text, style, softWrap = false).size.width / px }
        val scale = if (natural > room - FIT_MARGIN_DP) (room - FIT_MARGIN_DP) / natural else 1f
        Box {
            Box(Modifier.matchParentSize().semantics { contentDescription = label; liveRegion = LiveRegionMode.Polite })
            Text(
                text, color = if (outlined) K.TimerInk.copy(alpha = 0.55f) else K.TimerInk, maxLines = 1, softWrap = false,
                style = countdownStyle(size * scale, spacing * scale).let { if (outlined) it.copy(drawStyle = Stroke(2f * px)) else it },
                modifier = Modifier.testTag(COUNTDOWN_TAG).baselineAt((size * PLEX_BASELINE).dp, size.dp),
            )
        }
    }
}

/** Room the fitted countdown leaves at its right side, for rounding in the measure. */
private const val FIT_MARGIN_DP = 2f

private fun countdownStyle(size: Float, spacing: Float) =
    TextStyle(fontFamily = PlexBold, fontWeight = FontWeight.Bold, fontSize = size.sp, letterSpacing = spacing.sp, fontFeatureSettings = "tnum")

/** The bpm, top right: its number in [bpmColor], or no number while searching. Spoken, never a live region. */
@Composable
private fun Bpm(heart: LiveHeart, maxHr: Int?, dim: Boolean, modifier: Modifier) {
    val spoken = heartSpoken(heart, maxHr) ?: return
    val bpm = when (heart) { is LiveHeart.Live -> heart.bpm; is LiveHeart.Held -> heart.bpm; else -> null }
    Box(modifier.testTag(BPM_TAG).clearAndSetSemantics { contentDescription = spoken }) {
        if (bpm != null) Text(
            bpm.toString(), color = bpmColor(heart, maxHr, dim), maxLines = 1, softWrap = false,
            style = TextStyle(fontFamily = PlexBold, fontWeight = FontWeight.Bold, fontSize = 60.sp, letterSpacing = (-2).sp, fontFeatureSettings = "tnum"),
            modifier = Modifier.baselineAt((60 * PLEX_BASELINE).dp, 60.dp),
        )
    }
}

/** A 48 dp round button drawn by [symbol], spoken as [label]. */
@Composable
private fun RoundButton(label: String, modifier: Modifier, onClick: () -> Unit, symbol: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) {
    Canvas(
        modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClick)
            .clearAndSetSemantics { contentDescription = label; role = Role.Button },
        onDraw = symbol,
    )
}

/** A battery with an alert mark, in the hottest zone color, in Stop's ring. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.batteryMark() {
    val u = 1.dp.toPx()
    drawCircle(K.TimerInk.copy(alpha = 0.28f), 23 * u, style = Stroke(2 * u))
    val w = 12 * u
    val h = 20 * u
    val left = center.x - w / 2
    val top = center.y - h / 2 + 1.5f * u
    drawRoundRect(K.Zone4, Offset(left, top), Size(w, h), CornerRadius(2.5f * u), style = Stroke(2 * u))
    drawRoundRect(K.Zone4, Offset(center.x - 3 * u, top - 3.5f * u), Size(6 * u, 2.5f * u), CornerRadius(1 * u))
    drawLine(K.Zone4, Offset(center.x, top + 4.5f * u), Offset(center.x, top + 11.5f * u), strokeWidth = 2.4f * u, cap = StrokeCap.Round)
    drawCircle(K.Zone4, 1.4f * u, Offset(center.x, top + 15.5f * u))
}

/** A band crossed out, in the hottest zone color, in Stop's ring: another app takes the band. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.bandTakenMark() {
    val u = 1.dp.toPx()
    drawCircle(K.TimerInk.copy(alpha = 0.28f), 23 * u, style = Stroke(2 * u))
    val w = 10 * u
    val h = 22 * u
    drawRoundRect(K.Zone4, Offset(center.x - w / 2, center.y - h / 2), Size(w, h), CornerRadius(w / 2), style = Stroke(2 * u))
    drawLine(K.Zone4, Offset(center.x - 9 * u, center.y - 9 * u), Offset(center.x + 9 * u, center.y + 9 * u), strokeWidth = 2.4f * u, cap = StrokeCap.Round)
}

/** Pause on an ink circle, or Play on a yellow one while the run is paused or waits for Start. */
@Composable
private fun PrimaryRound(st: TimerState, modifier: Modifier, onClick: () -> Unit) {
    val play = st.paused || st.awaitingStart
    Canvas(
        modifier.size(68.dp).clip(CircleShape).clickable(onClick = onClick)
            .clearAndSetSemantics { contentDescription = primaryLabel(st); role = Role.Button },
    ) {
        val u = 1.dp.toPx()
        val c = center
        if (play) {
            drawCircle(K.Zone4)
            drawPath(Path().apply { moveTo(c.x - 9 * u, c.y - 16 * u); lineTo(c.x + 15 * u, c.y); lineTo(c.x - 9 * u, c.y + 16 * u); close() }, Color.Black)
        } else {
            drawCircle(K.TimerInk)
            for (x in listOf(-12f, 4f)) drawRoundRect(Color.Black, Offset(c.x + x * u, c.y - 14 * u), Size(8 * u, 28 * u), CornerRadius(2 * u))
        }
    }
}

/** Debug builds only: the run at 60 times speed. */
@Composable
private fun SpeedSwitch(st: TimerState, modifier: Modifier) {
    val on = st.speed > 1
    Box(
        modifier.size(48.dp).clickable { TimerService.state.value = st.copy(speed = if (on) 1.0 else 60.0) }.semantics { role = Role.Switch },
        contentAlignment = Alignment.Center,
    ) {
        Text("×60", color = if (on) K.TimerInk else K.TimerInk.copy(alpha = 0.5f), style = TextStyle(fontFamily = PlexBold, fontWeight = FontWeight.Bold, fontSize = 15.sp))
    }
}
