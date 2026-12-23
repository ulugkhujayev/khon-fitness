package dev.mirzohidkhon.khonfitness.ui.screens

import android.app.Activity
import android.content.ContentResolver
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.mirzohidkhon.khonfitness.data.*
import dev.mirzohidkhon.khonfitness.health.HealthHistorySource
import dev.mirzohidkhon.khonfitness.ui.Icons
import dev.mirzohidkhon.khonfitness.ui.components.*
import dev.mirzohidkhon.khonfitness.ui.theme.K
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val READ_ERROR = "Could not read this file. Choose a local UTF-8 CSV in Khon's format, up to 128\u00A0KB."
private const val STALE = "Preview expired. Choose the file again to check the current sessions."
private const val SAVE_ERROR = "Could not save the readings. Choose the file again."

@Composable
private fun rememberHistorySource(): OlderHeartSource {
    val context = LocalContext.current.applicationContext
    return remember(context) { HealthHistorySource(context) }
}

@Composable
internal fun HeartDataActions(
    repo: KhonRepository, heart: HeartFill, showRecovery: Boolean, workoutOpen: Boolean,
    history: OlderHeartSource = rememberHistorySource(),
) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var recoveryFailed by remember { mutableStateOf(false) }

    var picking by rememberSaveable(workoutOpen) { mutableStateOf(false) }
    var preview by remember(workoutOpen) { mutableStateOf<MiPreview?>(null) }
    var plan by remember(workoutOpen) { mutableStateOf<HeartRecoveryPlan?>(null) }

    fun available() = !workoutOpen && !picking && !busy && preview == null && plan == null

    fun checkHistory(approved: HeartRecoveryPlan?, olderOnly: Boolean = false) {
        busy = true
        recoveryFailed = false
        message = "Checking…"
        scope.launch {
            try {
                if (approved == null) {
                    val next = withContext(Dispatchers.IO) { heart.previewRecovery() }
                    plan = next.takeIf { it.workouts.isNotEmpty() }
                    message = if (plan == null) "No workouts to check" else null
                } else {
                    val result = withContext(Dispatchers.IO) {
                        if (olderOnly) heart.recoverOlder(approved, history) else heart.recoverHistory(approved)
                    }
                    recoveryFailed = result.failed > 0
                    message = result.feedback()
                }
            } catch (_: Exception) {
                ensureActive()
                recoveryFailed = true
                message = "Could not check for readings. Try again."
            } finally {
                busy = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (!picking) return@rememberLauncherForActivityResult
        picking = false
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val uri = result.data?.data
        if (uri == null || uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority.isNullOrBlank()) {
            message = READ_ERROR
            return@rememberLauncherForActivityResult
        }
        busy = true
        message = "Reading file…"
        scope.launch {
            try {
                preview = withContext(Dispatchers.IO) {
                    requireNotNull(resolver.openInputStream(uri)).use { repo.previewMiFitness(it) }
                }
                message = null
            } catch (_: Exception) {
                ensureActive()
                message = READ_ERROR
            } finally {
                busy = false
            }
        }
    }

    GroupedList {
        ActionRow(Icons.Download, "Import Mi Fitness file", enabled = available(), divider = false) {
            if (!available()) return@ActionRow
            recoveryFailed = false
            message = null
            picking = true
            try {
                picker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                })
            } catch (_: Exception) {
                picking = false
                message = READ_ERROR
            }
        }
        if (showRecovery) {
            ActionRow(Icons.Search, FIND_READINGS, enabled = available()) {
                if (available()) checkHistory(null)
            }
        }
    }
    message?.let {
        GroupFooter(
            it, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            error = recoveryFailed || it == READ_ERROR || it == SAVE_ERROR || it == STALE,
        )
    }

    plan?.let { pending ->
        RecoverySheet(pending, history, onDismiss = { if (plan === pending) plan = null }) { approved, olderOnly ->
            if (plan !== pending || busy) return@RecoverySheet
            plan = null
            checkHistory(approved, olderOnly)
        }
    }
    val current = preview ?: return
    MiFitnessPreview(current.items, zone = current.zone, onDismiss = { if (preview === current) preview = null }) {
        if (preview !== current || busy) return@MiFitnessPreview
        preview = null
        busy = true
        message = "Importing…"
        scope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { repo.importMiFitness(current) }
                message = if (saved) "Imported heart rate from Mi Fitness." else STALE
            } catch (_: Exception) {
                ensureActive()
                message = SAVE_ERROR
            } finally {
                busy = false
            }
        }
    }
}

