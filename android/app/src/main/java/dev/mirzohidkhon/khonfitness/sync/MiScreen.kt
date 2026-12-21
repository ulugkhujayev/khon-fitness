package dev.mirzohidkhon.khonfitness.sync

import dev.mirzohidkhon.khonfitness.data.BPM_MAX
import dev.mirzohidkhon.khonfitness.data.BPM_MIN
import java.time.LocalDate
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val datePattern = Regex("""[0-9]{1,2}/[0-9]{1,2}/[0-9]{4}""")
private val dateFormat = DateTimeFormatter.ofPattern("M/d/uuuu", Locale.US).withResolverStyle(ResolverStyle.STRICT)
private val timePattern = Regex("""(?:[01][0-9]|2[0-3]):[0-5][0-9]""")
private val bpmPattern = Regex("""([0-9]{2,3})\s*BPM""")
private val days = (1..31).map { it.toString() }.toSet()
private val months = Month.entries.map { it.getDisplayName(TextStyle.SHORT, Locale.US) }
private val known = setOf("Health", "Stats", "Workout", "Heart rate", "Latest", "Week", "M", "24:00", "Daily summary",
    "History", "Today", "Day", "Month", "MON", "SUN") + months + days

internal fun miLabel(text: CharSequence?): String? {
    if (text == null || text.length !in 1..120) return null
    val value = text.toString().trim()
    return when {
        value.startsWith("Most recent heart rate:") -> "Heart tile"
        value in known || datePattern.matches(value) || timePattern.matches(value) || bpmPattern.matches(value) -> value
        else -> null
    }
}

internal data class MiTouch(val x: Int, val y: Int, val toY: Int = y) {
    val swipe get() = y != toY
}

internal data class MiLabel(
    val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int, val visible: Boolean = true,
) {
    val x get() = (left + right) / 2
    val y get() = (top + bottom) / 2
    val tap get() = MiTouch(x, y)
    val date get() = if (datePattern.matches(text)) runCatching { LocalDate.parse(text, dateFormat) }.getOrNull() else null
}

internal data class MiTip(val minute: Int, val bpm: Int)

internal data class MiSelection(val fieldCount: Int, val readings: List<MiTip>) {
    val present get() = fieldCount > 0
    val tip get() = if (fieldCount == 2) readings.singleOrNull() else null
}

internal data class MiPlot(
    val date: LocalDate, val dateTap: MiTouch, val left: Int, val right: Int, val top: Int, val bottom: Int,
) {
    val y get() = bottom - ((right - left) * 0.47).roundToInt()
    fun x(minute: Int) = left + ((right - left) * (minute / 1440.0)).roundToInt()
    fun near(minute: Int, x: Int) = abs(x(minute) - x) <= ((right - left) * 0.006).roundToInt().coerceAtLeast(1)
}

internal data class MiScreen(val window: Int, val width: Int, val height: Int, val labels: List<MiLabel>) {
    private val showing = labels.filter { it.visible && it.left >= 0 && it.right <= width && it.right > it.left &&
        it.top >= 0 && it.bottom <= height && it.bottom > it.top }.distinct()

    private fun one(text: String) = showing.singleOrNull { it.text == text }
    private fun contains(text: String) = showing.any { it.text == text }

    fun homeAction(): MiTouch? {
        if (contains("History") || contains("Latest") || one("Workout")?.y?.let { it > height * .8 } != true) return null
        val tile = one("Heart tile")
        val title = one("Heart rate")
        if (tile != null && title != null && title.y in tile.top..tile.bottom && title.x in tile.left..tile.right &&
            title.y > height * .08 && title.y < height * .88) return title.tap
        if (contains("Heart rate") || contains("Heart tile") || !contains("Health") || !contains("Stats")) return null
        return MiTouch(width * 63 / 100, height * 74 / 100, height * 18 / 100)
    }

