package dev.mirzohidkhon.khonfitness.sync

import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.view.accessibility.AccessibilityWindowInfo

internal data class MiWindow(val id: Int, val layer: Int, val activeApp: Boolean, val area: Region)

internal fun AccessibilityWindowInfo.miWindow(): MiWindow {
    val area = Region()
    if (Build.VERSION.SDK_INT >= 30) getRegionInScreen(area) else area.set(Rect().also(::getBoundsInScreen))
    return MiWindow(id, layer, type == AccessibilityWindowInfo.TYPE_APPLICATION && isFocused && isActive, area)
}

internal fun clearPath(windows: List<MiWindow>, expected: Int, touch: MiTouch): Boolean {
    val target = windows.singleOrNull { it.id == expected } ?: return false
    if (!target.activeApp) return false
    val path = Rect(touch.x - 1, minOf(touch.y, touch.toY) - 1, touch.x + 2, maxOf(touch.y, touch.toY) + 2)
    if (Region(path).op(target.area, Region.Op.DIFFERENCE)) return false
    return windows.none {
        it.id != expected && it.layer >= target.layer &&
            (it.area.isEmpty || Region(path).op(it.area, Region.Op.INTERSECT))
    }
}