private const val FIND_READINGS = "Find missing readings"

private fun workoutCount(n: Int) = if (n == 1) "1 workout" else "$n workouts"

private fun HeartRecoveryResult.feedback() = buildList {
    if (saved > 0) add("Saved readings for ${workoutCount(saved)}.")
    if (failed > 0) add("Could not check ${workoutCount(failed)}.")
    if (changed > 0) add("${workoutCount(changed)} changed.")
}.joinToString(" ").ifEmpty { "No readings found" }

private class HistoryCheck {
    var access by mutableStateOf<HistoryAccess?>(null)
    var pending by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
}

@Composable
private fun RecoverySheet(
    plan: HeartRecoveryPlan, history: OlderHeartSource, onDismiss: () -> Unit,
    onConfirm: (HeartRecoveryPlan, Boolean) -> Unit,
) = key(plan) {
    val older = remember { plan.olderOnly() }
    var olderOnly by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var check by remember(history) {
        mutableStateOf(if (lifecycle.currentState == Lifecycle.State.RESUMED) HistoryCheck() else null)
    }
    LifecycleResumeEffect(history) {
        if (check == null) check = HistoryCheck()
        onPauseOrDispose { check = null }
    }
    val current = check
    if (current != null && older.workouts.isNotEmpty()) {
        LaunchedEffect(current) {
            val live = history.access()
            ensureActive()
            current.access = live
            if (olderOnly && live != HistoryAccess.GRANTED) current.error = "No access to older readings."
        }
    }
    val launcher = key(current) {
        rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
            if (current?.pending == true && check === current) check = HistoryCheck()
        }
    }
    val promptScope = key(current) { rememberCoroutineScope() }
    fun requestAccess(target: HistoryCheck) {
        target.pending = true
        target.error = null
        promptScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val live = history.access()
                ensureActive()
                if (check !== target || lifecycle.currentState != Lifecycle.State.RESUMED) return@launch
                target.access = live
                target.pending = live == HistoryAccess.REQUESTABLE
                when (live) {
                    HistoryAccess.GRANTED -> Unit
                    HistoryAccess.UNAVAILABLE -> target.error = "No access to older readings."
                    HistoryAccess.REQUESTABLE -> launcher.launch(HealthHistorySource.permissions)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                target.pending = false
                target.error = "Could not request access."
            }
        }
    }
    val access = current?.access
    val showingOlder = olderOnly
    val selected = if (showingOlder) older else plan
    val proposed = remember(selected) { selected.workouts.filter { it.session.timedFrom == null } }
    val available = access == HistoryAccess.REQUESTABLE || access == HistoryAccess.GRANTED
    val grantNeeded = showingOlder && access != HistoryAccess.GRANTED
    val title = when {
        grantNeeded -> "Allow older readings"
        proposed.isEmpty() -> "Check"
        else -> "Use workout times"
    }
    fun dismiss() {
        check = null
        onDismiss()
    }
    Sheet(FIND_READINGS, ::dismiss) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    val explanation = if (showingOlder) "This check reads only heart rate from Health Connect."
                        else "Khon checks Health Connect and saved band readings."
                    Text(explanation, style = MaterialTheme.typography.bodyMedium, color = K.Muted)
                    if (grantNeeded) {
                        Text("Android also extends access to other health data you already share until you revoke it.",
                            style = MaterialTheme.typography.bodyMedium, color = K.Muted, modifier = Modifier.padding(top = 8.dp))
                    }
                    Text(workoutCount(selected.workouts.size), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                    if (!showingOlder && available) {
                        TextButton("Older workouts") { if (check === current) olderOnly = true }
                    }
                }
                items(proposed) { workout ->
                    Column(Modifier.semantics(mergeDescendants = true) {}) {
                        Text(sessionName(workout.session), style = MaterialTheme.typography.bodyLarge)
                        val separator = if (LocalDensity.current.fontScale >= 1.5f) "\n" else " · "
                        Text(workoutPeriod(workout.range.fromMs, workout.range.toMs, plan.zone, separator),
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR), color = K.Muted)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            current?.error?.let {
                GroupFooter(it, Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, error = true)
            }
            PrimaryButton(title, enabled = !showingOlder || available && current?.pending == false) {
                if (showingOlder != olderOnly) return@PrimaryButton
                if (!showingOlder) {
                    onConfirm(plan, false)
                    return@PrimaryButton
                }
                if (current == null || check !== current || current.pending || current.access != access) return@PrimaryButton
                if (access == HistoryAccess.GRANTED) {
                    onConfirm(older, true)
                } else if (access == HistoryAccess.REQUESTABLE) {
                    requestAccess(current)
                }
            }
            TextButton("Cancel", color = K.Muted, onClick = ::dismiss)
        }
    }
}

