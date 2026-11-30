package dev.mirzohidkhon.khonfitness.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mirzohidkhon.khonfitness.band.HeartPoint
import dev.mirzohidkhon.khonfitness.band.HeartZones
import dev.mirzohidkhon.khonfitness.band.TracePiece
import dev.mirzohidkhon.khonfitness.band.indexAt
import dev.mirzohidkhon.khonfitness.band.tracePieces
import dev.mirzohidkhon.khonfitness.band.traceSections
import dev.mirzohidkhon.khonfitness.timer.Phase
import dev.mirzohidkhon.khonfitness.timer.PhaseKind
import dev.mirzohidkhon.khonfitness.ui.theme.K
import dev.mirzohidkhon.khonfitness.ui.theme.PlexBold

const val HEART_GRAPH = "Heart rate graph"
const val SECTION_GAP_DP = 3f
/** A section narrower than this shows no round number. */
const val ROUND_NUMBER_MIN_DP = 14f

/** Where the run's sections sit across [width]: each as wide as its seconds, [gap] between two, the sum the full width. */
class SectionLayout(val seconds: List<Int>, val width: Float, val gap: Float) {
    private val sections = traceSections(seconds)
    private val total = seconds.sum().coerceAtLeast(1)
    private val usable = width - gap * (seconds.size - 1).coerceAtLeast(0)

    val count get() = seconds.size
    fun left(i: Int): Float = i * gap + usable * sections[i].start / total
    fun width(i: Int): Float = usable * seconds[i] / total

    /** The x of [atSec] of run time; a time on an edge is drawn at the start of the next section. */
    fun x(atSec: Float): Float {
        if (sections.isEmpty()) return 0f
        val t = atSec.coerceIn(0f, total - 0.001f)
        return sections.indexAt(t) * gap + usable * t / total
    }
}

fun SectionLayout.showsNumber(i: Int): Boolean = width(i) >= ROUND_NUMBER_MIN_DP

/** IBM Plex Sans's baseline in a box one em tall, as a browser places it with line-height 1 (ascent 1.025, descent 0.275). */
const val PLEX_BASELINE = 0.875f

