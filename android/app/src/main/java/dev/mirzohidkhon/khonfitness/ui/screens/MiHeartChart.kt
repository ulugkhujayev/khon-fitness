package dev.mirzohidkhon.khonfitness.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mirzohidkhon.khonfitness.data.HrSample
import dev.mirzohidkhon.khonfitness.data.MiWorkout
import dev.mirzohidkhon.khonfitness.ui.components.axisWidth
import dev.mirzohidkhon.khonfitness.ui.components.drawnLabels
import dev.mirzohidkhon.khonfitness.ui.theme.Inter
import dev.mirzohidkhon.khonfitness.ui.theme.K
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun MiHeartChart(workout: MiWorkout, offset: ZoneOffset, selected: Int?, onSelect: (Int?) -> Unit) {
    val minutes = workout.minutes
    if (minutes.size < 2) return
    val samples = remember(workout) {
        minutes.map { HrSample(((it.timeMs - workout.fromMs) / 1000).toInt(), it.bpm) }
    }
    val axis = remember(samples) { bpmAxis(samples) } ?: return
    val measurer = rememberTextMeasurer()
    val tick = TextStyle(fontFamily = Inter, color = K.Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = TABULAR)
    val labels = axis.lines.map { measurer.measure(it.toString(), tick) }
    val start = clockTime(workout.fromMs, offset)
    val end = clockTime(workout.toMs, offset)
    val density = LocalDensity.current
    val left = axisWidth(labels.map { it.size.width.toFloat() }, with(density) { 8.dp.toPx() })
    val right = with(density) { 8.dp.toPx() }
    val duration = (workout.toMs - workout.fromMs) / 1000f
    fun nearest(x: Float, width: Int): Int {
        val fraction = ((x - left) / (width - left - right).coerceAtLeast(1f)).coerceIn(0f, 1f)
        return samples.indices.minBy { abs(samples[it].offsetSec - duration * fraction) }
    }
    val selection by rememberUpdatedState(selected)
    val select by rememberUpdatedState(onSelect)
    val current = selected ?: minutes.lastIndex
    val reading = minutes[current]
    Canvas(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(190.dp).testTag("mi-heart-chart")
            .semantics {
                contentDescription = "Mi Fitness heart rate, ${minutes.size} readings from $start to $end"
                stateDescription = "${clockTime(reading.timeMs, offset)}, ${reading.bpm} beats per minute"
                progressBarRangeInfo = ProgressBarRangeInfo(current.toFloat(), 0f..minutes.lastIndex.toFloat(), minutes.size - 2)
                setProgress { target ->
                    if (!target.isFinite()) return@setProgress false
                    val index = when {
                        target < current -> minOf(current - 1, target.roundToInt())
                        target > current -> maxOf(current + 1, target.roundToInt())
                        else -> current
                    }.coerceIn(minutes.indices)
                    if (index == selected) return@setProgress false
                    onSelect(index)
                    true
                }
            }
            .pointerInput(workout, left, right) {
                detectTapGestures { tap -> select(nearest(tap.x, size.width).takeUnless { it == selection }) }
            }
            .pointerInput(workout, left, right) {
                detectHorizontalDragGestures { change, _ -> select(nearest(change.position.x, size.width)) }
            },
    ) {
        val first = measurer.measure(start, tick)
        val last = measurer.measure(end, tick)
        val top = first.size.height + 12.dp.toPx()
        val bottom = size.height - first.size.height - 12.dp.toPx()
        val width = size.width - left - right
        if (width <= 0 || bottom <= top) return@Canvas
        fun y(value: Int) = bottom - (value - axis.low) * (bottom - top) / (axis.high - axis.low)
        val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
        axis.lines.forEachIndexed { i, bpm ->
            val h = y(bpm)
            val label = labels[i]
            drawLine(K.Divider, Offset(left, h), Offset(left + width, h), 1.dp.toPx(), pathEffect = dash)
            drawText(label, topLeft = Offset(left - 8.dp.toPx() - label.size.width, h - label.size.height / 2f))
        }
        val points = samples.map { Offset(left + it.offsetSec * width / duration, y(it.bpm)) }
        val time = selected?.let { measurer.measure(clockTime(reading.timeMs, offset), tick.copy(color = K.Accent)) }
        val clockLeft = time?.let { (points[current].x - it.size.width / 2f).coerceIn(0f, (size.width - it.size.width).coerceAtLeast(0f)) }
        val clockY = size.height - first.size.height
        if (time != null && clockLeft != null) drawText(time, topLeft = Offset(clockLeft, clockY))
        if (clockLeft == null || left + first.size.width + right <= clockLeft) drawText(first, topLeft = Offset(left, clockY))
        val endX = left + width - last.size.width
        if (time == null || clockLeft == null || clockLeft + time.size.width + right <= endX) {
            drawText(last, topLeft = Offset(endX, clockY))
        }

        fun joined(i: Int) = i in 1..samples.lastIndex && samples[i].offsetSec - samples[i - 1].offsetSec == 60
        val path = Path()
        points.forEachIndexed { i, p ->
            if (joined(i)) path.lineTo(p.x, p.y) else path.moveTo(p.x, p.y)
        }
        drawPath(path, K.Accent, style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round))
        points.forEachIndexed { i, p ->
            val isolated = !joined(i) && !joined(i + 1)
            val before = if (i == 0) width else p.x - points[i - 1].x
            val after = if (i == points.lastIndex) width else points[i + 1].x - p.x
            val radius = minOf((if (isolated) 4.dp else 2.dp).toPx(), minOf(before, after) / 3)
            if (i == selected || isolated) {
                val stem = Brush.verticalGradient(listOf(K.Accent.copy(alpha = 0.6f), K.AccentSoft), p.y, bottom + 1f)
                drawLine(stem, p, Offset(p.x, bottom), if (i == selected) 2.dp.toPx() else minOf(radius, 2.dp.toPx()), StrokeCap.Round)
            }
            drawCircle(K.Accent, radius, p)
        }
        if (selected != null) {
            drawCircle(K.AccentSoft, 10.dp.toPx(), points[selected])
            drawCircle(K.Accent, 5.dp.toPx(), points[selected])
            return@Canvas
        }
        val peak = minutes.indices.maxBy { minutes[it].bpm }
        val values = minutes.indices.filter { minutes.size <= 7 || it == current || it == peak }.associateWith {
            val value = minutes[it].bpm.toString() + if (it == current) " bpm" else ""
            val style = if (it == current) tick.copy(color = K.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold) else tick
            measurer.measure(value, style)
        }
        val boxes = values.mapValues { (i, label) ->
            val w = label.size.width.toFloat()
            val x = (points[i].x - w / 2).coerceIn(left, (size.width - w).coerceAtLeast(left))
            val base = points[i].y - 8.dp.toPx()
            Rect(x, base - label.size.height, x + w, base)
        }
        val drawn = drawnLabels(boxes, current, peak, 4.dp.toPx())
        for (i in drawn) {
            val box = boxes.getValue(i)
            val padded = box.inflate(4.dp.toPx())
            if (points.none { padded.contains(it) }) drawText(values.getValue(i), topLeft = box.topLeft)
        }
    }
}
