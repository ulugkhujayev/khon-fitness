package dev.mirzohidkhon.khonfitness.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.mirzohidkhon.khonfitness.BuildConfig
import dev.mirzohidkhon.khonfitness.data.*
import dev.mirzohidkhon.khonfitness.timer.TimerService
import dev.mirzohidkhon.khonfitness.timer.TimerState
import dev.mirzohidkhon.khonfitness.timer.Phase
import dev.mirzohidkhon.khonfitness.timer.PhaseKind
import dev.mirzohidkhon.khonfitness.timer.mmss
import dev.mirzohidkhon.khonfitness.ui.AppViewModel
import dev.mirzohidkhon.khonfitness.ui.Icons
import dev.mirzohidkhon.khonfitness.ui.components.*
import dev.mirzohidkhon.khonfitness.ui.theme.K
import kotlinx.coroutines.delay

/** Builds the player phases for a routine; sided stretches become two phases. */
fun routineSteps(routineId: String, routineStretches: List<RoutineStretch>, stretches: List<Stretch>): List<Phase> =
    routineStretches.filter { it.routineId == routineId }.sortedBy { it.sortOrder }.flatMap { rs ->
        val st = stretches.find { it.id == rs.stretchId } ?: return@flatMap emptyList()
        val sec = rs.seconds ?: st.seconds
        val reps = if (st.mode == StretchMode.REPS) st.reps else 0
        val sides = if (st.sided) listOf("Left", "Right") else listOf("")
        sides.map { side -> Phase(PhaseKind.WORK, sec, 0, label = st.name, side = side,
            figure = st.figure, reps = reps, stretchId = st.id) }
    }

fun routineSeconds(routineId: String, routineStretches: List<RoutineStretch>, stretches: List<Stretch>): Int =
    routineSteps(routineId, routineStretches, stretches).sumOf { it.seconds }

