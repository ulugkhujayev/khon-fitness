package dev.mirzohidkhon.khonfitness.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.mirzohidkhon.khonfitness.KhonApp
import dev.mirzohidkhon.khonfitness.data.*
import dev.mirzohidkhon.khonfitness.ui.AppViewModel
import dev.mirzohidkhon.khonfitness.ui.LeaveIfSessionMissing
import dev.mirzohidkhon.khonfitness.ui.Routes
import dev.mirzohidkhon.khonfitness.ui.components.*
import dev.mirzohidkhon.khonfitness.ui.theme.K
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * A saved session read-only, from Today's Review or the Review row of a finished session's screen: the date over its
 * stats, then each exercise with its sets (a set not done reads "skipped"), or a cardio session's values. No Edit and
 * no Delete here; History's entry keeps them. Back names the screen under it ([reviewBack]).
 */
@Composable
fun ReviewScreen(
    vm: AppViewModel, nav: NavHostController, sessionId: String,
    heart: HeartFill = vm.getApplication<KhonApp>().heartFill,
) {
    key(sessionId) { ReviewSession(vm, nav, sessionId, heart) }
}

@Composable
private fun ReviewSession(vm: AppViewModel, nav: NavHostController, sessionId: String, heart: HeartFill) {
    val sessionState by remember(sessionId) { vm.repo.session(sessionId).map { it to true } }.collectAsStateWithLifecycle(null to false)
    val session = sessionState.first
    LeaveIfSessionMissing(nav, "review/{id}", sessionId, loaded = sessionState.second, missing = session == null)
    val logs by vm.repo.setLogs(sessionId).collectAsStateWithLifecycle(emptyList())
    val intervals by vm.repo.intervalLogs(sessionId).collectAsStateWithLifecycle(emptyList())
    val hrState by remember(sessionId) { vm.repo.sessionHr(sessionId).map { it to true } }.collectAsStateWithLifecycle(null to false)
    val modalities by vm.modalities.collectAsStateWithLifecycle()
    val exercises by vm.exercises.collectAsStateWithLifecycle()
    val nights by vm.nights.collectAsStateWithLifecycle()
    RefreshNightsOnOpen(vm.nightStore)
    val back = remember(sessionId) { reviewBack(nav.previousBackStackEntry?.destination?.route) }
    val leave = rememberExitGuard(nav)
    val s = session ?: return
    val zone = java.time.ZoneId.systemDefault()
    val facts = hrFacts(s, hrState.first, zone)
    val nightRows = nightReviewRows((nights as? NightsState.Loaded)?.nights?.get(s.date.toDate()), zone)
    val scroll = rememberScrollState()
    val exercise = exercises.find { it.id == s.exerciseId }
    val swim = s.itemType == ItemType.CARDIO && isSwim(exercise)
    val picture = remember(s, facts, logs, intervals, zone, swim) { workoutPicture(s, facts, logs, intervals, zone, swim) }
    val imported = miFitnessOf(s, facts)
    val swimStatus = if (swim && hrState.second && picture != null) {
        swimHeartStatus(s.id, picture, facts, heart, imported != null)
    } else null
    val status = picture?.partialBpm?.let { "Partial heart rate · $it bpm" } ?: swimStatus
    Column(Modifier.fillMaxSize()) {
        EditorTopBar(back, s.programName ?: s.exerciseName ?: "Session", scrollPx = { scroll.value }, onBack = { leave { leave.pop() } })
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(16.dp, 8.dp, 16.dp, 32.dp)) {
            Text(s.date.toDate().format(shortDate), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            val stats = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR)
            if (!swim) {
                Text(statLine(s, logs), style = stats, color = K.Muted, modifier = Modifier.padding(top = 2.dp))
            }
            if (imported != null) {
                HeartRateBySource(s, facts, status)
            } else {
                hrLine(s, facts)?.let {
                    Text(it, style = stats, color = K.Muted, modifier = Modifier.padding(top = 2.dp).semantics { contentDescription = hrSpoken(s, facts).orEmpty() })
                }
                status?.let { Text(it, style = stats, color = K.Muted, modifier = Modifier.padding(top = 2.dp)) }
            }
            Spacer(Modifier.height(16.dp))
            if (picture?.hasChart == true) HeartPicture(picture, Modifier.padding(bottom = 16.dp))
            if (imported != null) {
                MiFitnessDetails(imported, elevated = false)
                Spacer(Modifier.height(16.dp))
            }
            if (nightRows.isNotEmpty()) GroupedList(Modifier.padding(bottom = 16.dp)) {
                nightRows.forEachIndexed { i, f -> NightReviewRow(f, muted = i > 0, divider = i > 0) }
            }
            if (s.itemType == ItemType.PROGRAM) reviewExercises(logs).forEach { sets -> ExerciseReview(sets) }
            if (s.itemType == ItemType.PROGRAM) picture?.let { SetsInOrder(it.rows) }
            else CardioReview(s, facts, intervals, exercise?.let { ex -> modalities.find { it.id == ex.modalityId }?.name }, swim, imported != null)
            if (s.itemType == ItemType.CARDIO) ReviewScores(vm, s, exercise, facts, intervals)
            if (s.note.isNotBlank() || s.effort != null) {
                SectionTitle("Notes", Modifier.padding(top = 12.dp))
                GroupedList {
                    s.effort?.let { ReviewRow("Effort", "$it / 10", divider = false) }
                    if (s.note.isNotBlank()) ReviewRow("Note", s.note, divider = s.effort != null)
                }
            }
        }
    }
}

