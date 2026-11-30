package dev.mirzohidkhon.khonfitness.ui.screens

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.mirzohidkhon.khonfitness.ui.theme.K
import dev.mirzohidkhon.khonfitness.ui.theme.KhonTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The "Band heart rate" sheet at the S25 size, with no key typed. Runs only when `app/build/shots-heart` exists. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BandLinkShotsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val dir = File("build/shots-heart")

    private fun sheet(name: String, keyStored: Boolean, permitted: Boolean, wait: String) {
        assumeTrue(dir.isDirectory)
        compose.setContent {
            KhonTheme {
                Box(Modifier.fillMaxSize().background(K.Bg))
                BandLinkSheet(keyStored, permitted, supported = true, onDismiss = {}, onSave = {}, onRemove = {}, onAllow = {})
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(wait)).fetchSemanticsNodes().isNotEmpty() }
        shot(name)
    }

    @Test fun noKey() = sheet("sheet-no-key", keyStored = false, permitted = false, wait = "Save")
    @Test fun keySavedNoPermission() = sheet("sheet-key-saved-allow-bluetooth", keyStored = true, permitted = false, wait = "Allow Bluetooth")

    /** A sheet is a window of its own, so the decor view alone leaves it out of the picture. */
    @Suppress("UNCHECKED_CAST")
    private fun shot(name: String) {
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.runOnIdle {
            val global = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
            val views = (global.javaClass.getDeclaredField("mViews").apply { isAccessible = true }.get(global) as List<View>).filter { it.isShown }
            val base = compose.activity.window.decorView
            val bmp = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            for (v in views) {
                val at = IntArray(2).also { v.getLocationOnScreen(it) }
                canvas.save(); canvas.translate(at[0].toFloat(), at[1].toFloat()); v.draw(canvas); canvas.restore()
            }
            File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