/** Full-screen stretch player. The service owns the clock and writes the session; this screen shows the figure and leaves at the end. */
@Composable
fun StretchScreen(vm: AppViewModel, nav: NavHostController, routineId: String) {
    val context = LocalContext.current
    val state by TimerService.state.collectAsStateWithLifecycle()
    val finished by TimerService.finished.collectAsStateWithLifecycle()
    val routines by vm.stretchRoutines.collectAsStateWithLifecycle()
    val routineStretches by vm.routineStretches.collectAsStateWithLifecycle()
    val stretches by vm.stretches.collectAsStateWithLifecycle()
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    // The player is portrait only: in landscape the figure is cut and the cue needs scrolling. Restore the prior setting on leave.
    DisposableEffect(Unit) {
        val activity = context as? android.app.Activity
        val previous = activity?.requestedOrientation
        activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose { if (previous != null) activity.requestedOrientation = previous }
    }
    val routine = routines.find { it.id == routineId }
    val sessionId = remember { "$routineId:" + newId() }
    // Every exit (the run's end, the delayed close, Stop before a run, system Back) pops this screen at most once.
    val exit = rememberExitGuard(nav)

    LaunchedEffect(routine?.id, routineStretches.size, stretches.size) {
        val r = routine ?: return@LaunchedEffect
        if (stretches.isEmpty()) return@LaunchedEffect
        val running = TimerService.state.value
        val steps = routineSteps(r.id, routineStretches, stretches)
        if (running == null && steps.isNotEmpty()) TimerService.startStretch(context, sessionId, r.name, steps)
    }
    var observedSessionId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state?.sessionId) {
        state?.takeIf { it.stretch && it.sessionId.startsWith("$routineId:") }?.let { observedSessionId = it.sessionId }
    }
    LaunchedEffect(finished) {
        val f = finished ?: return@LaunchedEffect
        if (f.sessionId == sessionId || f.sessionId == observedSessionId) { exit { exit.pop() }; TimerService.finished.value = null }
    }
    var sawRunning by remember { mutableStateOf(false) }
    LaunchedEffect(state?.sessionId) { if (state?.sessionId?.startsWith("$routineId:") == true) sawRunning = true }
    LaunchedEffect(sawRunning, state == null) { if (sawRunning && state == null) { delay(1500); if (TimerService.state.value == null) exit { exit.pop() } } }

    val st = state?.takeIf { it.stretch && it.sessionId.startsWith("$routineId:") }
    val phase = st?.takeUnless { it.done }?.phase
    BoxWithConstraints(Modifier.fillMaxSize().background(K.Bg)) {
        val compact = maxHeight < 680.dp
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                // Equal 96 dp sides keep the title centered: Stop on the left, Back and Skip on the right.
                Box(Modifier.width(96.dp), contentAlignment = Alignment.CenterStart) {
                    PlayerButton(Icons.Close, "Stop") { if (st != null) TimerService.send(context, TimerService.ACTION_STOP) else exit { exit.pop() } }
                }
                Text(st?.title ?: routine?.name ?: "Stretching", color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() }, textAlign = TextAlign.Center)
                Row(Modifier.width(96.dp), horizontalArrangement = Arrangement.End) {
                    PlayerButton(Icons.SkipBack, "Back to the previous stretch", enabled = st?.canGoBack == true) { TimerService.send(context, TimerService.ACTION_BACK) }
                    PlayerButton(Icons.SkipForward, "Skip", enabled = phase != null) { TimerService.send(context, TimerService.ACTION_SKIP) }
                }
            }
            if (st != null && phase != null) RoutineProgress(runSegments(st.phases.size, st.index), st.index, playerProgress(st), Modifier.padding(top = if (compact) 4.dp else 10.dp))
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = if (compact) 4.dp else 10.dp)) {
                if (phase != null) {
                    key(st.sessionId, st.index, phase.figure, phase.side) {
                        StretchDemonstration(
                            phase.figure, mirror = phase.side == "Right", title = phase.label, subtitle = sideLine(phase),
                            exerciseCycle = st.stretchCycle(), availableHeight = maxHeight,
                            fallbackCue = stretches.find { it.id == phase.stretchId }?.cue.orEmpty(),
                            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        )
                    }
                } else {
                    Text(if (routine == null) "Loading routine" else "No stretches to play",
                        color = K.Text, modifier = Modifier.align(Alignment.Center))
                }
            }
            if (st != null && phase != null) {
                playerStatus(st, phase)?.let { status ->
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally)) {
                        Text(status, color = K.OnPhaseMuted, style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        Text(if (st.preparing) kotlin.math.ceil(st.preparation).toInt().toString() else mmss(st.remaining),
                            color = K.Text, style = TextStyle(fontFamily = MaterialTheme.typography.headlineLarge.fontFamily,
                                fontSize = if (compact) 46.sp else 60.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"))
                    }
                }
                val action = when { st.awaitingStart -> TimerService.ACTION_BEGIN; st.paused -> TimerService.ACTION_RESUME; else -> TimerService.ACTION_PAUSE }
                val label = playerAction(st, phase)
                Button(onClick = { TimerService.send(context, action) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = K.Accent, contentColor = K.AccentInk),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp)) {
                    Text(label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                }
                if (BuildConfig.DEBUG) PlayerTextButton(if (st.speed > 1) "×20 on" else "×20", Modifier.fillMaxWidth()) {
                    TimerService.state.value = TimerService.state.value?.let { it.copy(speed = if (it.speed > 1) 1.0 else 20.0) }
                }
            }
            if (!compact || !BuildConfig.DEBUG) Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun PlayerTextButton(text: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    androidx.compose.material3.TextButton(onClick = onClick, enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

internal fun TimerState.stretchCycle(): Float? = when {
    awaitingStart -> null
    phase.reps <= 0 -> .5f
    preparing || phase.seconds <= 0 -> 0f
    else -> (((phase.seconds - remaining).coerceAtLeast(0.0) * phase.reps / phase.seconds) % 1.0).toFloat()
}