private fun MiMatch.usesWorkoutTimes() =
    state == MiMatchState.READY && session?.itemType == ItemType.PROGRAM && session.timedFrom == null

@Composable
internal fun MiFitnessPreview(
    matches: List<MiMatch>, zone: ZoneId = ZoneId.systemDefault(), onDismiss: () -> Unit, onImport: () -> Unit,
) {
    val eligible = matches.any { it.state == MiMatchState.READY }
    Sheet(if (eligible) "Import from Mi Fitness" else "Nothing to import", onDismiss) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            items(matches) { match ->
                Column {
                    val session = match.session
                    val title = session?.let(::sessionName) ?: if (match.workout.sport == "swim") "Swim" else "Gym"
                    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    session?.let {
                        Text(sessionPeriod(it, zone, match.usesWorkoutTimes()), style = MaterialTheme.typography.bodyMedium, color = K.Muted)
                    }
                    Text(sourcePeriod(match.workout), style = MaterialTheme.typography.bodyMedium, color = K.Muted)
                    if (match.state == MiMatchState.READY) {
                        MiPreviewValues(match.workout)
                    } else {
                        Text("Skipped · ${skipReason(match.state)}", style = MaterialTheme.typography.bodyMedium)
                    }
                    val count = match.omittedMinutes
                    if (count > 0) {
                        val minutes = if (count == 1) "1 minute" else "$count minutes"
                        GroupFooter("$minutes omitted at the edges. Each full minute must fit inside both workouts.")
                    }
                }
            }
            item {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (eligible) {
                        Text("To save a copy first, cancel and choose Export backup in Settings.",
                            color = K.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 12.dp))
                        PrimaryButton(if (matches.any { it.usesWorkoutTimes() }) "Use times and import" else "Import", onClick = onImport)
                    }
                    TextButton(if (eligible) "Cancel" else "Close", onClick = onDismiss)
                }
            }
        }
    }
}

private fun skipReason(state: MiMatchState) = when (state) {
    MiMatchState.NO_MATCH -> "No matching session"
    MiMatchState.AMBIGUOUS -> "More than one possible match"
    MiMatchState.REMOVED -> "Heart rate was removed"
    MiMatchState.ALREADY_SAVED -> "Already saved"
    MiMatchState.CONFLICT -> "Conflicts with saved data"
    MiMatchState.OUTSIDE -> "No whole minutes in both workouts"
    MiMatchState.READY -> error("Expected a skipped workout")
}

