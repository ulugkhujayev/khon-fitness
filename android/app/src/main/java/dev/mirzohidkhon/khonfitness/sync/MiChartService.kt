package dev.mirzohidkhon.khonfitness.sync

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Path
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.PowerManager
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import dev.mirzohidkhon.khonfitness.KhonApp
import dev.mirzohidkhon.khonfitness.band.MiFitness
import dev.mirzohidkhon.khonfitness.data.MiScan
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

class MiChartService : AccessibilityService() {
    private val sync get() = (application as KhonApp).miSync
    @Volatile private var connected = false
    @Volatile private var interruption = 0L
    private var reading = false

    private val port = object : MiPort {
        override fun screen(): MiScreen? = runCatching {
            val size = Point()
            @Suppress("DEPRECATION")
            getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.getRealSize(size)
            val root = activeRoot() ?: return null
            if (size.x <= 0 || size.y <= size.x) return null
            miScreen(root, size.x, size.y)
        }.getOrNull()

        override suspend fun gesture(expected: MiScreen, touch: MiTouch): Boolean {
            if (touch.x !in 1 until expected.width || touch.y !in 1 until expected.height ||
                touch.toY !in 1 until expected.height) return false
            val began = interruption
            val path = Path().apply {
                moveTo(touch.x.toFloat(), touch.y.toFloat())
                if (touch.swipe) lineTo(touch.x.toFloat(), touch.toY.toFloat())
            }
            val stroke = GestureDescription.StrokeDescription(path, 0, if (touch.swipe) 440L else 45L)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            return suspendCancellableCoroutine { continuation ->
                val callback = object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription) {
                        if (continuation.isActive) continuation.resume(true)
                    }
                    override fun onCancelled(gestureDescription: GestureDescription) {
                        if (continuation.isActive) continuation.resume(false)
                    }
                }
                if (!continuation.isActive) return@suspendCancellableCoroutine
                val safe = runCatching {
                    screen() == expected && clearPath(windows.map { it.miWindow() }, expected.window, touch) &&
                        interruption == began && connected && sync.state.value.enabled
                }.getOrDefault(false)
                if (!safe || !dispatchGesture(gesture, callback, null)) continuation.resume(false)
            }
        }
    }

    private val reader = object : MiChartReader {
        override val interruption get() = this@MiChartService.interruption
        override fun onMiScreen(): Boolean = runCatching { activeRoot() != null }.getOrDefault(false)

        override fun readyForScan(): Boolean {
            val frame = port.screen() ?: return false
            return frame.homeAction() != null || frame.plot() != null
        }

        override fun stop() {
            this@MiChartService.interruption++
            disableSelf()
        }

        override suspend fun read(
            scan: MiScan, open: (() -> Boolean)?, allowed: () -> Boolean, save: suspend (Map<Int, Int>) -> Int,
        ): MiResult {
            val began = interruption
            reading = true
            return try {
                MiChartRun(port).read(scan, open, { connected && interruption == began && allowed() }, save)
            } finally {
                reading = false
            }
        }
    }

    private fun activeRoot(): AccessibilityNodeInfo? {
        if (!connected || !sync.state.value.enabled || !getSystemService(PowerManager::class.java).isInteractive ||
            getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled ||
            magnificationController.scale > 1f) return null
        return rootInActiveWindow?.takeIf { it.packageName?.toString() == MiFitness.PACKAGE }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        connected = true
        sync.connect(reader)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!connected || !sync.state.value.enabled || event?.packageName?.toString() != MiFitness.PACKAGE) return
        if (!reading) sync.miVisible(reader, event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
    }

    override fun onInterrupt() {
        interruption++
    }

    private fun disconnected() {
        if (!connected) return
        connected = false
        interruption++
        sync.disconnect(reader)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnected()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnected()
        super.onDestroy()
    }
}

internal fun miScreen(root: AccessibilityNodeInfo, width: Int, height: Int): MiScreen? {
    if (root.packageName?.toString() != MiFitness.PACKAGE) return null
    val rect = Rect()
    root.getBoundsInScreen(rect)
    if (rect.left != 0 || rect.right != width || rect.top !in 0..height / 10 || rect.bottom !in height * 9 / 10..height) return null
    val labels = mutableListOf<MiLabel>()
    val pending = ArrayDeque<AccessibilityNodeInfo>()
    pending.add(root)
    var budget = 512
    while (pending.isNotEmpty()) {
        val node = pending.removeFirst()
        if (node.packageName?.toString() != MiFitness.PACKAGE || node.windowId != root.windowId ||
            node.isEditable || node.isPassword) return null
        node.getBoundsInScreen(rect)
        val label = miLabel(node.text) ?: miLabel(node.contentDescription)
        if (label != null) {
            labels += MiLabel(label, rect.left, rect.top, rect.right, rect.bottom, node.isVisibleToUser)
        }
        val count = node.childCount
        if (count !in 0..budget) return null
        budget -= count
        for (i in 0 until count) {
            val child = node.getChild(i) ?: return null
            pending.add(child)
        }
    }
    return MiScreen(root.windowId, width, height, labels.distinct())
}
