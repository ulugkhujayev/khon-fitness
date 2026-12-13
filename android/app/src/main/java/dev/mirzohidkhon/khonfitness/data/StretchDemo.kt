package dev.mirzohidkhon.khonfitness.data

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

@Serializable
data class DemoStep(val title: String, val instruction: String, val pose: String)

@Serializable
data class StretchDemo(
    val name: String,
    val steps: List<DemoStep>,
    val moving: Boolean,
    val reps: List<String> = emptyList(),
) {
    fun stepFill(step: Int): Float = if (steps.size < 2) 0f else step.toFloat() / steps.lastIndex

    fun stepCycle(figure: String, step: Int): Float = when (figure) {
        "elephant" -> when (step) { 0 -> .25f; 1 -> .5f; else -> 0f }
        "catcow" -> when (step) { 0 -> .25f; 1 -> 0f; else -> .5f }
        else -> if (steps[step].pose == "hold") .5f else 0f
    }

    fun previewStep(figure: String, cycle: Float): Int {
        val step = (extension(cycle) * steps.lastIndex).roundToInt().coerceIn(steps.indices)
        return when (figure) {
            "elephant" -> when (step) { 0 -> 2; 1 -> 0; else -> 1 }
            "catcow" -> when (step) { 0 -> 1; 1 -> 0; else -> 2 }
            else -> step
        }
    }

    fun exerciseStep(figure: String, cycle: Float): Int {
        if (!moving || reps.size < 2) return steps.lastIndex
        val extended = extension(cycle) >= .5f
        if (figure == "elephant") return if (extended) 1 else 2
        val pose = reps[if (extended) 1 else 0]
        return steps.indexOfLast { it.pose == pose }.takeIf { it >= 0 } ?: steps.lastIndex
    }

    private fun extension(cycle: Float) = 1f - kotlin.math.abs(2f * cycle - 1f)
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
