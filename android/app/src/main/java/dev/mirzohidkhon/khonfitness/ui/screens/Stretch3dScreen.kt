package dev.mirzohidkhon.khonfitness.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mirzohidkhon.khonfitness.ui.Icons
import dev.mirzohidkhon.khonfitness.ui.components.Figures
import dev.mirzohidkhon.khonfitness.ui.components.Stretch3dView
import dev.mirzohidkhon.khonfitness.ui.components.StretchTimeline
import dev.mirzohidkhon.khonfitness.ui.theme.K

private val outfits = listOf(
    Triple("lagoon", "Stone shirt", Color(0xFFD5D9D6)),
    Triple("ember", "Clay shirt", Color(0xFFC9694A)),
    Triple("iris", "Pine shirt", Color(0xFF508370)),
)

@Composable
internal fun Stretch3dScreen(
    initialClip: String? = null,
    initialMirror: Boolean = false,
    onBack: () -> Unit,
) {
    var playing by rememberSaveable { mutableStateOf(true) }
    var mirror by rememberSaveable { mutableStateOf(initialMirror) }
    var highlight by rememberSaveable { mutableStateOf(false) }
    var kit by rememberSaveable { mutableStateOf("lagoon") }
    var resetSignal by rememberSaveable { mutableIntStateOf(0) }
    var selectedClip by rememberSaveable { mutableStateOf(initialClip) }
    var clips by remember { mutableStateOf(emptyList<String>()) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var scrubbing by remember(selectedClip) { mutableStateOf(false) }
    val timeline = rememberSaveable(saver = StretchTimeline.Saver) { StretchTimeline() }
    val screen = LocalConfiguration.current
    val compact = screen.screenHeightDp < 530
    val wide = screen.screenWidthDp >= 580 && screen.screenWidthDp > screen.screenHeightDp
    val index = clips.indexOf(selectedClip).coerceAtLeast(0)
    val clip = clips.getOrNull(index)
    fun step(delta: Int) {
        if (clips.isNotEmpty()) selectedClip = clips[(index + delta + clips.size) % clips.size]
    }
    val backButton: @Composable () -> Unit = {
        IconButton(onBack, Modifier.background(K.StudioControl, CircleShape)) {
            Icon(Icons.ChevronLeft, "Back", tint = K.Text)
        }
    }
    val heading: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (compact || wide) 0.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (!wide) backButton()
            Text(
                clip?.let(Figures::name) ?: "3D stretches",
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                color = K.Text,
                textAlign = TextAlign.Center,
                fontSize = if (compact || wide) 16.sp else 19.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 23.sp,
            )
            Row(
                Modifier.height(48.dp).clip(CircleShape).background(K.StudioControl)
                    .clickable(enabled = clip != null, role = Role.Button) { choosing = true }
                    .semantics { contentDescription = "Choose stretch" }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(if (clip != null) "${index + 1}/${clips.size}" else "…", color = K.StudioAccent, fontSize = 14.sp)
                Icon(Icons.ChevronRight, null, Modifier.size(14.dp).rotate(90f), tint = K.StudioAccent)
            }
        }
    }
    val stage: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier) {
            Stretch3dView(
                selectedClip,
                mirror,
                playing && !scrubbing,
                Modifier.fillMaxSize(),
                resetSignal,
                onClipNames = { clips = it },
                timeline = timeline,
                kit = kit,
                highlight = highlight,
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to K.Studio, .056f to Color.Transparent, .944f to Color.Transparent, 1f to K.Studio,
                    ),
                ),
            )
            if (wide) Box(Modifier.padding(12.dp)) { backButton() }
        }
    }
    val controls: @Composable () -> Unit = {
        if (!compact || wide) {
            if (!compact) {
                Text(
                    "Drag to rotate  ·  Pinch to zoom",
                    color = K.StudioMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
            Row(
                Modifier.widthIn(max = 540.dp).fillMaxWidth().padding(start = 24.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    Row(
                        Modifier.height(48.dp).clip(CircleShape)
                            .toggleable(highlight, role = Role.Switch) { highlight = it }
                            .padding(vertical = 5.dp)
                            .background(K.StudioControl, CircleShape).padding(horizontal = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val dot = if (highlight) Color(0xFFFFAD52) else Color.Transparent
                        Box(
                            Modifier.size(12.dp).background(dot, CircleShape)
                                .border(1.dp, if (highlight) dot else K.StudioMuted, CircleShape),
                        )
                        Text("Muscles", color = if (highlight) K.Text else K.StudioMuted, fontSize = 14.sp)
                    }
                }
                for ((value, label, color) in outfits) {
                    val active = value == kit
                    Box(
                        Modifier.size(48.dp).clip(CircleShape)
                            .selectable(active, role = Role.RadioButton) { kit = value }
                            .semantics { contentDescription = label },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(32.dp)
                                .border(2.dp, if (active) K.Text else Color.Transparent, CircleShape)
                                .padding(5.dp).background(color, CircleShape),
                        )
                    }
                }
            }
        }
        StretchSlider(timeline, clip != null) { scrubbing = it }
        Row(
            Modifier.widthIn(max = 490.dp).fillMaxWidth().padding(horizontal = 14.dp)
                .padding(bottom = if (compact || wide) 4.dp else 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.clip(CircleShape).clickable(role = Role.Button) { mirror = !mirror }
                    .semantics { selected = mirror }.padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val color = if (mirror) K.StudioAccent else K.StudioMuted
                Icon(Icons.Swap, null, tint = color)
                Text("Mirror", color = color, fontSize = 12.sp)
            }
            IconButton({ step(-1) }, enabled = clip != null) {
                Icon(Icons.SkipBack, "Previous stretch", tint = K.Text)
            }
            IconButton(
                { playing = !playing },
                Modifier.size(if (compact || wide) 52.dp else 68.dp).background(K.StudioAccent, CircleShape),
            ) {
                Icon(
                    if (playing) Icons.Pause else Icons.Play,
                    if (playing) "Pause" else "Play",
                    Modifier.size(32.dp),
                    tint = K.Studio,
                )
            }
            IconButton({ step(1) }, enabled = clip != null) {
                Icon(Icons.SkipForward, "Next stretch", tint = K.Text)
            }
            Column(
                Modifier.clip(CircleShape).clickable(role = Role.Button) { resetSignal++ }
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Reset, null, tint = K.StudioMuted)
                Text("Reset", color = K.StudioMuted, fontSize = 12.sp)
            }
        }
    }
    val layout = Modifier.fillMaxSize().background(K.Studio)
    if (wide) {
        Row(layout, verticalAlignment = Alignment.CenterVertically) {
            stage(Modifier.weight(1f).fillMaxHeight())
            Column(
                Modifier.widthIn(min = 298.dp, max = 390.dp).fillMaxWidth(.4f)
                    .verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                heading()
                controls()
            }
        }
    } else {
        Column(layout, horizontalAlignment = Alignment.CenterHorizontally) {
            heading()
            stage(Modifier.weight(1f).fillMaxWidth())
            controls()
        }
    }
    if (choosing) {
        Sheet("Choose stretch", { choosing = false }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ChoiceList {
                    clips.forEachIndexed { i, key ->
                        ChoiceRow(Figures.name(key), selected = key == clip, divider = i != 0) {
                            if (key != clip) selectedClip = key
                            choosing = false
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StretchSlider(timeline: StretchTimeline, enabled: Boolean, onScrub: (Boolean) -> Unit) {
    Slider(
        value = timeline.progress,
        onValueChange = { fraction ->
            onScrub(true)
            timeline.onSeek?.invoke(fraction)
        },
        onValueChangeFinished = { onScrub(false) },
        enabled = enabled,
        modifier = Modifier.widthIn(max = 540.dp).fillMaxWidth().padding(horizontal = 26.dp)
            .semantics { contentDescription = "Stretch progress" },
        thumb = { Box(Modifier.size(15.dp).background(K.StudioAccent, CircleShape)) },
        track = {
            Box(Modifier.fillMaxWidth().height(4.dp).background(K.StudioControl, CircleShape)) {
                Box(Modifier.fillMaxWidth(timeline.progress).height(4.dp).background(K.StudioAccent, CircleShape))
            }
        },
    )
}
