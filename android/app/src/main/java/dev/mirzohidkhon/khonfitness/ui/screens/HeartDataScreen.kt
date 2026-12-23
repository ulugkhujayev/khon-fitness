package dev.mirzohidkhon.khonfitness.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.mirzohidkhon.khonfitness.KhonApp
import dev.mirzohidkhon.khonfitness.data.*
import dev.mirzohidkhon.khonfitness.health.HcStatus
import dev.mirzohidkhon.khonfitness.health.HealthHeartSource
import dev.mirzohidkhon.khonfitness.health.HealthImport
import dev.mirzohidkhon.khonfitness.ui.AppViewModel
import dev.mirzohidkhon.khonfitness.ui.Icons
import dev.mirzohidkhon.khonfitness.ui.components.*
import dev.mirzohidkhon.khonfitness.ui.theme.K
import java.time.Clock
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

class HeartAccess(val status: () -> HcStatus, val granted: suspend () -> Boolean) {
    companion object {
        fun of(context: Context) = withPermissions(
            status = { HealthImport.status(context) },
            permissions = { HealthImport.client(context).permissionController.getGrantedPermissions() },
        )

        fun withPermissions(status: () -> HcStatus, permissions: suspend () -> Set<String>) =
            HeartAccess(status, granted = { HealthHeartSource.HEART_READ in permissions() })
    }
}

/** The name of [BAND_ORIGIN] on the heart rate sheet: it is no installed package. */
const val BAND_SOURCE_LABEL = "Band, live in Khon"

