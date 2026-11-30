package dev.mirzohidkhon.khonfitness.ui.screens

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import dev.mirzohidkhon.khonfitness.KhonApp
import dev.mirzohidkhon.khonfitness.band.LiveHeart
import dev.mirzohidkhon.khonfitness.data.Exercise
import dev.mirzohidkhon.khonfitness.data.ItemType
import dev.mirzohidkhon.khonfitness.data.Kind
import dev.mirzohidkhon.khonfitness.data.Session
import dev.mirzohidkhon.khonfitness.timer.TimerService
import dev.mirzohidkhon.khonfitness.timer.TimerState
import dev.mirzohidkhon.khonfitness.timer.buildPhases
import dev.mirzohidkhon.khonfitness.ui.AppViewModel
import dev.mirzohidkhon.khonfitness.ui.Routes
import dev.mirzohidkhon.khonfitness.ui.theme.KhonTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/**
 * The interval timer at the S25 size: the real screen with no band (to compare with the screen before the heart line),
 * and its content with a heart rate. Runs only when `app/build/shots-heart` exists.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TimerHeartShotsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val dir = File("build/shots-heart")
    private lateinit var app: KhonApp
    private lateinit var vm: AppViewModel

    @After fun close() { TimerService.state.value = null; if (::app.isInitialized) { vm.viewModelScope.cancel(); app.scope.cancel(); app.db.close() } }

    @Test fun offInWork() {
        assumeTrue(dir.isDirectory)
        app = KhonApp()
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java).apply { isAccessible = true }
            .invoke(app, ApplicationProvider.getApplicationContext<Application>())
        vm = AppViewModel(app)
        runBlocking(Dispatchers.IO) {
            app.db.dao().upsert(Exercise("hiit", "Bike intervals", Kind.CARDIO, intervals = true, workSec = 240, restSec = 180, rounds = 4))
            app.db.dao().upsert(Session(id = "t1", date = LocalDate.now().toString(), startedAt = System.currentTimeMillis(), itemType = ItemType.CARDIO, exerciseId = "hiit"))
        }
        TimerService.state.value = TimerState("t1", "Bike intervals", buildPhases(0, 240, 180, 4), index = 2, remaining = 152.0, elapsed = 508.0)
        lateinit var nav: NavHostController
        compose.setContent {
            KhonTheme {
                nav = rememberNavController()
                NavHost(nav, "timer/{id}") { composable("timer/{id}") { TimerScreen(vm, nav, "t1") } }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Round 2 of 4").fetchSemanticsNodes().isNotEmpty() }
        shot("timer-off")
    }

    private val work = TimerState("t1", "Bike intervals", buildPhases(0, 240, 180, 4), index = 2, remaining = 152.0, elapsed = 508.0)

    private fun content(name: String, heart: LiveHeart, max: Int?) {
        assumeTrue(dir.isDirectory)
        compose.setContent { KhonTheme { TimerContent(work, null, heart, max, batteryOk = false, onStop = {}, onBattery = {}, onPrimary = {}) } }
        shot(name)
    }

    @Test fun live() = content("timer-live-142-of-181", LiveHeart.Live(142), 181)
    @Test fun held() = content("timer-held-142-of-181", LiveHeart.Held(142), 181)
    @Test @Config(fontScale = 1.3f) fun largeText() = content("timer-live-188-of-190-font-1.3", LiveHeart.Live(188), 190)

    private fun shot(name: String) {
        compose.waitForIdle()
        compose.runOnIdle {
            val v = compose.activity.window.decorView
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(bmp))
            File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
