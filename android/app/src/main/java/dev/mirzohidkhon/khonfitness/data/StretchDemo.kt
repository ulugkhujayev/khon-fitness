package dev.mirzohidkhon.khonfitness.data

import kotlinx.serialization.Serializable
import kotlin.math.min

@Serializable
data class DemoStep(val title: String, val instruction: String, val cycle: Float, val cueFrom: Float)

@Serializable
data class StretchDemo(val name: String, val steps: List<DemoStep>) {
    fun stepFill(step: Int): Float = if (steps.size < 2) 0f else step.toFloat() / steps.lastIndex

    fun stepAt(cycle: Float): Int {
        val position = min(cycle, 1f - cycle)
        var selected = 0
        for (i in steps.indices) {
            val start = steps[i].cueFrom
            if (start <= position && (steps[selected].cueFrom > position || start > steps[selected].cueFrom)) selected = i
        }
        return selected
    }
}

/** A node of the step timeline: a step before the shown one, the shown one, or one after it. */
enum class StepNode { DONE, SHOWN, LATER }

/** The timeline's nodes for [count] steps with step [selected] shown. */
fun stepNodes(count: Int, selected: Int): List<StepNode> =
    List(count) { i -> when { i < selected -> StepNode.DONE; i == selected -> StepNode.SHOWN; else -> StepNode.LATER } }

fun String.forDemoSide(rightSide: Boolean): String = if (!rightSide) this else
    Regex("\\b(left|right)\\b", RegexOption.IGNORE_CASE).replace(this) { match ->
        val word = if (match.value.equals("left", ignoreCase = true)) "right" else "left"
        if (match.value.first().isUpperCase()) word.replaceFirstChar { it.uppercase() } else word
    }
