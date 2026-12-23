package dev.mirzohidkhon.khonfitness.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.mirzohidkhon.khonfitness.data.*
import dev.mirzohidkhon.khonfitness.ui.theme.KhonTheme
import java.time.LocalDate
import kotlinx.coroutines.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w320dp-h720dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OlderWorkoutsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), KhonDatabase::class.java).build()
    private val dao = db.dao()
    private val day = LocalDate.of(2026, 4, 18)
    private val repo = KhonRepository(dao, clocks = FakeClocks(at(12, 0, day)), zone = { TEST_ZONE })
    private val ordinary = FakeHeart()
    private val heart = repo.heartFill(ordinary, scope)
    private fun gym(date: LocalDate, name: String) =
        Session(name, date.iso(), at(10, 0, date), at(11, 0, date), ItemType.PROGRAM, programName = name)
    private val old = gym(day.minusDays(40), "Strength")
    private val recent = gym(day, "Pull")
    private val restore by lazy { StateRestorationTester(compose) }
    private val older = FakeHeart { everyMinute(it) }
    private var access: suspend () -> HistoryAccess = { HistoryAccess.REQUESTABLE }
    private val history = object : OlderHeartSource {
        override suspend fun access() = this@OlderWorkoutsTest.access.invoke()
        override suspend fun records(range: HrRange) = older.records(range)
    }
    private val permission = setOf("android.permission.health.READ_HEALTH_DATA_HISTORY")
    private var failLaunch = false
    private val requests = mutableListOf<Int>()
    private val registry = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                assertEquals(permission, input)
                if (failLaunch) throw SecurityException()
                requests += requestCode
            }
        }
    }

    @After fun close() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED)
        scope.cancel()
        db.close()
    }

    private fun screen(vararg workouts: Session) {
        runBlocking { dao.upsertSessions(workouts.toList()) }
        restore.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registry) {
                KhonTheme {
                    Column { HeartDataActions(repo, heart, showRecovery = true, workoutOpen = false, history = history) }
                }
            }
        }
        tap("Find missing readings")
    }

    private fun waitText(text: String) = compose.waitUntil(5_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }
    private fun tap(text: String) = compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)
    private fun shot(name: String) = compose.runOnIdle { miShot(compose.activity, name) }

    @Test fun olderChoiceShowsOnlyProposedOlderTimesBeforeRequestingAccess() {
        screen(old, recent)
        waitText("2 workouts")
        waitText("Older workouts")
        shot("recovery-choice")
        tap("Older workouts")
        compose.onNodeWithText("1 workout").assertIsDisplayed()
        compose.onNodeWithText("Strength").assertIsDisplayed()
        compose.onNodeWithText("2026-03-09 · 10:00 to 11:00").assertIsDisplayed()
        compose.onNodeWithText("Pull").assertDoesNotExist()
        compose.onNodeWithText("This check reads only heart rate from Health Connect.").assertIsDisplayed()
        compose.onNodeWithText("Android also extends access to other health data you already share until you revoke it.").assertIsDisplayed()
        compose.onNodeWithText("Allow older readings").assertIsDisplayed()
        shot("recovery-allow")
        tap("Cancel")
        assertTrue(requests.isEmpty())
        noRead()
    }

    private fun selectOlder() {
        waitText("Older workouts")
        tap("Older workouts")
    }

    private fun result(grants: Set<String>, code: Int = requests.last()) {
        compose.runOnIdle { registry.activityResultRegistry.dispatchResult(code, grants) }
        compose.waitForIdle()
    }

    private fun noRead() {
        assertTrue(older.calls.isEmpty())
        assertTrue(ordinary.calls.isEmpty())
        assertNull(runBlocking { dao.sessionHr(old.id) })
    }

    @Test fun allowTapAfterAnExternalGrantShowsConfirmationWithoutPromptingOrReading() {
        screen(old, recent)
        selectOlder()
        access = { HistoryAccess.GRANTED }
        tap("Allow older readings")
        compose.waitForIdle()
        assertEquals(0, requests.size)
        compose.onNodeWithText("Use workout times").assertIsDisplayed()
        compose.onNodeWithText("1 workout").assertIsDisplayed()
        noRead()
        tap("Use workout times")
        waitText("Saved readings for 1 workout.")
        assertEquals(listOf(HrRange(old.startedAt, old.finishedAt!!)), older.calls)
        assertTrue(ordinary.calls.isEmpty())
    }

    @Test fun allowTapAfterLossOfAccessLeavesOrdinaryRecoveryAvailable() {
        screen(old)
        selectOlder()
        access = { HistoryAccess.UNAVAILABLE }
        tap("Allow older readings")
        compose.waitForIdle()
        assertEquals(0, requests.size)
        compose.onNodeWithText("No access to older readings.").assertIsDisplayed()
        compose.onNodeWithText("Allow older readings").assertIsNotEnabled()
        noRead()
        tap("Cancel")
        tap("Find missing readings")
        waitText("1 workout")
        tap("Use workout times")
        waitText("No readings found")
        assertEquals(1, ordinary.calls.size)
    }

    private fun holdAllowTap(): CompletableDeferred<HistoryAccess> {
        val delayed = CompletableDeferred<HistoryAccess>()
        var lookups = 0
        access = {
            lookups++
            withContext(NonCancellable) { delayed.await() }
        }
        compose.onNodeWithText("Allow older readings").performSemanticsAction(SemanticsActions.OnClick) { click ->
            click()
            click()
        }
        compose.waitForIdle()
        assertEquals(0, requests.size)
        assertEquals(1, lookups)
        compose.onNodeWithText("Allow older readings").assertIsNotEnabled()
        return delayed
    }

    @Test fun delayedAllowTapLaunchesOnlyOnceWhileTheSameSheetIsActive() {
        screen(old)
        selectOlder()
        val delayed = holdAllowTap()
        delayed.complete(HistoryAccess.REQUESTABLE)
        compose.waitForIdle()
        assertEquals(1, requests.size)
        noRead()
    }

    @Test fun delayedAllowTapCannotLaunchAfterDismissalOrPause() {
        screen(old)
        selectOlder()
        val dismissed = holdAllowTap()
        tap("Cancel")
        access = { HistoryAccess.REQUESTABLE }
        tap("Find missing readings")
        selectOlder()
        dismissed.complete(HistoryAccess.REQUESTABLE)
        compose.waitForIdle()
        assertEquals(0, requests.size)
        val paused = holdAllowTap()
        val scenario = compose.activityRule.scenario
        scenario.moveToState(Lifecycle.State.STARTED)
        access = { HistoryAccess.GRANTED }
        scenario.moveToState(Lifecycle.State.RESUMED)
        waitText("Use workout times")
        paused.complete(HistoryAccess.REQUESTABLE)
        compose.waitForIdle()
        assertEquals(0, requests.size)
        compose.onNodeWithText("Use workout times").assertIsDisplayed()
        noRead()
    }

    @Test fun onlySeparateConfirmationReadsTheOriginalSubsetAfterGrant() {
        screen(old, recent)
        selectOlder()
        compose.onNodeWithText("Allow older readings").performSemanticsAction(SemanticsActions.OnClick) { click ->
            click()
            click()
        }
        assertEquals(1, requests.size)
        runBlocking { dao.upsert(gym(day.minusDays(70), "Another")) }
        access = { HistoryAccess.GRANTED }
        result(permission)
        waitText("Use workout times")
        shot("recovery-approved")
        compose.onNodeWithText("1 workout").assertIsDisplayed()
        noRead()
        tap("Use workout times")
        waitText("Saved readings for 1 workout.")
        assertEquals(listOf(HrRange(old.startedAt, old.finishedAt!!)), older.calls)
        assertTrue(ordinary.calls.isEmpty())
        assertNull(runBlocking { dao.sessionHr(recent.id) })
    }

    @Test fun callbackCannotOverrideLiveDenialOrReadOnAnEmptyResult() {
        screen(old, recent)
        selectOlder()
        for (grants in listOf(permission, emptySet())) {
            tap("Allow older readings")
            result(grants)
            waitText("No access to older readings.")
            compose.onNodeWithText("Use workout times").assertDoesNotExist()
            noRead()
        }
        shot("recovery-denied")
        assertEquals(2, requests.size)
        tap("Cancel")
        tap("Find missing readings")
        waitText("2 workouts")
        tap("Use workout times")
        waitText("No readings found")
        assertEquals(2, ordinary.calls.size)
        assertTrue(older.calls.isEmpty())
    }

    @Test fun staleResultsAfterDismissalAndRotationDoNotResolveAnotherRequest() {
        screen(old)
        selectOlder()
        tap("Allow older readings")
        tap("Cancel")
        tap("Find missing readings")
        selectOlder()
        tap("Allow older readings")
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Allow older readings").assertDoesNotExist()
        tap("Find missing readings")
        selectOlder()
        tap("Allow older readings")
        assertEquals(3, requests.distinct().size)
        access = { HistoryAccess.GRANTED }
        result(permission, requests[0])
        result(permission, requests[1])
        compose.onNodeWithText("Use workout times").assertDoesNotExist()
        result(emptySet())
        waitText("Use workout times")
        tap("Cancel")
        noRead()
    }

    @Test fun resumeRechecksTheProviderEvenWhenNoResultArrives() {
        screen(old.copy(timedFrom = old.startedAt, timedTo = old.finishedAt), recent)
        selectOlder()
        tap("Allow older readings")
        val scenario = compose.activityRule.scenario
        scenario.moveToState(Lifecycle.State.STARTED)
        access = { HistoryAccess.GRANTED }
        scenario.moveToState(Lifecycle.State.RESUMED)
        waitText("Check")
        noRead()
        scenario.moveToState(Lifecycle.State.STARTED)
        access = { HistoryAccess.UNAVAILABLE }
        scenario.moveToState(Lifecycle.State.RESUMED)
        waitText("No access to older readings.")
        result(permission)
        compose.onNodeWithText("Use workout times").assertDoesNotExist()
        compose.onNodeWithText("1 workout").assertIsDisplayed()
        assertEquals(1, requests.size)
        noRead()
    }

    @Test fun aLauncherErrorLeavesCancelAndOrdinaryRecoveryAvailable() {
        failLaunch = true
        screen(old)
        selectOlder()
        tap("Allow older readings")
        waitText("Could not request access.")
        noRead()
        tap("Cancel")
        compose.onNodeWithText("Find missing readings").assertIsEnabled()
        compose.onNodeWithText("Import Mi Fitness file").assertIsEnabled()
    }

    @Test fun unavailableHistoryLeavesOnlyTheOrdinaryCheck() {
        access = { HistoryAccess.UNAVAILABLE }
        screen(old)
        waitText("1 workout")
        compose.onNodeWithText("Older workouts").assertDoesNotExist()
        tap("Use workout times")
        waitText("No readings found")
        assertEquals(1, ordinary.calls.size)
        assertTrue(requests.isEmpty())
    }

    @Test fun existingGrantNeedsOnlyTheExplicitCheckForTimedWorkouts() {
        access = { HistoryAccess.GRANTED }
        screen(old.copy(timedFrom = old.startedAt, timedTo = old.finishedAt), recent)
        selectOlder()
        compose.onNodeWithText("Allow older readings").assertDoesNotExist()
        noRead()
        tap("Check")
        waitText("Saved readings for 1 workout.")
        assertEquals(listOf(HrRange(old.startedAt, old.finishedAt!!)), older.calls)
        assertTrue(ordinary.calls.isEmpty())
        assertTrue(requests.isEmpty())
    }

    @Test fun aSlowGrantCheckCannotChangeANewPreview() {
        screen(old)
        selectOlder()
        tap("Allow older readings")
        val delayed = CompletableDeferred<HistoryAccess>()
        val started = CompletableDeferred<Unit>()
        access = {
            started.complete(Unit)
            withContext(NonCancellable) { delayed.await() }
        }
        result(permission)
        compose.waitUntil(5_000) { started.isCompleted }
        compose.onNodeWithText("Allow older readings").assertIsNotEnabled()
        tap("Cancel")
        access = { HistoryAccess.REQUESTABLE }
        tap("Find missing readings")
        selectOlder()
        delayed.complete(HistoryAccess.GRANTED)
        compose.waitForIdle()
        compose.onNodeWithText("Allow older readings").assertIsEnabled()
        assertEquals(1, requests.size)
        noRead()
    }

    @Test fun recentWorkoutsNeedNoHistoryLookup() {
        access = { fail("No history lookup expected"); HistoryAccess.GRANTED }
        screen(recent)
        waitText("1 workout")
        compose.onNodeWithText("Older workouts").assertDoesNotExist()
        tap("Cancel")
        noRead()
    }
}
