package dev.mirzohidkhon.khonfitness.ui.screens

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.health.connect.client.permission.HealthPermission
import dev.mirzohidkhon.khonfitness.health.HcStatus
import dev.mirzohidkhon.khonfitness.health.HealthHeartSource
import dev.mirzohidkhon.khonfitness.sync.MiSyncState
import dev.mirzohidkhon.khonfitness.sync.MiSyncStatus
import dev.mirzohidkhon.khonfitness.ui.theme.K
import dev.mirzohidkhon.khonfitness.ui.theme.KhonTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h720dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MiSyncSettingsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var state by mutableStateOf(MiSyncState(installed = true, backgroundSupported = true))
    private val changes = mutableListOf<Boolean>()
    private val launches = mutableListOf<Any>()
    private var refreshes = 0
    private var fail = false
    private var respond: () -> Unit = {}
    private val registry = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                assertTrue(state.enabled)
                if (fail) throw ActivityNotFoundException()
                if (input is Intent) {
                    launches.add(requireNotNull(input.action))
                    respond = { dispatchResult(requestCode, ActivityResult(0, null)) }
                } else {
                    launches.add(requireNotNull(input))
                    respond = { dispatchResult(requestCode, emptySet<String>()) }
                }
            }
        }
    }

    private fun screen(health: HcStatus = HcStatus.AVAILABLE) {
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registry) {
                KhonTheme {
                    Surface(Modifier.fillMaxSize(), color = K.Bg, contentColor = K.Text) {
                        Column(Modifier.padding(16.dp)) {
                            MiSyncSettings(state, health, onEnabled = {
                                changes.add(it)
                                state = state.copy(enabled = it)
                            }, onRefresh = { refreshes++ })
                        }
                    }
                }
            }
        }
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun shot(name: String) = compose.runOnIdle { miShot(compose.activity, "sync-$name") }

    @Test fun consentPrecedesSettingsAndOnlyExplicitHealthActionsRequestAccess() {
        screen()
        tap("Automatic sync")
        shot("disclosure")
        for (text in listOf(
            "saved swims", "background", "original workout times", "already allows exercise access",
            "open Mi Fitness", "Accessibility", "calendar", "taps", "screen content only from Mi Fitness",
            "window positions", "covers a tap", "this phone", "cloud settings",
        )) {
            compose.onNodeWithText(text, substring = true).assertExists()
        }
        assertTrue(launches.isEmpty())
        assertTrue(changes.isEmpty())
        val enable = compose.onNodeWithText("Turn on").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnIdle { enable(); enable() }
        compose.waitForIdle()
        assertEquals(listOf(true), changes)
        assertEquals(listOf(Settings.ACTION_ACCESSIBILITY_SETTINGS), launches)
        compose.runOnIdle { respond() }
        compose.onNodeWithText("Open Accessibility").assertIsEnabled()
        compose.onNodeWithText("Khon Fitness heart rate sync", substring = true).assertExists()
        compose.onNodeWithText("Mi Fitness needs Nearby devices", substring = true).assertExists()
        shot("disconnected")
        tap("Allow heart rate access")
        assertEquals(setOf(HealthHeartSource.HEART_READ, HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND), launches.last())
        compose.runOnIdle {
            state = state.copy(connected = true, heartGranted = true, bandConnectedAllowed = true)
            respond()
        }
        compose.onNodeWithText("Background access is off", substring = true).assertExists()
        compose.onNodeWithText("Open Accessibility").assertDoesNotExist()
        shot("partial")
        assertEquals(2, refreshes)
        assertEquals(2, launches.size)
        tap("Allow background access")
        tap("Turn off")
        compose.runOnIdle { respond() }
        compose.onNodeWithText("Off").assertExists()
        assertEquals(listOf(true, false), changes)
        assertEquals(3, launches.size)
    }

    @Test fun cancelAndCloseLeaveConsentOffEvenWithMiFitnessInstalled() {
        screen()
        tap("Automatic sync")
        tap("Cancel")
        tap("Automatic sync")
        compose.onNodeWithContentDescription("Close sheet").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Turn on").assertDoesNotExist()
        compose.onNodeWithText("Off").assertExists()
        assertTrue(changes.isEmpty())
        assertTrue(launches.isEmpty())
    }

    @Test fun foregroundOnlyWithoutMiFitnessDoesNotRequestBackgroundOrAccessibility() {
        state = MiSyncState()
        screen()
        tap("Automatic sync")
        tap("Turn on")
        compose.onNodeWithText("Install Mi Fitness to read charts.").assertExists()
        compose.onNodeWithText("No matching readings", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Open Accessibility").assertDoesNotExist()
        assertTrue(launches.isEmpty())
        tap("Allow heart rate access")
        assertEquals(listOf(setOf(HealthHeartSource.HEART_READ)), launches)
        compose.runOnIdle { respond() }
        compose.onNodeWithText("Allow heart rate access").assertIsEnabled()
        shot("missing")
    }

    @Test fun settingsFailureKeepsFallbackAndOptOutAvailableWithoutHealthConnect() {
        fail = true
        screen(HcStatus.NOT_INSTALLED)
        tap("Automatic sync")
        tap("Turn on")
        compose.onNodeWithText("Could not open Accessibility", substring = true).assertExists()
        compose.onNodeWithText("Allow heart rate access").assertDoesNotExist()
        shot("error")
        fail = false
        tap("Open Accessibility")
        assertEquals(listOf(Settings.ACTION_ACCESSIBILITY_SETTINGS), launches)
        compose.runOnIdle { respond(); state = state.copy(connected = true, status = MiSyncStatus.READING_CHART) }
        compose.onNodeWithText("Reading Mi Fitness chart…").assertExists()
        tap("Turn off")
        assertEquals(listOf(true, false), changes)
    }

    @Test fun unverifiedTimeExplainsSkippedChartsAndKeepsAccessHints() {
        state = state.copy(enabled = true, connected = true, bandConnectedAllowed = true,
            status = MiSyncStatus.UNVERIFIED_TIME)
        screen()
        compose.onNodeWithText("On · Workout time unverified · Allow heart rate access").assertIsDisplayed()
        shot("time-row")
        tap("Automatic sync")
        compose.onNodeWithText("Workout time unverified").assertIsDisplayed()
        compose.onNodeWithText("skips a chart", substring = true).assertIsDisplayed()
        compose.onNodeWithText("workout time zone", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Health Connect can still supply timestamped readings", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Allow heart rate access").assertIsEnabled()
        shot("time")
        assertTrue(launches.isEmpty())
    }

    @Test fun showsLastOutcomeAndHandlesLossOfConnection() {
        state = state.copy(enabled = true, connected = true, bandConnectedAllowed = true, heartGranted = true,
            backgroundGranted = true, scheduled = true, status = MiSyncStatus.SAVED, saved = 12, lastChecked = 1_700_000_000_000L)
        screen()
        compose.onNodeWithText("On · Saved 12 readings").assertExists()
        shot("row")
        tap("Automatic sync")
        compose.onNodeWithText("Saved 12 readings").assertExists()
        compose.onNodeWithText("Last check", substring = true).assertExists()
        shot("saved")
        compose.runOnIdle { state = state.copy(status = MiSyncStatus.UNSUPPORTED) }
        compose.onNodeWithText("Unrecognized Mi Fitness layout").assertExists()
        compose.onNodeWithText("Saved 12 readings", substring = true).assertDoesNotExist()
        shot("layout")
        compose.runOnIdle { state = state.copy(connected = false, status = MiSyncStatus.INTERRUPTED) }
        compose.onNodeWithText("Open Accessibility").assertIsEnabled()
        assertTrue(launches.isEmpty())
        tap("Turn off")
        assertEquals(listOf(false), changes)
    }

    @Config(qualifiers = "w320dp-h560dp", fontScale = 1.5f)
    @Test fun largeTextScrollsToConsentAndSetup() {
        state = state.copy(connected = true)
        screen()
        tap("Automatic sync")
        shot("large")
        compose.onNodeWithText("Cancel").performScrollTo().assertIsDisplayed()
        shot("large-consent")
        tap("Turn on")
        val stop = compose.onNodeWithText("Turn off").assertIsDisplayed()
        val before = stop.fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText("Allow heart rate access").performScrollTo().assertIsDisplayed()
        assertEquals(before, stop.fetchSemanticsNode().boundsInRoot)
        shot("large-setup")
        assertTrue(launches.isEmpty())
    }
}