/** A one-line text in a box [height] tall with its first baseline at [baseline] from the top; the glyphs may draw outside. */
fun Modifier.baselineAt(baseline: Dp, height: Dp): Modifier = layout { m, c ->
    val p = m.measure(c.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    val base = p[FirstBaseline].takeIf { it != AlignmentLine.Unspecified } ?: 0
    layout(p.width, height.roundToPx()) { p.place(0, baseline.roundToPx() - base) }
}

/** The ink of a zone; null (no max heart rate known) draws in the timer's ink. */
fun zoneColor(zone: Int?): Color = when (zone) {
    0 -> K.Zone0
    1 -> K.Zone1
    2 -> K.Zone2
    3 -> K.Zone3
    4 -> K.Zone4
    else -> K.TimerInk
}

/** The newest point's mark: a filled dot on a live value, a hollow one at "now" on a held value, or none. */
enum class HeadMark { FILLED, HOLLOW, NONE }

private val WorkTint = Color(0xFFFF8C1A).copy(alpha = 0.10f)
private val OtherTint = Color.White.copy(alpha = 0.035f)
private val Hatch = Color(0xFFFFE14D).copy(alpha = 0.22f)

/**
 * The run as a heart rate graph: the current section's marker, one column per section with the curve split by
 * section and zone, and the round numbers under the work sections. [noBand] draws the time passed in each section
 * instead of a curve. [dim] is a paused or not yet started run.
 */
@Composable
fun HeartChart(
    phases: List<Phase>,
    index: Int,
    now: Float,
    trace: List<HeartPoint>,
    maxHr: Int?,
    head: HeadMark,
    dim: Boolean,
    noBand: Boolean,
    modifier: Modifier = Modifier,
) {
    val max = maxHr?.takeIf { it > 0 }
    val seconds = remember(phases) { phases.map { it.seconds } }
    val kinds = remember(phases) { phases.map { it.kind } }
    val pieces = remember(trace, seconds, max) { tracePieces(trace, traceSections(seconds), max) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val widthDp = maxWidth.value
        val layoutDp = remember(seconds, widthDp) { SectionLayout(seconds, widthDp, SECTION_GAP_DP) }
        Column(Modifier.fillMaxSize()) {
            Marker(layoutDp, index)
            Spacer(Modifier.height(7.dp))
            Box(Modifier.fillMaxWidth().weight(1f).clearAndSetSemantics { contentDescription = HEART_GRAPH }) {
                Columns(seconds, kinds, goal = max != null && !noBand, max)
                if (noBand) Passed(seconds, kinds, index, now)
                else Curve(seconds, pieces, max, dim)
                Now(seconds, now, trace.lastOrNull(), max, head, dim)
            }
            RoundNumbers(layoutDp, phases, index)
        }
    }
}

@Composable
private fun Marker(layout: SectionLayout, index: Int) {
    Box(Modifier.fillMaxWidth().height(5.dp)) {
        if (index in 0 until layout.count) Canvas(Modifier.offset(layout.left(index).dp).width(layout.width(index).dp).height(5.dp)) {
            drawRoundRect(K.TimerInk, cornerRadius = CornerRadius(2.5.dp.toPx()))
        }
    }
}

private class Chart(val layout: SectionLayout, val size: Size, val max: Int?) {
    private val lo = max?.let { it * HeartZones.RANGE_LOW } ?: HeartZones.PLAIN_LOW
    private val hi = max?.let { it * HeartZones.RANGE_HIGH } ?: HeartZones.PLAIN_HIGH
    fun x(t: Float) = layout.x(t)
    fun y(bpm: Double): Float = size.height - ((bpm.coerceIn(lo, hi) - lo) / (hi - lo) * size.height).toFloat()
}

private fun androidx.compose.ui.unit.Density.chart(size: Size, seconds: List<Int>, max: Int?) = Chart(SectionLayout(seconds, size.width, SECTION_GAP_DP.dp.toPx()), size, max)

private fun DrawScope.fade() = drawRect(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.72f)))

@Composable
private fun Columns(seconds: List<Int>, kinds: List<PhaseKind>, goal: Boolean, max: Int?) {
    Canvas(Modifier.fillMaxSize()) {
        val c = chart(size, seconds, max)
        val stripe = 2.dp.toPx()
        val step = 6.dp.toPx() * 1.4142135f
        for (i in seconds.indices) {
            val left = c.layout.left(i)
            val w = c.layout.width(i)
            val work = kinds[i] == PhaseKind.WORK
            drawRect(if (work) WorkTint else OtherTint, Offset(left, 0f), Size(w, size.height))
            if (work && goal && max != null) {
                val top = c.y(max * HeartZones.GOAL_HIGH)
                val bottom = c.y(max * HeartZones.GOAL_LOW)
                val h = bottom - top
                clipRect(left, top, left + w, bottom) {
                    var x = left - h
                    while (x < left + w) {
                        drawLine(Hatch, Offset(x, bottom), Offset(x + h, top), strokeWidth = stripe)
                        x += step
                    }
                }
            }
        }
    }
}

@Composable
private fun Passed(seconds: List<Int>, kinds: List<PhaseKind>, index: Int, now: Float) {
    Canvas(Modifier.fillMaxSize()) {
        val c = chart(size, seconds, null)
        var start = 0
        for (i in seconds.indices) {
            val end = start + seconds[i]
            if (start < now) {
                val x0 = c.layout.left(i)
                val w = c.x(minOf(end.toFloat(), now) - 0.001f) - x0
                val a = when { i == index -> 0.92f; kinds[i] == PhaseKind.WORK -> 0.42f; else -> 0.16f }
                drawRect(K.TimerInk.copy(alpha = a), Offset(x0, 0f), Size(w, size.height))
            }
            start = end
        }
        fade()
    }
}

