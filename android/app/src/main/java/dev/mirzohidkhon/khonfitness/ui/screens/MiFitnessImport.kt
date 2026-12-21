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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mirzohidkhon.khonfitness.data.*
import dev.mirzohidkhon.khonfitness.ui.Icons
import dev.mirzohidkhon.khonfitness.ui.components.*
import dev.mirzohidkhon.khonfitness.ui.theme.K
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val READ_ERROR = "Could not read this file. Choose a local UTF-8 CSV in Khon's format, up to 128\u00A0KB."
private const val STALE = "Preview expired. Choose the file again to check the current sessions."
private const val SAVE_ERROR = "Could not save the readings. Choose the file again."

@Composable
internal fun MiFitnessImport(repo: KhonRepository) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var picking by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<MiPreview?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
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
        ActionRow(Icons.Download, "Import Mi Fitness file", enabled = !picking && !busy && preview == null, divider = false) {
            if (picking || busy || preview != null) return@ActionRow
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
    }
    GroupFooter(
        message ?: "Choose a local CSV with workout times and heart rate.",
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        error = message == READ_ERROR || message == SAVE_ERROR || message == STALE,
    )

    val current = preview ?: return
    MiFitnessPreview(current.items, onDismiss = { if (preview === current) preview = null }) {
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

@Composable
internal fun MiFitnessPreview(matches: List<MiMatch>, onDismiss: () -> Unit, onImport: () -> Unit) {
    val eligible = matches.any { it.state == MiMatchState.READY }
    Sheet(if (eligible) "Import from Mi Fitness" else "Nothing to import", onDismiss) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            items(matches) { match ->
                Column {
                    val session = match.session
                    val title = session?.let(::sessionName) ?: if (match.workout.sport == "swim") "Swim" else "Gym"
                    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    session?.let {
                        Text(sessionPeriod(it), style = MaterialTheme.typography.bodyMedium, color = K.Muted)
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
                        PrimaryButton("Import", onClick = onImport)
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

private fun sessionPeriod(session: Session): String {
    val zone = ZoneId.systemDefault()
    val label = "Khon · ${session.date}"
    val from = session.timedFrom?.let { Instant.ofEpochMilli(it).atZone(zone) } ?: return label
    val to = session.timedTo?.let { Instant.ofEpochMilli(it).atZone(zone) } ?: return label
    val nextDay = if (to.toLocalDate() != from.toLocalDate()) "${to.toLocalDate()} " else ""
    return "$label · ${from.toLocalTime()} to $nextDay${to.toLocalTime()}"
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
            Text(
                if (minute == null) "Mi Fitness" else clockTime(minute.timeMs, offset),
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TABULAR),
                color = if (minute == null) K.Muted else K.Accent,
            )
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
