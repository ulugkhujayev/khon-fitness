package dev.mirzohidkhon.khonfitness.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import dev.mirzohidkhon.khonfitness.R
import dev.mirzohidkhon.khonfitness.health.HcStatus
import dev.mirzohidkhon.khonfitness.health.HealthHeartSource
import dev.mirzohidkhon.khonfitness.sync.MiSyncState
import dev.mirzohidkhon.khonfitness.sync.MiSyncStatus
import dev.mirzohidkhon.khonfitness.ui.Icons
import dev.mirzohidkhon.khonfitness.ui.components.*
import dev.mirzohidkhon.khonfitness.ui.theme.K
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val checkedAt = DateTimeFormatter.ofPattern("MMM d, HH:mm")

private fun MiSyncState.result() = when (status) {
    MiSyncStatus.IDLE -> null
    MiSyncStatus.CHECKING -> "Checking heart rate…"
    MiSyncStatus.READING_CHART -> "Reading Mi Fitness chart…"
    MiSyncStatus.SAVED -> when {
        saved == 1 -> "Saved 1 reading"
        saved > 1 -> "Saved $saved readings"
        else -> null
    }
    MiSyncStatus.NO_READINGS -> "No matching readings"
    MiSyncStatus.UP_TO_DATE -> "Up to date"
    MiSyncStatus.INTERRUPTED -> "Scan stopped"
    MiSyncStatus.UNSUPPORTED -> "Unrecognized Mi Fitness layout"
    MiSyncStatus.UNVERIFIED_TIME -> "Workout time unverified"
    MiSyncStatus.FAILED -> "Check failed"
}

private fun MiSyncState.summary(health: HcStatus): String {
    if (!enabled) return "Off"
    val hint = when {
        !installed -> "Install Mi Fitness for charts"
        !connected -> "Check Accessibility"
        !bandConnectedAllowed -> "Check Nearby devices"
        health == HcStatus.AVAILABLE && !heartGranted -> "Allow heart rate access"
        backgroundSupported && !backgroundGranted && heartGranted -> "Foreground only"
        else -> null
    }
    val time = if (status == MiSyncStatus.SAVED && saved > 0) null else lastCheck()
    return listOfNotNull("On", result(), hint, time).joinToString(" · ")
}

private fun MiSyncState.lastCheck(): String? = if (lastChecked > 0)
    "Last check ${Instant.ofEpochMilli(lastChecked).atZone(ZoneId.systemDefault()).format(checkedAt)}" else null

@Composable
internal fun MiSyncSettings(
    state: MiSyncState,
    health: HcStatus,
    onEnabled: (Boolean) -> Unit,
    onRefresh: () -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pending by rememberSaveable { mutableStateOf(false) }
    val accessibility = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        pending = false
        onRefresh()
    }
    val permissions = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        pending = false
        onRefresh()
    }
    fun launch(failure: String, request: () -> Unit) {
        if (pending) return
        pending = true
        error = null
        try {
            request()
        } catch (_: RuntimeException) {
            pending = false
            error = failure
        }
    }
    fun openSettings() = launch("Could not open Accessibility. Open it in Android Settings.") {
        accessibility.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }
    GroupedList {
        ListRow("Automatic sync", secondary = state.summary(health), stacked = if (state.enabled) true else null, divider = false) {
            open = true
            error = null
        }
    }
    if (!open) return
    Sheet("Automatic sync", onDismiss = { open = false }) {
        if (!state.enabled) {
            var accepted by remember { mutableStateOf(false) }
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Disclosure(onCancel = { open = false }) {
                    if (!open || accepted || pending) return@Disclosure
                    accepted = true
                    onEnabled(true)
                    if (state.installed && !state.connected) openSettings()
                }
            }
        } else {
            TintedButton("Turn off", Modifier.padding(bottom = 12.dp), color = K.Red) {
                open = false
                onEnabled(false)
            }
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SyncStatus(state, health, error, onSettings = ::openSettings) {
                    launch("Could not open Health Connect. Check access in Android Settings.") {
                        permissions.launch(buildSet {
                            add(HealthHeartSource.HEART_READ)
                            if (state.backgroundSupported) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun Disclosure(onCancel: () -> Unit, onEnable: () -> Unit) {
    val style = MaterialTheme.typography.bodyMedium
    Text("Khon reads heart rate from Health Connect for saved swims and gym sessions, including in the background if allowed. If Health Connect already allows exercise access, Khon can check original workout times.", style = style)
    Text("For missing readings, Khon may open Mi Fitness while Khon is on screen or use it if already open.", style = style)
    Text("Khon reads screen content only from Mi Fitness. It uses Accessibility to read the Health screen, calendar and heart rate chart. It scrolls and taps automatically on screen. Leave Mi Fitness to stop the scan.", style = style)
    Text("Android shares window positions so Khon can stop if another window covers a tap.", style = style)
    Text("Khon saves only matching times and readings on this phone. Mi Fitness controls its own cloud settings.", style = style)
    PrimaryButton("Turn on", onClick = onEnable)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextButton("Cancel", color = K.Muted, onClick = onCancel) }
}

@Composable
private fun SyncStatus(state: MiSyncState, health: HcStatus, error: String?, onSettings: () -> Unit, onHealth: () -> Unit) {
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    Column {
        Text(state.result() ?: "Sync is on", live, style = MaterialTheme.typography.titleMedium)
        state.lastCheck()?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = K.Muted) }
        if (state.status == MiSyncStatus.UNVERIFIED_TIME) {
            Text(
                "Khon skips a chart if it cannot confirm the workout time zone. Health Connect can still supply timestamped readings.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (error != null) GroupFooter(error, live, error = true)
    }
    Column {
        val chart = when {
            !state.installed -> "Install Mi Fitness to read charts."
            !state.connected -> "Accessibility is disconnected. In Android Settings, open Accessibility and turn on ${stringResource(R.string.mi_chart_label)}."
            state.status == MiSyncStatus.UNSUPPORTED -> "Khon stopped because the chart layout changed."
            else -> "Accessibility is connected. Leave Mi Fitness to stop a scan."
        }
        GroupedList(elevated = true) {
            ListRow("Mi Fitness", divider = false, chevron = false)
            if (state.installed && !state.connected) ActionRow(Icons.Gear, "Open Accessibility", onClick = onSettings)
        }
        GroupFooter(chart)
        if (state.installed && !state.bandConnectedAllowed) {
            GroupFooter("Mi Fitness needs Nearby devices for new band readings. Khon can still use existing charts.")
        }
    }
    Column {
        val access = when {
            health == HcStatus.NOT_INSTALLED -> "Health Connect is unavailable."
            health == HcStatus.UPDATE_REQUIRED -> "Health Connect needs an update."
            !state.heartGranted && state.backgroundSupported && !state.backgroundGranted ->
                "Allow Khon to read heart rate. You can also allow background checks."
            !state.heartGranted -> "Khon needs permission to read heart rate."
            !state.backgroundSupported -> "Khon can read heart rate only while open on this phone."
            !state.backgroundGranted -> "Khon can read heart rate while open. Background access is off."
            !state.scheduled -> "Background access is on. No check is scheduled."
            else -> "Khon can read heart rate in the background."
        }
        GroupedList(elevated = true) {
            ListRow("Health Connect", divider = false, chevron = false)
            if (health == HcStatus.AVAILABLE && (!state.heartGranted || state.backgroundSupported && !state.backgroundGranted)) {
                ActionRow(Icons.Heart, if (state.heartGranted) "Allow background access" else "Allow heart rate access", onClick = onHealth)
            }
        }
        GroupFooter(access)
    }
}