@Composable
private fun Curve(seconds: List<Int>, pieces: List<TracePiece>, max: Int?, dim: Boolean) {
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = if (dim) 0.32f else 1f }.drawWithCache {
            val c = chart(size, seconds, max)
            val extra = 0.7.dp.toPx()
            val line = Stroke(2.4.dp.toPx(), join = StrokeJoin.Round)
            val bridge = Stroke(2.4.dp.toPx(), join = StrokeJoin.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx())))
            val drawn = pieces.map { p ->
                val first = p.points.first()
                val last = p.points.last()
                val top = Path().apply {
                    moveTo(c.x(first.atSec), c.y(first.bpm.toDouble()))
                    for (pt in p.points.drop(1)) lineTo(c.x(pt.atSec), c.y(pt.bpm.toDouble()))
                }
                val xe = c.x(last.atSec) + extra
                val area = Path().apply {
                    moveTo(c.x(first.atSec), size.height)
                    for (pt in p.points) lineTo(c.x(pt.atSec), c.y(pt.bpm.toDouble()))
                    lineTo(xe, c.y(last.bpm.toDouble()))
                    lineTo(xe, size.height)
                    close()
                }
                Triple(zoneColor(p.zone), p.bridge, area to top)
            }
            onDrawBehind {
                for ((color, isBridge, paths) in drawn) {
                    drawPath(paths.first, color)
                    drawPath(paths.second, color, alpha = if (isBridge) 0.7f else 1f, style = if (isBridge) bridge else line)
                }
                fade()
            }
        },
    )
}

@Composable
private fun Now(seconds: List<Int>, now: Float, last: HeartPoint?, max: Int?, head: HeadMark, dim: Boolean) {
    Canvas(Modifier.fillMaxSize()) {
        val c = chart(size, seconds, max)
        val nx = c.x(now)
        drawLine(
            K.TimerInk, Offset(nx, 0f), Offset(nx, size.height), strokeWidth = 1.5.dp.toPx(), alpha = if (dim) 0.5f else 0.85f,
            pathEffect = if (dim) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())) else null,
        )
        if (last == null) return@Canvas
        val hy = c.y(last.bpm.toDouble())
        when (head) {
            HeadMark.FILLED -> {
                val hx = c.x(last.atSec)
                drawCircle(Color.Black, 8.5.dp.toPx(), Offset(hx, hy))
                drawCircle(K.TimerInk, 5.5.dp.toPx(), Offset(hx, hy))
            }
            HeadMark.HOLLOW -> {
                drawLine(
                    K.TimerInk, Offset(c.x(last.atSec), hy), Offset(nx, hy), strokeWidth = 2.dp.toPx(), alpha = 0.7f, cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 4.dp.toPx())),
                )
                drawCircle(Color.Black, 7.dp.toPx(), Offset(nx, hy))
                drawCircle(K.TimerInk, 6.dp.toPx(), Offset(nx, hy), style = Stroke(2.dp.toPx()))
            }
            HeadMark.NONE -> Unit
        }
    }
}

@Composable
private fun RoundNumbers(layout: SectionLayout, phases: List<Phase>, index: Int) {
    Box(Modifier.fillMaxWidth().height(32.dp).clearAndSetSemantics {}) {
        phases.forEachIndexed { i, p ->
            if (p.kind != PhaseKind.WORK || !layout.showsNumber(i)) return@forEachIndexed
            Box(Modifier.offset(layout.left(i).dp).width(layout.width(i).dp), contentAlignment = Alignment.TopCenter) {
                Text(
                    p.round.toString(), color = if (i == index) K.TimerInk else K.TimerInk.copy(alpha = 0.5f), maxLines = 1, softWrap = false,
                    style = TextStyle(fontFamily = PlexBold, fontWeight = FontWeight.Bold, fontSize = 17.sp, textAlign = TextAlign.Center, fontFeatureSettings = "tnum"),
                    modifier = Modifier.baselineAt(26.dp, 32.dp),
                )
            }
        }
    }
}