@Composable
private fun HeartRateBySource(session: Session, facts: HrFacts, status: String?) {
    val stats = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR)
    session.avgHr?.let { manual ->
        Text("Manual average · $manual bpm", style = stats, color = K.Muted,
            modifier = Modifier.padding(top = 2.dp).semantics { contentDescription = "Manual average $manual beats per minute" })
    }
    val measured = session.copy(avgHr = null)
    val line = hrLine(measured, facts) ?: status ?: return
    val source = providerOrigin(facts)?.let { pkg -> appLabel(LocalContext.current, pkg).takeUnless { it == pkg } }
    val label = source?.let { "Measured by $it" } ?: "Measured heart rate"
    val spoken = hrSpoken(measured, facts) ?: status?.replace(" bpm", " beats per minute")
    Column(Modifier.padding(top = 2.dp).clearAndSetSemantics {
        contentDescription = listOfNotNull(label, spoken).joinToString(", ")
    }) {
        if (source != null || session.avgHr != null) {
            Text(source?.let { "Measured · $it" } ?: "Measured", style = stats, color = K.Muted)
        }
        Text(line, style = stats, color = K.Muted)
    }
}

private fun providerOrigin(facts: HrFacts): String? = when (facts) {
    is HrFacts.Filled -> facts.row.origin
    is HrFacts.Waiting -> facts.row.origin
    is HrFacts.None -> facts.row.origin
    else -> null
}

@Composable
private fun swimHeartStatus(
    id: String, picture: WorkoutPicture, facts: HrFacts, heart: HeartFill, hasImport: Boolean,
): String? {
    var response by remember(id, picture.range) { mutableStateOf<Pair<HrFacts, HrReread>?>(null) }
    LaunchedEffect(id, picture.range) {
        response = facts to withContext(Dispatchers.IO) { heart.refreshSwim(id) }
    }
    if (facts is HrFacts.Filled || facts == HrFacts.Removed) return null
    if (hasImport) return null
    val (before, result) = response ?: return "Checking heart rate…"
    return when (result.takeIf { facts == before }) {
        HrReread.FAILED, HrReread.BAND_FAILED -> "Could not read heart rate"
        HrReread.NO_RANGE, HrReread.FILLED -> null
        else -> "No heart rate readings"
    }
}

fun reviewBack(previousRoute: String?): String = if (previousRoute == Routes.TODAY) "Today" else "History"

fun reviewEntrySpoken(spokenLine: String?): String = listOfNotNull("Review", spokenLine).joinToString(", ")

