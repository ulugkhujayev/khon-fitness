package dev.mirzohidkhon.khonfitness.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.mirzohidkhon.khonfitness.band.BandKey
import dev.mirzohidkhon.khonfitness.band.MiFitness
import dev.mirzohidkhon.khonfitness.band.RfcommConnector
import dev.mirzohidkhon.khonfitness.ui.Icons
import dev.mirzohidkhon.khonfitness.ui.components.ActionRow
import dev.mirzohidkhon.khonfitness.ui.components.GroupFooter
import dev.mirzohidkhon.khonfitness.ui.components.GroupedList
import kotlinx.coroutines.flow.map

/** Spoken by the Mi Fitness button on the timer. */
const val MI_FITNESS_NOTE = "Mi Fitness interrupts the band heart rate every minute. " +
    "Open Mi Fitness app info and turn off the Nearby devices permission for this workout."

const val MI_FITNESS_BACK_TITLE = "Turn Mi Fitness back on"
const val MI_FITNESS_BACK_FOOTER = "Mi Fitness has no Nearby devices permission, so it cannot sync the band. " +
    "Allow it again in app info."

/** Where Mi Fitness stands, read again each time the screen resumes, and an opener for its app info page. */
class MiFitnessAccess(val state: MiFitness, val bandWanted: Boolean, val open: () -> Unit)

@Composable
fun rememberMiFitness(): MiFitnessAccess {
    val context = LocalContext.current
    val stored by remember { BandKey.of(context).flow.map { it != null } }.collectAsState(initial = false)
    var state by remember { mutableStateOf(MiFitness.of(context)) }
    var permitted by remember { mutableStateOf(RfcommConnector.permitted(context)) }
    LifecycleResumeEffect(Unit) {
        state = MiFitness.of(context)
        permitted = RfcommConnector.permitted(context)
        onPauseOrDispose { }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { state = MiFitness.of(context) }
    return MiFitnessAccess(state, stored && permitted) { runCatching { launcher.launch(appSettingsIntent(MiFitness.PACKAGE)) } }
}

/** On the cardio form after a band run: Mi Fitness is still off the band, so it cannot sync. */
@Composable
fun MiFitnessBackNote(modifier: Modifier = Modifier, access: MiFitnessAccess = rememberMiFitness()) {
    if (!access.bandWanted || access.state != MiFitness.OFF_BAND) return
    Column(modifier) {
        GroupedList { ActionRow(Icons.Heart, MI_FITNESS_BACK_TITLE, divider = false, onClick = access.open) }
        GroupFooter(MI_FITNESS_BACK_FOOTER, Modifier.padding(top = 8.dp))
    }
}