private fun sessionPeriod(session: Session, zone: ZoneId, useWorkoutTimes: Boolean): String {
    val from = if (useWorkoutTimes) session.startedAt else session.timedFrom
    val to = if (useWorkoutTimes) session.finishedAt else session.timedTo
    if (from == null || to == null) return "Khon · ${session.date}"
    return "Khon · ${workoutPeriod(from, to, zone)}"
}

private fun workoutPeriod(fromMs: Long, toMs: Long, zone: ZoneId, separator: String = " · "): String {
    val from = Instant.ofEpochMilli(fromMs).atZone(zone)
    val to = Instant.ofEpochMilli(toMs).atZone(zone)
    val nextDay = if (to.toLocalDate() != from.toLocalDate()) "${to.toLocalDate()} " else ""
    return "${from.toLocalDate()}$separator${from.toLocalTime()} to $nextDay${to.toLocalTime()}"
}

private fun sourcePeriod(workout: MiWorkout): String {
    val offset = ZoneOffset.ofTotalSeconds(workout.offsetMinutes * 60)
    val from = Instant.ofEpochMilli(workout.fromMs).atOffset(offset)
    val to = Instant.ofEpochMilli(workout.toMs).atOffset(offset)
    val nextDay = if (to.toLocalDate() != from.toLocalDate()) "${to.toLocalDate()} " else ""
    val zone = if (offset == ZoneOffset.UTC) "UTC" else "UTC$offset"
    return "Mi Fitness · ${from.toLocalDate()} · ${from.toLocalTime()} to $nextDay${to.toLocalTime()} ($zone)"
}

@Composable
private fun MiPreviewValues(workout: MiWorkout) {
    val offset = ZoneOffset.ofTotalSeconds(workout.offsetMinutes * 60)
    if (workout.average != null) {
        SectionTitle("Workout summary")
        GroupedList(elevated = true) { MiSummary(workout) }
    }
    if (workout.minutes.isNotEmpty()) {
        if (workout.average != null) SectionTitle("Daily readings", Modifier.padding(top = 8.dp))
        GroupedList(Modifier.padding(top = 8.dp), elevated = true) {
            workout.minutes.forEachIndexed { index, minute ->
                MiValue(clockTime(minute.timeMs, offset), minute.bpm, index > 0)
            }
        }
    }
}

@Composable
internal fun MiFitnessDetails(workout: MiWorkout, elevated: Boolean) {
    val offset = ZoneOffset.ofTotalSeconds(workout.offsetMinutes * 60)
    var selected by remember(workout) { mutableStateOf<Int?>(null) }
    val minute = selected?.let { workout.minutes[it] }
    GroupedList(Modifier.padding(top = if (elevated) 16.dp else 0.dp), elevated = elevated) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Heart, null, tint = K.Accent, modifier = Modifier.size(18.dp))
            Text(
                if (minute == null) "Heart rate" else "${minute.bpm} bpm",
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = TABULAR),
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            Text("Mi Fitness", style = MaterialTheme.typography.bodySmall, color = K.Muted)
        }
        MiSummary(workout)
        workout.minutes.singleOrNull()?.let {
            MiValue(clockTime(it.timeMs, offset), it.bpm, workout.average != null)
        }
        if (workout.minutes.size > 1) {
            MiHeartChart(workout, offset, selected) { selected = it }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun MiSummary(workout: MiWorkout) {
    workout.average?.let { MiValue("Average", it, false) }
    workout.maximum?.let { MiValue("Maximum", it, workout.average != null) }
}

@Composable
private fun MiValue(label: String, bpm: Int, divider: Boolean) {
    if (divider) HorizontalDivider(Modifier.padding(start = 16.dp), color = K.Divider, thickness = 0.7.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 16.dp, vertical = 6.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR)
        Text(label, style = style, modifier = Modifier.weight(1f))
        Text("$bpm bpm", style = style)
    }
}