    fun plot(): MiPlot? {
        if (contains("History") || contains("Workout")) return null
        val title = one("Heart rate") ?: return null
        val date = showing.singleOrNull { it.date != null && it.y < height * .16 } ?: return null
        val latest = one("Latest") ?: return null
        val week = one("Week") ?: return null
        val summary = one("Daily summary") ?: return null
        if (title.y >= date.y || date.y >= latest.y || latest.x >= week.x || abs(latest.y - week.y) > height / 40 ||
            abs(date.x - width / 2) > width / 6 || latest.y >= height / 4) return null
        val last = one("24:00") ?: return null
        val axes = listOf("00:00", "06:00", "12:00", "18:00", "24:00").map { clock ->
            showing.singleOrNull { it.text == clock && abs(it.y - last.y) <= height / 80 } ?: return null
        }
        val first = axes.first()
        val step = (last.x - first.x) / 4
        if (last.right - first.left !in width * 65 / 100..width * 95 / 100 ||
            axes.withIndex().any { (i, label) -> abs(label.x - first.x - step * i) > width / 45 } ||
            first.top !in height * 42 / 100..height * 80 / 100 || summary.top <= last.bottom) return null
        return MiPlot(requireNotNull(date.date), date.tap, first.left, last.right, latest.bottom, first.top)
            .takeIf { it.y > latest.bottom + width / 4 }
    }

    // Mi Fitness can report the selected labels with an inverted vertical rectangle.
    private fun selectionFields(plot: MiPlot) = labels.filter { label ->
        (label.visible || label.top > label.bottom) && label.left >= 0 && label.right <= width &&
            label.right - label.left in 1..width / 2 &&
            minOf(label.top, label.bottom) > plot.top && maxOf(label.top, label.bottom) < plot.bottom &&
            (timePattern.matches(label.text) || bpmPattern.matches(label.text))
    }.distinct()

    fun selection(plot: MiPlot): MiSelection {
        val fields = selectionFields(plot)
        val minute = fields.singleOrNull { timePattern.matches(it.text) }
            ?: return MiSelection(fields.size, emptyList())
        val index = minute.text.take(2).toInt() * 60 + minute.text.takeLast(2).toInt()
        if (abs(plot.x(index) - minute.x) > width / 7) return MiSelection(fields.size, emptyList())
        val readings = fields.mapNotNull { field ->
            val bpm = bpmPattern.matchEntire(field.text)?.groupValues?.get(1)?.toInt() ?: return@mapNotNull null
            if (bpm !in BPM_MIN..BPM_MAX || abs(minute.x - field.x) > width / 20 ||
                abs(minute.y - field.y) > height / 16) return@mapNotNull null
            MiTip(index, bpm)
        }
        return MiSelection(fields.size, readings)
    }

    fun calendarAction(day: LocalDate): MiTouch? {
        val history = one("History") ?: return null
        val monday = one("MON") ?: return null
        val sunday = one("SUN") ?: return null
        if (history.y >= monday.y || monday.x >= sunday.x || listOf("Today", "Day", "Week", "Month").any { !contains(it) }) return null
        val selected = showing.singleOrNull { it.date != null && it.y in history.bottom..monday.top }?.date ?: return null
        val visibleMonths = showing.filter { it.text in months && it.top > monday.bottom }.sortedBy { it.y }
        val month = visibleMonths.singleOrNull { it.text == months[day.monthValue - 1] }
        val expectedX = monday.x + (sunday.x - monday.x) * (day.dayOfWeek.value - 1) / 6
        if (month != null) {
            val edge = visibleMonths.firstOrNull { it.top > month.top }?.top ?: height
            val cell = showing.singleOrNull { it.text == day.dayOfMonth.toString() && it.y in month.bottom until edge &&
                abs(it.x - expectedX) < width / 15 && it.bottom <= height * 96 / 100 }
            if (cell != null) return cell.tap
        }
        val top = monday.bottom + height / 12
        val bottom = height * 85 / 100
        if (top >= bottom || visibleMonths.isEmpty()) return null
        return if (month == null && day.isBefore(selected)) MiTouch(width / 2, top, bottom)
            else MiTouch(width / 2, bottom, top)
    }
}
