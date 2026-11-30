package dev.mirzohidkhon.khonfitness.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.mirzohidkhon.khonfitness.band.BandKey
import dev.mirzohidkhon.khonfitness.band.RfcommConnector
import dev.mirzohidkhon.khonfitness.ui.Icons
import dev.mirzohidkhon.khonfitness.ui.components.GroupFooter
import dev.mirzohidkhon.khonfitness.ui.components.GroupedList
import dev.mirzohidkhon.khonfitness.ui.components.IconTile
import dev.mirzohidkhon.khonfitness.ui.components.ListRow
import dev.mirzohidkhon.khonfitness.ui.components.PrimaryButton
import dev.mirzohidkhon.khonfitness.ui.components.TextButton
import dev.mirzohidkhon.khonfitness.ui.theme.K
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

const val BAND_NOTE = "During an interval timer, Khon reads your heart rate from your Xiaomi Smart Band. Mi Fitness loses the band for that time and gets it back after the timer."
const val BAND_KEY_HINT = "The key has 32 characters, 0 to 9 and a to f."

enum class BandRowState(val text: String) { Off("Off"), NeedsPermission("Needs Bluetooth permission"), On("On") }

fun bandRowState(keyStored: Boolean, permitted: Boolean): BandRowState = when {
    !keyStored -> BandRowState.Off
    !permitted -> BandRowState.NeedsPermission
    else -> BandRowState.On
}

/** The dialog came back in less time than a person needs to answer it, so the system did not show it. */
private const val NO_DIALOG_MS = 400L

/**
 * "Band heart rate" in Settings: the band key and the Bluetooth permission. The stored key never reaches the
 * composition, only whether one is stored.
 */
@Composable
fun BandLinkRow(
    divider: Boolean,
    key: BandKey = BandKey.of(LocalContext.current),
    supported: Boolean = Build.VERSION.SDK_INT >= 31,
) {
    val context = LocalContext.current
    val stored by remember(key) { key.flow.map { it != null } }.collectAsState(initial = null)
    var permitted by remember { mutableStateOf(RfcommConnector.permitted(context)) }
    LifecycleResumeEffect(Unit) { permitted = RfcommConnector.permitted(context); onPauseOrDispose { } }
    var open by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    var askedAt by remember { mutableStateOf(0L) }
    var blocked by remember { mutableStateOf(false) }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { permitted = RfcommConnector.permitted(context) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permitted = RfcommConnector.permitted(context)
        val activity = context.findActivity()
        if (!granted && activity != null && !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.BLUETOOTH_CONNECT)) {
            blocked = true
            if (SystemClock.elapsedRealtime() - askedAt < NO_DIALOG_MS) runCatching { settings.launch(appSettingsIntent(context.packageName)) }
        }
    }

    val state = stored?.let { bandRowState(it, permitted) }
    ListRow("Band heart rate", secondary = state?.text, divider = divider, leading = { IconTile(Icons.Heart, K.Blue) }) { open = true }
    if (open && stored != null) BandLinkSheet(
        keyStored = stored == true, permitted = permitted, supported = supported,
        onDismiss = { open = false },
        onSave = { text -> scope.launch { key.set(text) } },
        onRemove = { open = false; confirmRemove = true },
        onAllow = {
            if (blocked) runCatching { settings.launch(appSettingsIntent(context.packageName)) }
            else { askedAt = SystemClock.elapsedRealtime(); ask.launch(Manifest.permission.BLUETOOTH_CONNECT) }
        },
    )
    if (confirmRemove) ConfirmSheet(
        "Remove band key?", "Khon stops reading your heart rate from the band. You can enter the key again later.", "Remove key",
        onDismiss = { confirmRemove = false; open = true },
    ) { confirmRemove = false; scope.launch { key.clear() } }
}

@Composable
fun BandLinkSheet(
    keyStored: Boolean,
    permitted: Boolean,
    supported: Boolean,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onRemove: () -> Unit,
    onAllow: () -> Unit,
) {
    Sheet("Band heart rate", onDismiss) {
        if (!supported) {
            Text("Needs Android 12 or newer.", color = K.Muted, style = MaterialTheme.typography.bodyMedium)
            return@Sheet
        }
        Text(BAND_NOTE, color = K.Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 16.dp))
        if (!keyStored) KeyEntry(onSave) else {
            GroupedList(elevated = true) { ListRow("Key saved", chevron = false, divider = false) }
            if (!permitted) PrimaryButton("Allow Bluetooth", Modifier.padding(top = 20.dp), onClick = onAllow)
            Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) { TextButton("Remove key", color = K.Red, onClick = onRemove) }
        }
    }
}

/** Plain `remember`: the typed key never goes into a saved-state bundle, and leaves memory with the sheet. */
@Composable
private fun KeyEntry(onSave: (String) -> Unit) {
    var draft by remember { mutableStateOf("") }
    val valid = BandKey.isValid(draft)
    SheetGroupTitle("Band key")
    GroupedList(elevated = true) {
        BasicTextField(
            draft, { draft = it }, singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = K.Text, fontFamily = FontFamily.Monospace),
            cursorBrush = SolidColor(K.Accent),
            // Password: keyboards then offer no suggestions and learn nothing from the key.
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = "Band key" },
            decorationBox = { inner -> Box(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), contentAlignment = Alignment.CenterStart) { inner() } },
        )
    }
    if (draft.isNotEmpty() && !valid) GroupFooter(BAND_KEY_HINT, error = true)
    PrimaryButton("Save", Modifier.padding(top = 20.dp), enabled = valid) { onSave(draft) }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
