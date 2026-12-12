package dev.mirzohidkhon.khonfitness.ui.components

import android.view.GestureDetector
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot

internal class StretchTouch(
    private val view: View,
    private val invalidateScene: () -> Unit,
    private val scheduleFrame: () -> Unit,
    private val reset: () -> Unit,
) {
    private val width get() = view.width
    private val context get() = view.context
    private val parent get() = view.parent
    private val touchConfiguration = ViewConfiguration.get(context)
    val control = StretchOrbitControl(
        slop = touchConfiguration.scaledTouchSlop.toDouble(),
        minGlideSpeed = touchConfiguration.scaledMinimumFlingVelocity.toDouble(),
    )
    private var velocity: VelocityTracker? = null
    private var activePointer = MotionEvent.INVALID_POINTER_ID
    private var previousPinchSpan = 0.0

    private val doubleTap = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent) = true

        override fun onDoubleTap(event: MotionEvent): Boolean {
            reset()
            return true
        }
    })

    fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val span = if (event.pointerCount == 2 &&
            (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_MOVE)
        ) {
            hypot((event.getX(1) - event.getX(0)).toDouble(), (event.getY(1) - event.getY(0)).toDouble())
        } else 0.0
        if (action == MotionEvent.ACTION_MOVE && span > 0.0 && previousPinchSpan > 0.0) {
            control.zoom(span / previousPinchSpan)
            invalidateScene()
        }
        previousPinchSpan = span
        val tracker = velocity ?: VelocityTracker.obtain().also { velocity = it }
        tracker.addMovement(event)
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                activePointer = event.getPointerId(0)
                control.press(event.x, event.y)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                control.pinch()
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_UP -> if (event.pointerCount == 2) {
                val remaining = 1 - event.actionIndex
                activePointer = event.getPointerId(remaining)
                tracker.clear()
                control.remain(event.getX(remaining), event.getY(remaining))
            }
            MotionEvent.ACTION_MOVE -> if (event.pointerCount == 1) turn(event)
            MotionEvent.ACTION_UP -> {
                turn(event)
                tracker.computeCurrentVelocity(1000, touchConfiguration.scaledMaximumFlingVelocity.toFloat())
                control.release(
                    tracker.getXVelocity(activePointer),
                    tracker.getYVelocity(activePointer),
                    width,
                    event.eventTime * 1_000_000L,
                )
                endTouch()
                scheduleFrame()
            }
            MotionEvent.ACTION_CANCEL -> {
                control.cancel()
                endTouch()
            }
        }
        doubleTap.onTouchEvent(event)
        return true
    }

    private fun turn(event: MotionEvent) {
        val index = event.findPointerIndex(activePointer).takeIf { it >= 0 } ?: 0
        when (control.drag(event.getX(index), event.getY(index), width)) {
            StretchDrag.STARTED -> parent?.requestDisallowInterceptTouchEvent(true)
            StretchDrag.TURNED -> invalidateScene()
            StretchDrag.IDLE -> Unit
        }
    }

    fun endTouch() {
        velocity?.recycle()
        velocity = null
        activePointer = MotionEvent.INVALID_POINTER_ID
    }
}