@Composable
fun ReviewEntry(line: String?, spokenLine: String?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val measurer = rememberTextMeasurer()
    val title = MaterialTheme.typography.bodyLarge
    val value = MaterialTheme.typography.bodyMedium
    val density = LocalDensity.current
    GroupedList(modifier) {
        BoxWithConstraints {
            val stacked = line != null && with(density) {
                val text = measurer.measure("Review", title).size.width + measurer.measure(line, value).size.width
                text.toDp() + ROW_SIDES + ROW_GAP + CHEVRON_COLUMN > maxWidth
            }
            ListRow(
                "Review", secondary = line, divider = false, stacked = stacked,
                modifier = Modifier.clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = reviewEntrySpoken(spokenLine) },
            )
        }
    }
}

/** [ListRow]'s room beside its texts: start and end padding, the gap before the secondary, the chevron with its gap. */
private val ROW_SIDES = 30.dp
private val ROW_GAP = 8.dp
private val CHEVRON_COLUMN = 20.dp

/** A program session's sets, one list per exercise, in the order the session ran them. */
fun reviewExercises(logs: List<SetLog>): List<List<SetLog>> =
    groupBlocks(logs).flatMap { block -> block.groupBy { it.slot }.toSortedMap().values.map { sets -> sets.sortedBy { it.setIndex } } }

/** A set as Review shows it: "80 kg × 10" when done, else "skipped". */
fun reviewSet(log: SetLog): String =
    if (log.status == SetStatus.DONE) "${fmt(log.weightKg ?: 0.0, 2)} kg × ${log.reps ?: 0}" else "skipped"

@Composable
private fun ExerciseReview(sets: List<SetLog>) {
    GroupedList(Modifier.padding(bottom = 12.dp)) {
        Text(sets.first().exerciseName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp))
        sets.forEachIndexed { i, log ->
            Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 16.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Set ${i + 1}", style = MaterialTheme.typography.bodyMedium, color = K.Muted, modifier = Modifier.width(56.dp))
                val done = log.status == SetStatus.DONE
                Text(reviewSet(log), style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR), color = if (done) K.Text else K.Muted)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun CardioReview(s: Session, facts: HrFacts, intervals: List<IntervalLog>, type: String?, swim: Boolean, hasImport: Boolean) {
    val distance = shownMeters(s, swim)
    val rows = listOfNotNull(
        type?.takeUnless { swim && s.exerciseName.orEmpty().contains(it, ignoreCase = true) }?.let { "Type" to it },
        s.timeSec?.let { "Time" to "${it / 60} min" + if (it % 60 > 0) " ${it % 60} s" else "" },
        distance?.takeIf { swim || s.distanceM != null }?.let { "Distance" to "${fmt(it / 1000.0, if (swim) 3 else 2)} km" },
        paceLine(s.timeSec, distance, swim)?.let { "Pace" to it },
        shownAvgHr(s, facts)?.takeUnless { hasImport }?.let { "Avg heart rate" to "$it bpm" },
        s.watts?.let { "Avg watts" to "$it W" },
        s.laps?.let { "Laps" to "$it" },
        s.poolLength?.takeIf { s.laps != null }?.let { "Pool length" to "$it m" },
        s.stroke?.let { "Stroke" to it },
    )
    if (rows.isNotEmpty()) GroupedList { rows.forEachIndexed { i, (k, v) -> ReviewRow(k, v, divider = i > 0) } }
    if (intervals.isNotEmpty()) {
        SectionTitle("Intervals", Modifier.padding(top = 24.dp))
        GroupedList {
            intervals.forEachIndexed { i, iv ->
                ReviewRow("Round ${i + 1}", listOfNotNull(shownRoundHr(iv, facts)?.let { "$it bpm" }, iv.watts?.let { "$it W" }).joinToString(" · ").ifEmpty { "—" }, divider = i > 0)
            }
        }
    }
}

@Composable
private fun NightReviewRow(f: NightFact, muted: Boolean, divider: Boolean) {
    Box(Modifier.clearAndSetSemantics { contentDescription = f.spoken }) {
        FieldRow(f.label, divider = divider) { Text(f.value, style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = TABULAR), color = if (muted) K.Muted else K.Text) }
    }
}

/** A label and its value, nothing to tap. */
@Composable
private fun ReviewRow(label: String, value: String, divider: Boolean) {
    FieldRow(label, divider = divider) { Text(value, style = MaterialTheme.typography.bodyLarge, color = K.Text) }
}
