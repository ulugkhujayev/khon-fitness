package dev.mirzohidkhon.khonfitness.ui.components

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mirzohidkhon.khonfitness.data.StretchDemo
import dev.mirzohidkhon.khonfitness.data.forDemoSide
import dev.mirzohidkhon.khonfitness.ui.Icons
import dev.mirzohidkhon.khonfitness.ui.theme.K
import kotlinx.serialization.json.Json

internal fun readDemoGuides(context: Context, path: String): Map<String, StretchDemo> = try {
    context.assets.open(path).bufferedReader().use { Json.decodeFromString<Map<String, StretchDemo>>(it.readText()) }
} catch (_: java.io.IOException) {
    emptyMap()
} catch (_: kotlinx.serialization.SerializationException) {
    emptyMap()
}

internal data class StretchViewState(
    val figure: String,
    val mirror: Boolean,
    val playing: Boolean,
    val resetSignal: Int,
    val timeline: StretchTimeline,
    val cycle: Float?,
)

internal val LocalStretchViewer = staticCompositionLocalOf<@Composable (StretchViewState) -> Unit> {
    { view ->
        Stretch3dView(view.figure, view.mirror, view.playing, Modifier.fillMaxSize(), view.resetSignal,
            timeline = view.timeline, cycle = view.cycle)
    }
}

@Composable
fun StretchDemonstration(
    figure: String,
    modifier: Modifier = Modifier,
    mirror: Boolean = false,
    exerciseCycle: Float? = null,
    title: String? = null,
    subtitle: String? = null,
    fallbackCue: String = "",
    availableHeight: Dp? = null,
) {
    val context = LocalContext.current
    val guides = remember(context) { readDemoGuides(context, "stretch_demos/guides.json") }
    val guide = guides[figure]
    if (guide == null || guide.steps.isEmpty() || figure !in Figures.keys) {
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            if (title != null) GuideTitle(title, subtitle)
            Text("No demonstration for this stretch", color = K.Muted, modifier = Modifier.padding(vertical = 12.dp))
            if (fallbackCue.isNotBlank()) Text(fallbackCue, color = K.Text, style = MaterialTheme.typography.bodyLarge)
        }
        return
    }

    key(figure, mirror) {
        val timeline = rememberSaveable(saver = StretchTimeline.Saver) { StretchTimeline() }
        var reset by remember { mutableIntStateOf(0) }
        var playing by rememberSaveable { mutableStateOf(true) }
        var selected by rememberSaveable { mutableStateOf<Int?>(null) }
        val liveStep by remember(guide, timeline) { derivedStateOf { guide.previewStep(figure, timeline.cycle) } }
        val preview = exerciseCycle == null
        val step = if (exerciseCycle != null) guide.exerciseStep(figure, exerciseCycle) else selected ?: liveStep
        val cycle = exerciseCycle ?: selected?.let { guide.stepCycle(figure, it) }
        val instruction = guide.steps[step].instruction.forDemoSide(mirror)
        Layout(modifier = modifier.fillMaxWidth(), content = {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (preview) {
                    DemoControl(if (playing) Icons.Pause else Icons.Play, if (playing) "Pause demo" else "Play demo") {
                        selected = null
                        playing = !playing
                    }
                } else Spacer(Modifier.width(48.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    if (title != null) GuideTitle(title, subtitle)
                    else Text("Drag to rotate · Pinch to zoom", color = K.Muted,
                        style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                }
                DemoControl(Icons.Reset, "Reset camera") { reset++ }
            }
            Box(Modifier.clip(RoundedCornerShape(16.dp)).background(K.Surface)) {
                LocalStretchViewer.current(StretchViewState(figure, mirror, preview && playing, reset, timeline, cycle))
            }
            Column(Modifier.fillMaxWidth()) {
                if (preview) StepTimeline(guide.steps.map { it.title }, step, fill = { guide.stepFill(step) },
                    onSelect = { selected = it; playing = false }, modifier = Modifier.padding(top = 10.dp))
                Text(instruction, color = K.Text, style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp), minLines = 3)
            }
        }) { (heading, viewer, instructions), constraints ->
            val loose = constraints.copy(minHeight = 0)
            val top = heading.measure(loose)
            val bottom = instructions.measure(loose)
            val height = availableHeight?.let { it.roundToPx() - top.height - bottom.height } ?: 260.dp.roundToPx()
            val panel = viewer.measure(Constraints.fixed(constraints.maxWidth, height.coerceAtLeast(240.dp.roundToPx())))
            layout(panel.width, top.height + panel.height + bottom.height) {
                top.placeRelative(0, 0)
                panel.placeRelative(0, top.height)
                bottom.placeRelative(0, top.height + panel.height)
            }
        }
    }
}

@Composable
private fun GuideTitle(title: String, subtitle: String?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, color = K.Text, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        if (subtitle != null) Text(subtitle, color = K.Muted, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    }
}