fun appLabel(context: Context, pkg: String): String =
    if (pkg == BAND_ORIGIN) BAND_SOURCE_LABEL else runCatching { context.packageManager.let { pm -> pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg)

@Composable
fun HeartDataScreen(
    vm: AppViewModel,
    nav: NavHostController,
    heart: HeartFill = (LocalContext.current.applicationContext as KhonApp).heartFill,
    access: HeartAccess = HeartAccess.of(LocalContext.current.applicationContext),
    clock: Clock = Clock.systemDefaultZone(),
) {
    val context = LocalContext.current
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val exercises by vm.exercises.collectAsStateWithLifecycle()
    val rows by vm.allSessionHr.collectAsStateWithLifecycle()
    val intervals by vm.allIntervalLogs.collectAsStateWithLifecycle()
    val today = rememberToday(clock)
    val zone = clock.zone
    val byId = remember(rows) { rows.associateBy { it.sessionId } }
    val swimIds = remember(exercises) {
        exercises.filter { it.kind == Kind.CARDIO && it.modalityId == "swim" }.mapTo(mutableSetOf()) { it.id }
    }
    val list = remember(sessions, today, byId, zone, swimIds) {
        hrDataSessions(sessions, today, swimIds) { session ->
            val row = byId[session.id]
            row?.miFitness != null && miFitnessOf(session, hrFacts(session, row, zone)) != null
        }
    }

    val showRecovery = list.any { it.isGymOrSwim(swimIds) }
    fun dateLabel(s: Session): String {
        val date = s.date.toDate()
        return if (date.year == today.year) date.format(shortDate) else targetDate(date, today)
    }

    var status by remember { mutableStateOf(access.status()) }
    var granted by remember { mutableStateOf<Boolean?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    fun refreshAccess() {
        status = access.status()
        refresh++
    }
    LifecycleResumeEffect(Unit) {
        refreshAccess()
        onPauseOrDispose { }
    }
    val permLauncher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { permissions ->
        if (HealthHeartSource.HEART_READ in permissions) heart.fillHeartRate()
        refreshAccess()
    }
    LaunchedEffect(refresh, status) {
        if (status == HcStatus.AVAILABLE) granted = runCatching { access.granted() }.getOrDefault(false)
    }

    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var sheetNo by rememberSaveable { mutableIntStateOf(0) }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    fun openSheet(id: String) { open = id; sheetNo++; confirmRemove = false }
    fun close() { open = null; sheetNo++; confirmRemove = false }

    Column(Modifier.fillMaxSize()) {
        val scroll = rememberScrollState()
        EditorTopBar("Settings", "Heart rate data", scrollPx = { scroll.value }, onBack = { nav.popBackStack() })
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(16.dp, 8.dp, 16.dp, 32.dp)) {
            HeartDataActions(vm.repo, heart, showRecovery, workoutOpen = open != null)
            Spacer(Modifier.height(20.dp))
            if (status != HcStatus.AVAILABLE || granted == false) {
                HealthIntro(
                    status, granted == true,
                    onStore = { url -> context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                    onAllow = { permLauncher.launch(setOf(HealthHeartSource.HEART_READ)) },
                    onCheckAgain = ::refreshAccess,
                    allowTitle = "Read heart rate",
                    allowLine = "Allow this app to read heart rate from Health Connect. Nothing is written back.",
                )
                Spacer(Modifier.height(24.dp))
            }
            GroupedList {
                if (list.isEmpty()) EmptyLine("No sessions in the last 30 days")
                list.forEachIndexed { i, s ->
                    val facts = hrFacts(s, byId[s.id], zone)
                    HeartRow(sessionName(s), dateLabel(s), hrStateText(s, facts), hrStateSpoken(s, facts), divider = i > 0) { openSheet(s.id) }
                }
            }
        }
    }

    val shown = open?.let { id -> list.find { it.id == id } }
    LaunchedEffect(open, shown == null, sessions) { if (open != null && shown == null) close() }
    if (shown == null) return
    val id = shown.id

    if (confirmRemove) {
        ConfirmSheet("Remove heart rate?", "", "Remove", onDismiss = { confirmRemove = false }) {
            confirmRemove = false
            vm.run { heart.removeHeartRate(id) }
        }
        return
    }
    key(sheetNo) { HeartSheet(vm, heart, shown, dateLabel(shown), byId[id], intervals.filter { it.sessionId == id }, zone, onRemove = { confirmRemove = true }, onClose = ::close) }
}

@Composable
private fun HeartSheet(vm: AppViewModel, heart: HeartFill, s: Session, date: String, row: SessionHr?, rounds: List<IntervalLog>, zone: ZoneId, onRemove: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val id = s.id
    val range = hrWindow(s, zone)
    var asked by remember(range, row) { mutableStateOf<Any?>(null) }
    var failed by remember(range, row) { mutableStateOf(false) }
    var bandFailed by remember(range, row) { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val sheet = remember(s, row, rounds, zone, failed, bandFailed, context) {
        hrSheet(s, row, rounds, zone, failed = failed, bandFailed = bandFailed) { appLabel(context, it) }
    }
    Sheet(sessionName(s), onClose) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(date, style = MaterialTheme.typography.bodyMedium, color = K.Muted, modifier = Modifier.padding(bottom = 12.dp))
            val graph = sheet.miFitness?.takeIf { it.minutes.size > 1 }
            val chartHasRange = graph != null && range != null &&
                clockRange(graph.fromMs, graph.toMs, ZoneOffset.ofTotalSeconds(graph.offsetMinutes * 60)) ==
                clockRange(range.fromMs, range.toMs, zone)
            if (!chartHasRange || sheet.facts.size > 1) {
                GroupedList(elevated = true) { sheet.facts.forEachIndexed { i, (k, v) -> FactRow(k, v, divider = i > 0) } }
            }
            sheet.miFitness?.let { MiFitnessDetails(it, elevated = true) }
            if (sheet.earlier.isNotEmpty()) EarlierReadings(sheet.earlier, zone)
            val bounds = sheet.useRange
            if (sheet.reread || bounds != null) GroupedList(Modifier.padding(top = 20.dp), elevated = true) {
                if (bounds != null) ActionRow(Icons.Check, "Use this time range", enabled = !confirming, divider = false) {
                    if (confirming) return@ActionRow
                    confirming = true
                    asked = null
                    failed = false
                    bandFailed = false
                    vm.run { try { vm.repo.confirmRange(id, bounds.fromMs, bounds.toMs) } finally { confirming = false } }
                }
                if (sheet.reread) ActionRow(Icons.Restore, "Read again", enabled = !reading, divider = bounds != null) {
                    if (reading) return@ActionRow
                    val request = Any()
                    asked = request
                    failed = false
                    bandFailed = false
                    reading = true
                    scope.launch {
                        try {
                            val result = try {
                                heart.rereadHeartRate(id)
                            } catch (_: CancellationException) {
                                ensureActive()
                                HrReread.FAILED
                            }
                            if (asked === request) when (result) {
                                HrReread.FAILED -> failed = true
                                HrReread.BAND_FAILED -> bandFailed = true
                                else -> Unit
                            }
                        } finally {
                            reading = false
                        }
                    }
                }
            }
            val line = if (reading) "Reading heart rate…" else sheet.line
            if (line != null) GroupFooter(line, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, error = failed || bandFailed)
            if (sheet.remove) GroupedList(Modifier.padding(top = 20.dp), elevated = true) {
                ActionRow(Icons.Trash, "Remove", color = K.Red, divider = false, onClick = onRemove)
            }
        }
    }
}

@Composable
private fun EarlierReadings(readings: List<EarlierReading>, zone: ZoneId) {
    var open by remember(readings) { mutableStateOf(false) }
    GroupedList(Modifier.padding(top = 20.dp), elevated = true) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { open = !open }
                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }.padding(start = 16.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Earlier readings", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
            Text(readings.size.toString(), style = MaterialTheme.typography.bodyMedium, color = K.Muted)
            Icon(Icons.ChevronRight, contentDescription = null, tint = K.Dim, modifier = Modifier.padding(start = 6.dp).size(14.dp).rotate(if (open) 90f else 0f))
        }
        if (open) {
            LazyColumn(Modifier.heightIn(max = 280.dp)) {
                items(readings) { reading ->
                    Column(Modifier.semantics(mergeDescendants = true) {}) {
                        FieldRow(reading.timeIn(zone), note = reading.source) {
                            Text("${reading.bpm} bpm", style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = TABULAR))
                        }
                    }
                }
            }
        }
    }
    if (open) GroupFooter("These readings do not affect the workout average.")
}

fun sessionName(s: Session): String = s.programName ?: s.exerciseName ?: "Session"

@Composable
private fun HeartRow(name: String, date: String, state: String, spoken: String, divider: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        if (divider) HorizontalDivider(Modifier.padding(start = 16.dp), color = K.Divider, thickness = 0.7.dp)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick)
                .clearAndSetSemantics { contentDescription = "$name, $date, $spoken"; role = Role.Button }
                .padding(start = 16.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val stacked = LocalDensity.current.fontScale >= 1.5f
            val label = labelsKeptWithNumbers(state)
            val style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
                Text(date, style = MaterialTheme.typography.bodyMedium, color = K.Muted, modifier = Modifier.padding(top = 2.dp))
                if (stacked) Text(label, style = style, color = K.Muted)
            }
            if (!stacked) Text(label, style = style, color = K.Muted, textAlign = TextAlign.End,
                modifier = Modifier.padding(start = 8.dp).widthIn(max = 136.dp))
            Chevron()
        }
    }
}

@Composable
private fun FactRow(label: String, value: String, divider: Boolean) {
    FieldRow(label, divider = divider) { Text(value, style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = TABULAR), color = K.Text, textAlign = TextAlign.End) }
}

private fun labelsKeptWithNumbers(state: String) = state.replace("avg ", "avg\u00A0").replace("max ", "max\u00A0")
