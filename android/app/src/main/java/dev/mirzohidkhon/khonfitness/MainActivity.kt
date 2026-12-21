package dev.mirzohidkhon.khonfitness

import android.app.ActivityManager
import android.app.KeyguardManager
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import dev.mirzohidkhon.khonfitness.band.MiFitness
import dev.mirzohidkhon.khonfitness.sync.MiSyncHost
import dev.mirzohidkhon.khonfitness.ui.Routes
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.mirzohidkhon.khonfitness.ui.KhonNav
import dev.mirzohidkhon.khonfitness.ui.theme.KhonTheme

class MainActivity : ComponentActivity(), MiSyncHost {
    private val sync get() = (application as KhonApp).miSync
    private var destination: String? = null
    private var lastInput = 0L

    private fun onDestination(route: String?) {
        destination = route
        if (hasWindowFocus() && safeRoute()) sync.request()
    }

    private fun safeRoute() = destination in setOf(Routes.TODAY, Routes.HISTORY, Routes.HEART_DATA, "review/{id}")

    override fun onResume() {
        super.onResume()
        sync.resumed(this)
    }

    override fun onPause() {
        sync.paused(this)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && lifecycle.currentState == Lifecycle.State.RESUMED) sync.request()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        lastInput = SystemClock.elapsedRealtime()
    }

    override fun canLaunch(): Boolean =
        safeRoute() && !startRequested.value && !windowRequested.value &&
            lifecycle.currentState == Lifecycle.State.RESUMED && hasWindowFocus() &&
            !isFinishing && !isDestroyed && !isInMultiWindowMode && !isInPictureInPictureMode &&
            SystemClock.elapsedRealtime() - lastInput >= 1_200 &&
            getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked

    override fun launchMiFitness(): Boolean {
        if (!canLaunch()) return false
        val launch = packageManager.getLaunchIntentForPackage(MiFitness.PACKAGE) ?: return false
        if (launch.component?.packageName != MiFitness.PACKAGE) return false
        return runCatching { startActivity(launch) }.isSuccess
    }

    override fun returnToKhon() {
        if (isFinishing || isDestroyed) return
        runCatching {
            getSystemService(ActivityManager::class.java).appTasks.firstOrNull {
                val info = it.taskInfo
                @Suppress("DEPRECATION")
                val id = if (android.os.Build.VERSION.SDK_INT >= 29) info.taskId else info.id
                id == taskId
            }?.moveToFront()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The manifest theme only draws the launch window (K logo on Android 9 to 11); the app runs on the plain one.
        setTheme(R.style.Theme_KhonFitness)
        // Dark-only app: keep status and nav bar icons light whatever the system theme is.
        enableEdgeToEdge(androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        if (intent?.action == dev.mirzohidkhon.khonfitness.widget.TodayWidget.ACTION_START_TODAY) startRequested.value = true
        if (intent?.action == ACTION_OPEN_WINDOW) windowRequested.value = true
        dev.mirzohidkhon.khonfitness.window.WindowScheduler.reschedule(this)
        dev.mirzohidkhon.khonfitness.timer.TimerService.restore(this)
        (getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager).cancel(dev.mirzohidkhon.khonfitness.update.UpdatedReceiver.NOTIFICATION_ID)
        setContent { KhonTheme { KhonNav(::onDestination) } }
    }

    override fun onStart() {
        super.onStart()
        (application as KhonApp).heartFill.foreground()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (intent.action == dev.mirzohidkhon.khonfitness.widget.TodayWidget.ACTION_START_TODAY) startRequested.value = true
        if (intent.action == ACTION_OPEN_WINDOW) windowRequested.value = true
    }

    companion object {
        /** Set by the widget's Start button; Today consumes it and starts the planned item. */
        val startRequested = kotlinx.coroutines.flow.MutableStateFlow(false)
        /** Set by the window widget or a reminder; Today opens the window sheet. */
        val windowRequested = kotlinx.coroutines.flow.MutableStateFlow(false)
        const val ACTION_OPEN_WINDOW = "dev.mirzohidkhon.khonfitness.OPEN_WINDOW"
    }
}
