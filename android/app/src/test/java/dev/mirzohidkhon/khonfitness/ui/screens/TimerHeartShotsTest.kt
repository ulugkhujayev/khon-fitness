package dev.mirzohidkhon.khonfitness.ui.screens

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import dev.mirzohidkhon.khonfitness.KhonApp
import dev.mirzohidkhon.khonfitness.band.HeartPoint
import dev.mirzohidkhon.khonfitness.band.LiveHeart
import dev.mirzohidkhon.khonfitness.data.Exercise
import dev.mirzohidkhon.khonfitness.data.ItemType
import dev.mirzohidkhon.khonfitness.data.Kind
import dev.mirzohidkhon.khonfitness.data.Session
import dev.mirzohidkhon.khonfitness.timer.TimerService
import dev.mirzohidkhon.khonfitness.timer.TimerState
import dev.mirzohidkhon.khonfitness.ui.AppViewModel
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
 * The interval timer at the S25 size with the data of the owner's mockup (docs/tasks/lhr05/session.js): the six frames,
 * each beside the mockup frame when `mockup/A-<frame>.png` is in the folder, and the states of the design.
 * Runs only when `app/build/shots-horizon` exists.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TimerHeartShotsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val dir = File("build/shots-horizon")
    private lateinit var app: KhonApp
    private lateinit var vm: AppViewModel

    @After fun close() { TimerService.state.value = null; if (::app.isInitialized) { vm.viewModelScope.cancel(); app.scope.cancel(); app.db.close() } }

    private fun content(name: String, state: TimerState?, heart: LiveHeart, trace: List<HeartPoint>, max: Int? = MockupSession.MAX, batteryOk: Boolean = true, miFitness: Boolean = false) {
        assumeTrue(dir.isDirectory)
        compose.setContent { KhonTheme { TimerContent(state, heart, trace, max, batteryOk, onStop = {}, onBattery = {}, onPrimary = {}, miFitnessHolds = miFitness) } }
        shot(name)
    }

    private fun frame(name: String) {
        val f = MockupSession.frames.getValue(name)
        content("frame-$name", f.state, f.heart, f.trace)
        val mock = File(dir, "mockup/A-$name.png")
        if (mock.isFile) beside(mock, File(dir, "frame-$name.png"), File(dir, "compare-$name.png"))
    }

    @Test fun work2() = frame("work2")
    @Test fun work4Late() = frame("work4-late")
    @Test fun warmupEarly() = frame("warmup-early")
    @Test fun rest3Hole() = frame("rest3-hole")
    @Test fun paused() = frame("paused")
    @Test fun noband() = frame("noband")

    private val work2 get() = MockupSession.frames.getValue("work2")

    @Test fun searching() = content("state-searching", work2.state, LiveHeart.Searching, work2.trace)
    @Test fun offWithPoints() = content("state-off-with-points", work2.state, LiveHeart.Off, work2.trace)
    @Test fun noMax() = content("state-no-max", work2.state, LiveHeart.Live(162), work2.trace, max = null)
    @Test fun waitingForStart() = content("state-waiting-for-start", MockupSession.state(0.0).copy(awaitingStart = true), LiveHeart.Off, emptyList())
    @Test fun getReady() = content("state-get-ready", MockupSession.state(0.0).copy(preparation = 2.4), LiveHeart.Searching, emptyList())
    @Test fun noState() = content("state-null", null, LiveHeart.Off, emptyList())
    @Test fun batteryMissing() = content("state-battery-missing", work2.state, LiveHeart.Live(162), work2.trace, batteryOk = false)
    @Test fun miFitnessHolds() = content("state-mi-fitness-holds", work2.state, LiveHeart.Held(158), work2.trace, miFitness = true)
    @Test fun miFitnessAndBattery() = content("state-mi-fitness-and-battery", MockupSession.state(0.0).copy(awaitingStart = true), LiveHeart.Off, emptyList(), batteryOk = false, miFitness = true)
    @Test fun tenMinutes() = content("state-10-00-no-band", MockupSession.state(0.0), LiveHeart.Off, emptyList())
    @Test @Config(fontScale = 1.3f) fun tenMinutesLargeText() = content("state-10-00-font-1.3", MockupSession.state(0.0), LiveHeart.Searching, emptyList())

    /** The real screen, fed by the service's flows, at the work2 frame. */
    @Test fun realScreen() {
        assumeTrue(dir.isDirectory)
        app = KhonApp()
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java).apply { isAccessible = true }
            .invoke(app, ApplicationProvider.getApplicationContext<Application>())
        vm = AppViewModel(app)
        runBlocking(Dispatchers.IO) {
            app.db.dao().upsert(Exercise("nor", "Norwegian 4x4", Kind.CARDIO, intervals = true, warmupSec = 600, workSec = 240, restSec = 180, rounds = 4))
            app.db.dao().upsert(Session(id = "t1", date = LocalDate.now().toString(), startedAt = System.currentTimeMillis(), itemType = ItemType.CARDIO, exerciseId = "nor"))
        }
        TimerService.state.value = work2.state!!.copy(sessionId = "t1")
        lateinit var nav: NavHostController
        compose.setContent {
            KhonTheme {
                nav = rememberNavController()
                NavHost(nav, "timer/{id}") { composable("timer/{id}") { TimerScreen(vm, nav, "t1") } }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(COUNTDOWN_TAG).fetchSemanticsNodes().isNotEmpty() }
        shot("real-screen-no-band")
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        compose.runOnIdle {
            val v = compose.activity.window.decorView
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(bmp))
            File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** The mockup frame on the left, this screen on the right, on a dark gray sheet. */
    private fun beside(left: File, right: File, out: File) {
        val a = BitmapFactory.decodeFile(left.path)
        val b = BitmapFactory.decodeFile(right.path)
        val pad = 48
        val sheet = Bitmap.createBitmap(a.width + b.width + pad * 3, maxOf(a.height, b.height) + pad * 2, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(sheet)
        c.drawColor(0xFF26201C.toInt())
        c.drawBitmap(a, pad.toFloat(), pad.toFloat(), null)
        c.drawBitmap(b, (a.width + pad * 2).toFloat(), pad.toFloat(), null)
        out.outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
