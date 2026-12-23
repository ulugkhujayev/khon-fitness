package dev.mirzohidkhon.khonfitness.ui.screens

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import dev.mirzohidkhon.khonfitness.KhonApp
import dev.mirzohidkhon.khonfitness.data.*
import dev.mirzohidkhon.khonfitness.health.HcStatus
import dev.mirzohidkhon.khonfitness.ui.AppViewModel
import dev.mirzohidkhon.khonfitness.ui.theme.K
import dev.mirzohidkhon.khonfitness.ui.theme.KhonTheme
import java.io.File
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w320dp-h720dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MiFitnessImportTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var app: KhonApp
    private lateinit var vm: AppViewModel
    private val fake = FakeHeart()
    private val sleep = FakeSleepSource()
    private val dao get() = app.db.dao()
    private val uri = Uri.parse("content://example.test/workouts.csv")
    private val action = "Import Mi Fitness file"
    private var review by mutableStateOf<String?>(null)
    private var pick: Uri? = uri
    private var launches = 0
    private val registry = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                val intent = contract.createIntent(compose.activity, input)
                assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
                assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
                assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
                assertEquals(0, intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                assertEquals("*/*", intent.type)
                launches++
                dispatchResult(requestCode, if (pick == null) Activity.RESULT_CANCELED else Activity.RESULT_OK, Intent().setData(pick))
            }
        }
    }

    private val day = LocalDate.now().minusDays(2)
    private val zone = ZoneId.systemDefault()
    private fun time(hour: Int, minute: Int, second: Int = 0) = day.atTime(hour, minute, second).atZone(zone)
    private val from = time(10, 0, 15).toInstant().toEpochMilli()
    private val to = time(10, 45).toInstant().toEpochMilli()
    private val swim = Session("s", day.iso(), from, to, ItemType.CARDIO, exerciseId = "pool", exerciseName = "Pool swim",
        timedFrom = from, timedTo = to, timeSec = 2685)
    private val gym = Session("g", day.iso(), from, to, ItemType.PROGRAM, programId = "p", programName = "Strength",
        timedFrom = from, timedTo = to)
    private val header = "sport,start,end,minute,bpm,average,maximum"
    private fun stamp(hour: Int, minute: Int) = time(hour, minute).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
    private fun csv(gymHour: Int = 10) = """
        $header
        swim,${stamp(10, 0)},${stamp(10, 45)},10:00,99,,
        swim,${stamp(10, 0)},${stamp(10, 45)},10:08,113,,
        gym,${stamp(gymHour, 0)},${stamp(gymHour, 47)},,,121,158
    """.trimIndent()

    @Before fun open() {
        app = KhonApp()
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java).apply { isAccessible = true }
            .invoke(app, ApplicationProvider.getApplicationContext<Application>())
        installNights(app, sleep, app.scope, zone)
        vm = AppViewModel(app)
    }

    @After fun close() {
        fake.release()
        compose.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED)
        vm.viewModelScope.cancel()
        app.scope.cancel()
        app.db.close()
    }

    private fun <T> io(block: suspend () -> T): T = runBlocking(Dispatchers.IO) { block() }
    private fun file(text: String) {
        shadowOf(compose.activity.contentResolver).registerInputStreamSupplier(uri) { text.byteInputStream() }
    }

    private fun screen(clock: Clock = Clock.systemDefaultZone()) {
        val fill = app.repo.heartFill(fake, app.scope)
        val access = HeartAccess({ HcStatus.NOT_INSTALLED }, { false })
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registry) {
                KhonTheme {
                    Surface(Modifier.fillMaxSize(), color = K.Bg, contentColor = K.Text) {
                        val nav = rememberNavController()
                        val id = review
                        if (id == null) HeartDataScreen(vm, nav, fill, access, clock)
                        else ReviewScreen(vm, nav, id, fill)
                    }
                }
            }
        }
        waitText("Get Health Connect")
    }

    private fun waitText(text: String) = compose.waitUntil(5_000) {
        compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }
    private fun tap(text: String) = compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)
    private fun row(name: String) = compose.onNodeWithContentDescription("$name,", substring = true)
    private fun waitRow(text: String) = compose.waitUntil(5_000) {
        compose.onAllNodesWithContentDescription(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }
    private fun absent(text: String) = compose.onNodeWithText(text, substring = true, useUnmergedTree = true).assertDoesNotExist()

    @Test fun heartDataHasNoScreenControlSetupAndWaitsForAnExplicitFileChoice() {
        screen()
        absent("Automatic sync")
        absent("Find missing readings")
        absent("Accessibility")
        assertEquals(0, launches)
        compose.onNodeWithText(action).assertIsEnabled().assertHasClickAction()
    }

    @Test fun localPickerHandlesCancellationAndBadFilesWithoutHealthConnect() {
        screen()
        waitText("No sessions in the last 30 days")
        pick = null
        tap(action)
        compose.onNodeWithText(action).assertIsEnabled()
        absent("Could not read")
        pick = Uri.parse("file:///ignored.csv")
        tap(action)
        waitText("Could not read")
        pick = uri
        file("broken")
        tap(action)
        waitText("Could not read")
        file("x".repeat(132_000))
        tap(action)
        waitText("Could not read")
        shot("invalid")
        file(csv())
        tap(action)
        waitText("Nothing to import")
        waitText("No matching session")
        absent("Importing")
        compose.onNodeWithText("Import").assertDoesNotExist()
        shot("skipped")
        assertEquals(5, launches)
        tap("Close")
        assertNull(io { dao.sessionHr("s") })
    }

    @Config(qualifiers = "w320dp-h560dp")
    @Test fun previewSeparatesSummaryFromSparseClockMinutesAcrossMidnight() {
        val offset = ZoneOffset.ofHoursMinutes(-3, -30)
        val start = day.atTime(23, 30).toInstant(offset).toEpochMilli()
        val points = listOf(MiMinute(start + 60_000, 112), MiMinute(start + 32 * 60_000, 146))
        val workout = MiWorkout("gym", start, start + 3_600_000, -210, points, average = 125, maximum = 163)
        val matched = gym.copy(date = localDate(start, zone), timedFrom = start, timedTo = workout.toMs,
            startedAt = start, finishedAt = workout.toMs)
        val matches = listOf(
            MiMatch(matched, workout, MiMatchState.READY, 0),
            MiMatch(null, workout.copy(minutes = listOf(MiMinute(start, 197))), MiMatchState.AMBIGUOUS, 0),
        )
        compose.setContent { KhonTheme { MiFitnessPreview(matches, onDismiss = {}, onImport = {}) } }
        waitText("23:30 to ${day.plusDays(1)} 00:30")
        waitText("UTC-03:30")
        waitText("23:31")
        waitText("00:02")
        waitText("112 bpm")
        waitText("146 bpm")
        waitText("Workout summary")
        waitText("125 bpm")
        waitText("163 bpm")
        absent("197 bpm")
        shot("mixed")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Cancel"))
        waitText("More than one possible match")
        absent("197 bpm")
        waitText("Export backup")
        shot("mixed-end")
    }

    private fun openMixedPreview(gymHour: Int) {
        val start = time(gymHour, 0, 15).toInstant().toEpochMilli()
        val finish = time(gymHour, 45).toInstant().toEpochMilli()
        io {
            dao.upsert(Exercise("pool", "Pool swim", Kind.CARDIO, modalityId = "swim"))
            dao.upsert(swim)
            dao.upsert(gym.copy(startedAt = start, finishedAt = finish, timedFrom = start, timedTo = finish))
            dao.upsertSessionHr(SessionHr("s", from, to, HrState.NONE, fetchedAt = to))
        }
        file(csv(gymHour))
        screen()
        waitRow(", No readings")
        tap(action)
    }

    @Test fun overlappingGymAndSwimSkipBothTheSummaryAndTheMinute() {
        openMixedPreview(gymHour = 10)
        waitText("Nothing to import")
        compose.onAllNodesWithText("Skipped · More than one possible match").assertCountEquals(2)
        absent("113 bpm")
        absent("121 bpm")
        absent("158 bpm")
        compose.onNodeWithText("Import").assertDoesNotExist()
        shot("overlapping-workouts")
        tap("Close")
        assertNull(io { dao.sessionHr(gym.id) })
        assertEquals(SessionHr("s", from, to, HrState.NONE, fetchedAt = to), io { dao.sessionHr(swim.id) })
    }

    @Test fun previewOnlyWritesOnConfirmationAndRejectsAChangedSession() {
        openMixedPreview(gymHour = 11)
        waitText("113 bpm")
        waitText("1 minute omitted")
        compose.onNodeWithText("Khon · $day · 10:00:15 to 10:45").assertExists()
        compose.onNodeWithText("Khon · $day · 11:00:15 to 11:45").assertExists()
        waitText("10:08")
        waitText("11:00 to 11:47")
        waitText("121 bpm")
        waitText("158 bpm")
        absent("99 bpm")
        shot("preview")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Cancel"))
        compose.onNodeWithText("Cancel").performClick()
        assertNull(io { dao.sessionHr("g") })
        waitRow(", No readings")
        tap(action)
        waitText("113 bpm")
        io { dao.upsert(swim.copy(timedFrom = from + 120_000)) }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Import"))
        compose.onNodeWithText("Import").performClick()
        waitText("Preview expired")
        shot("stale")
        assertNull(io { dao.sessionHr("g") })
        waitRow(", Not read")
    }

    private fun confirm() {
        openMixedPreview(gymHour = 11)
        waitText("113 bpm")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Import"))
        val submit = compose.onNodeWithText("Import").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnIdle { submit(); submit() }
        waitText("Imported")
        waitRow(", 1 reading")
        waitRow(", Mi Fitness summary")
    }

    @Config(qualifiers = "w320dp-h560dp", fontScale = 1.6f)
    @Test fun compactRecoveryShowsSavedTimesAndKeepsApprovalVisibleWithLargeText() {
        io {
            for (i in 1L..12L) {
                val date = day.minusYears(1).minusDays(i)
                val start = date.atTime(9, 15).atZone(zone).toInstant().toEpochMilli()
                dao.upsert(gym.copy(id = "g$i", date = date.iso(), startedAt = start, finishedAt = start + 2_700_000,
                    timedFrom = null, timedTo = null))
            }
        }
        screen()
        waitRow("Strength,")
        shot("recovery-large")
        compose.onAllNodesWithContentDescription("Strength,", substring = true)[0].performScrollTo()
        shot("recovery-rows")
        compose.onNodeWithText("Find missing readings").performScrollTo()
        tap("Find missing readings")
        waitText("12 workouts")
        waitText("09:15 to 10:00")
        compose.onNodeWithText("Use workout times").assertIsDisplayed()
        shot("recovery-times")
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(11)
        shot("recovery-scroll")
        tap("Cancel")
        assertTrue(fake.calls.isEmpty())
    }

    @Test fun untimedGymPreviewShowsKhonTimesBeforeApproval() {
        val workout = MiWorkout("gym", time(10, 0).toInstant().toEpochMilli(), to,
            time(10, 0).offset.totalSeconds / 60, listOf(MiMinute(time(10, 8).toInstant().toEpochMilli(), 110)))
        val match = MiMatch(gym.copy(timedFrom = null, timedTo = null), workout, MiMatchState.READY)
        compose.setContent { KhonTheme { MiFitnessPreview(listOf(match), onDismiss = {}, onImport = {}) } }
        compose.onNodeWithText("Khon · $day · 10:00:15 to 10:45").assertExists()
        compose.onNodeWithText("Use times and import").assertIsDisplayed()
        shot("recovery-file")
    }

    @Config(qualifiers = "w320dp-h560dp", fontScale = 1.6f)
    @Test fun gymImportRequiresApprovalForTheSavedTimes() {
        val start = time(10, 0, 15).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        io { dao.upsert(gym.copy(timedFrom = null, timedTo = null)) }
        file("$header\ngym,$start,${stamp(10, 45)},10:08,110,,")
        screen()
        waitRow("Strength,")
        tap(action)
        waitText("Khon · $day · 10:00:15 to 10:45")
        shot("recovery-file-large")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Cancel"))
        shot("recovery-file-actions")
        tap("Cancel")
        assertNull(io { dao.session("g") }!!.timedFrom)
        tap(action)
        waitText("110 bpm")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Use times and import"))
        tap("Use times and import")
        waitText("Imported")
        assertEquals(gym, io { dao.session("g") })
    }

    @Test fun lateFilePreviewDoesNotOpenOverWorkoutDetailsOrAfterDismissal() {
        io { dao.upsert(gym) }
        val release = CountDownLatch(1)
        shadowOf(compose.activity.contentResolver).registerInputStreamSupplier(uri) {
            check(release.await(10, TimeUnit.SECONDS))
            csv().byteInputStream()
        }
        screen()
        waitRow("Strength,")
        tap(action)
        try {
            waitText("Reading file…")
            row("Strength").performScrollTo().performClick()
            waitText("Time range")
        } finally {
            release.countDown()
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Reading file…").fetchSemanticsNodes().isEmpty() }
        absent("Import from Mi Fitness")
        compose.onNodeWithContentDescription("Close sheet").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        absent("Import from Mi Fitness")
        compose.onNodeWithText(action).assertIsEnabled()
        tap(action)
        waitText("Import from Mi Fitness")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Cancel"))
        tap("Cancel")
        assertNull(io { dao.sessionHr(gym.id) })
    }

    @Test fun approvedRecoverySurvivesOpeningAndClosingWorkoutDetails() {
        io { dao.upsert(gym.copy(timedFrom = null, timedTo = null)) }
        fake.hold()
        fake.answer = { everyMinute(it, 132) }
        screen()
        waitRow("Strength,")
        val find = "Find missing readings"
        tap(find)
        waitText("Use workout times")
        tap("Use workout times")
        compose.waitUntil(5_000) { compose.waitForIdle(); fake.reached.isCompleted }
        waitText("Checking…")
        row("Strength").performScrollTo().performClick()
        waitText("Use this time range")
        absent("Use workout times")
        shot("sheet-during-recovery")
        compose.onNodeWithContentDescription("Close sheet").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        absent("Use this time range")
        compose.onNodeWithText(find).assertIsNotEnabled()
        compose.onNodeWithText(action).assertIsNotEnabled()
        assertEquals(1, fake.active)
        shot("sheet-still-checking")
        fake.release()
        waitText("Saved readings for 1 workout")
        waitRow("average 132")
        row("Strength").performScrollTo().performClick()
        waitText("132 bpm")
        compose.onNodeWithContentDescription("Close sheet").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        absent("Checking…")
        compose.onNodeWithText("Saved readings for 1 workout.").assertIsDisplayed()
        compose.onNodeWithText(find).assertIsEnabled()
        compose.onNodeWithText(action).assertIsEnabled()
        assertEquals(listOf(HrRange(from, to)), fake.calls)
        assertEquals(gym, io { dao.session(gym.id) })
        shot("sheet-recovery-result")
    }

    @Test fun timedRecoveryShowsTheCountWithoutRequestingNewTimes() {
        io { dao.upsert(gym) }
        screen()
        waitRow("Strength,")
        tap("Find missing readings")
        waitText("1 workout")
        absent("Use workout times")
        shot("recovery-timed")
        tap("Check")
        waitText("No readings found")
        shot("recovery-empty")
    }

    @Test fun olderGymRowsRemainAfterRemovalAndHideInvalidReadings() {
        val old = day.minusDays(40)
        val start = old.atTime(9, 0).atZone(zone)
        val end = start.plusMinutes(45)
        val a = start.toInstant().toEpochMilli()
        val b = end.toInstant().toEpochMilli()
        val session = gym.copy(id = "old", programName = "Old strength", date = old.iso(),
            startedAt = a, finishedAt = b, timedFrom = a, timedTo = b)
        val summary = MiWorkout("gym", a, b, start.offset.totalSeconds / 60, average = 123, maximum = 156)
        val saved = SessionHr(session.id, a, b, HrState.NONE, fetchedAt = b, miFitness = summary)
        io {
            dao.upsert(gym)
            dao.upsert(session)
            dao.upsertSessionHr(saved)
            for (id in listOf("ordinary", "stale", "removed", "invalid", "unfinished")) {
                dao.upsert(session.copy(id = id, programName = id, finishedAt = b.takeUnless { id == "unfinished" }))
                val row = saved.copy(sessionId = id)
                dao.upsertSessionHr(when (id) {
                    "ordinary" -> row.copy(miFitness = null)
                    "stale" -> row.copy(toMs = b + 60_000)
                    "removed" -> row.copy(state = HrState.OFF)
                    "invalid" -> row.copy(miFitness = summary.copy(maximum = 90))
                    else -> row
                })
            }
        }
        screen()
        waitRow("Strength,")
        waitRow("Old strength,")
        waitRow(", Mi Fitness summary")
        assertTrue(row("Strength").fetchSemanticsNode().boundsInRoot.top < row("Old strength").fetchSemanticsNode().boundsInRoot.top)
        row("unfinished").assertDoesNotExist()
        for (name in listOf("ordinary", "stale", "removed", "invalid")) row(name).assertExists()
        compose.onAllNodesWithContentDescription("Mi Fitness summary", substring = true).assertCountEquals(1)
        shot("older-list")
        row("Old strength").performClick()
        waitText("123 bpm")
        waitText("156 bpm")
        shot("older-details")
        tap("Remove")
        waitText("Remove heart rate?")
        tap("Remove")
        row("Old strength").assertExists()
        waitText("Removed")
        absent("123 bpm")
        assertEquals(HrState.OFF, io { dao.sessionHr("old") }?.state)
        row("Strength").assertExists()
    }

    @Test fun settingsShowsSingleReadingAndSummaryThroughProviderRefresh() {
        confirm()
        shot("heart-list")
        row("Strength").performClick()
        waitText("121 bpm")
        waitText("158 bpm")
        absent("UTC")
        absent("No readings")
        shot("heart-gym")
        compose.onNodeWithContentDescription("Close sheet").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        row("Pool swim").performClick()
        waitText("113 bpm")
        waitText("10:08")
        compose.onNodeWithText("Mi Fitness").assertExists()
        absent("Daily readings")
        absent("UTC")
        compose.onNodeWithText("Mi Fitness file").assertDoesNotExist()
        absent("No usable readings")
        absent("No readings")
        absent("Average")
        shot("heart-swim")
        fake.answer = { throw kotlinx.coroutines.CancellationException() }
        tap("Read again")
        waitText("Health Connect did not answer")
        waitText("113 bpm")
        fake.answer = { everyMinute(it, 135, "provider.test") }
        tap("Read again")
        waitText("135 bpm")
        waitText("provider.test")
        waitText("113 bpm")
        waitText("10:08")
        compose.onNodeWithText("113 bpm").performScrollTo()
        shot("heart-refresh")
        tap("Remove")
        waitText("Remove heart rate?")
        tap("Remove")
        waitRow(", Removed")
        absent("113 bpm")
    }

    @Test fun reviewSeparatesManualAndMeasuredHeartRateWhenAnImportIsPresent() {
        confirm()
        val measured = io {
            dao.upsert(swim.copy(avgHr = 115))
            val row = requireNotNull(dao.sessionHr(swim.id)).copy(
                state = HrState.FILLED, origin = "provider.test", origins = "provider.test",
                avgHr = 135, maxHr = 162, rawCount = 3, sampleCount = 3, samples = "0:108,600:135,1800:162",
            )
            dao.upsertSessionHr(row)
            row
        }
        compose.runOnIdle { review = swim.id }
        waitText("113 bpm")
        waitText("avg 135")
        shot("review-manual")
        absent("provider.test")
        absent("avg 115 · max 162")
        compose.onNodeWithText("Manual average · 115 bpm").assertExists()
        compose.onNodeWithText("Measured", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("avg 135 · max 162 bpm", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Manual average 115 beats per minute").assertExists()
        compose.onNodeWithContentDescription("Measured heart rate, average 135, maximum 162 beats per minute").assertExists()
        compose.onNodeWithContentDescription("average 115, maximum 162 beats per minute").assertDoesNotExist()
        compose.onNodeWithText("Manual average").assertDoesNotExist()
        io { dao.upsertSessionHr(measured.copy(miFitness = null)) }
        waitText("avg 115 · max 162 bpm")
        waitText("Avg heart rate")
        compose.onNodeWithContentDescription("average 115, maximum 162 beats per minute").assertExists()
        absent("provider.test")
        absent("Manual average")
        shot("review-ordinary")
    }

    @Config(qualifiers = "w360dp-h800dp")
    @Test fun swimReviewPlotsSparseMinutesAndShowsTheExactSwimStatsOnce() {
        sleep.spans = listOf(nightSpan(NIGHT_TODAY, 450, zone))
        val start = NIGHT_TODAY.atTime(9, 54, 5).atZone(zone)
        val a = start.toInstant().toEpochMilli()
        val b = a + 2_240_000
        val pool = swim.copy(date = NIGHT_TODAY.iso(), startedAt = a, timedFrom = a, finishedAt = b, timedTo = b,
            timeSec = 2240, distanceM = 750, laps = 30, poolLength = 25)
        val minutes = listOf(0 to 121, 11 to 119, 21 to 121).map { (minute, bpm) ->
            MiMinute(NIGHT_TODAY.atTime(10, minute).atZone(zone).toInstant().toEpochMilli(), bpm)
        }
        val workout = MiWorkout("swim", a, b, start.offset.totalSeconds / 60, minutes)
        io {
            dao.upsert(Modality("swim", "Swim", 0))
            dao.upsert(Exercise("pool", "Pool swim", Kind.CARDIO, modalityId = "swim"))
            dao.upsert(pool)
            dao.upsertSessionHr(SessionHr(pool.id, a, b, HrState.NONE, fetchedAt = b, miFitness = workout))
        }
        fake.hold()
        screen(nightTestClock(zone))
        waitRow(", 3 readings")
        compose.runOnIdle { review = pool.id }
        waitText("4:59 /100 m")
        waitText("Night before")
        compose.waitUntil(5_000) { fake.reached.isCompleted }
        shot("swim-graph")
        val chart = compose.onNodeWithTag("mi-heart-chart")
        chart.assertIsDisplayed()
        compose.onNodeWithText("Mi Fitness").assertExists()
        absent("Mi Fitness readings")
        absent("Daily readings")
        absent("UTC")
        absent("09:54:05")
        absent("0.8 km")
        absent("Type")
        compose.onNodeWithText("0.75 km").assertExists()
        compose.onNodeWithText("37 min 20 s").assertExists()
        compose.onNodeWithText("4:59 /100 m", substring = true).assertExists()
        compose.onNodeWithTag(HEART_PICTURE_TAG).assertDoesNotExist()
        val image = compose.nodeImage(compose.activity.window.decorView, chart)
        val columns = (0 until image.width).filter { x ->
            (0 until image.height).any { y -> image.getPixel(x, y) == K.Accent.toArgb() }
        }
        assertTrue(columns.isNotEmpty())
        assertEquals(2, columns.zipWithNext().count { (a, b) -> b - a > 1 })
        chart.performTouchInput { click(center) }
        chart.assert(hasStateDescription("10:11, 119 beats per minute"))
        compose.onNodeWithText("Mi Fitness").assertIsDisplayed()
        waitText("119 bpm")
        shot("swim-selected")
        chart.performTouchInput { swipeLeft() }
        chart.assert(hasStateDescription("10:00, 121 beats per minute"))
        chart.performTouchInput { swipeRight() }
        chart.assert(hasStateDescription("10:21, 121 beats per minute"))
        chart.performTouchInput { click(centerRight) }
        compose.onNodeWithText("Heart rate").assertIsDisplayed()
        compose.runOnIdle { review = null }
        waitRow(", 3 readings")
        row("Pool swim").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("mi-heart-chart").fetchSemanticsNodes().isNotEmpty() }
        chart.assertIsDisplayed()
        absent("Time range")
        absent("UTC")
        absent("Daily readings")
        shot("swim-details")
        chart.performTouchInput { click(center) }
        compose.onNodeWithText("Mi Fitness").assertIsDisplayed()
        chart.assert(hasStateDescription("10:11, 119 beats per minute"))
    }

    @Test fun chartUsesTheRecordedClockAcrossMidnightAndResetsSelectionWhenReadingsChange() {
        val offset = ZoneOffset.ofHoursMinutes(-3, -30)
        val a = day.atTime(23, 30).toInstant(offset).toEpochMilli()
        val points = (0 until 60).filterNot { it in 20..30 }.map {
            MiMinute(a + it * 60_000L, 106 + it % 15 * 3)
        }
        var workout by mutableStateOf(MiWorkout("gym", a, a + 3_600_000, -210, points, average = 125, maximum = 163))
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                KhonTheme {
                    Surface(Modifier.padding(16.dp), color = K.Bg, contentColor = K.Text) {
                        MiFitnessDetails(workout, elevated = false)
                    }
                }
            }
        }
        val chart = compose.onNodeWithTag("mi-heart-chart")
        chart.assertContentDescriptionEquals("Mi Fitness heart rate, 49 readings from 23:30 to 00:30")
        chart.assert(hasStateDescription("00:29, 148 beats per minute"))
        waitText("125 bpm")
        waitText("163 bpm")
        shot("dense")
        val top = chart.fetchSemanticsNode().boundsInRoot.top
        chart.performSemanticsAction(SemanticsActions.SetProgress) { it(20f) }
        chart.assert(hasStateDescription("00:01, 109 beats per minute"))
        compose.onNodeWithText("Mi Fitness").assertIsDisplayed()
        compose.onNodeWithText("109 bpm").assertIsDisplayed()
        assertEquals(top, chart.fetchSemanticsNode().boundsInRoot.top, 1f)
        shot("dense-selected")
        compose.runOnIdle { workout = workout.copy(minutes = points.take(2)) }
        chart.assert(hasStateDescription("23:31, 109 beats per minute"))
        absent("00:01")
        compose.onNodeWithText("Mi Fitness").assertExists()
        shot("dense-updated")
    }

    @Test fun twoReadingsRespondToSmallAccessibilityStepsInEitherDirection() {
        val a = day.atTime(10, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val workout = MiWorkout("swim", a, a + 1_800_000, 0, listOf(MiMinute(a, 118), MiMinute(a + 600_000, 127)))
        compose.setContent { KhonTheme { MiFitnessDetails(workout, elevated = false) } }
        val chart = compose.onNodeWithTag("mi-heart-chart")
        chart.assert(hasStateDescription("10:10, 127 beats per minute"))
        chart.performSemanticsAction(SemanticsActions.SetProgress) { it(0.95f) }
        chart.assert(hasStateDescription("10:00, 118 beats per minute"))
        chart.performSemanticsAction(SemanticsActions.SetProgress) { it(0.05f) }
        chart.assert(hasStateDescription("10:10, 127 beats per minute"))
    }

    @Test fun oneMissingMinuteBreaksADenseFlatLine() {
        val a = day.atTime(10, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val minutes = (0 until 180).filterNot { it == 90 }.map { MiMinute(a + it * 60_000L, 120) }
        val workout = MiWorkout("gym", a, a + 180 * 60_000L, 0, minutes)
        compose.setContent {
            KhonTheme {
                Surface(Modifier.padding(16.dp), color = K.Bg, contentColor = K.Text) {
                    MiFitnessDetails(workout, elevated = false)
                }
            }
        }
        val chart = compose.onNodeWithTag("mi-heart-chart")
        shot("dense-gap")
        val image = compose.nodeImage(compose.activity.window.decorView, chart)
        val ink = (0 until image.width).filter { x ->
            (0 until image.height).any { y -> android.graphics.Color.red(image.getPixel(x, y)) > 180 &&
                android.graphics.Color.blue(image.getPixel(x, y)) < 90 }
        }
        assertTrue(ink.size > image.width / 2)
        assertEquals(1, ink.zipWithNext().count { (first, second) -> second - first > 1 })
    }

    @Test fun reviewShowsOnlyTheOriginalSummaryAndDoesNotChartTheSingleMinute() {
        confirm()
        compose.runOnIdle { review = "g" }
        waitText("121 bpm")
        waitText("158 bpm")
        absent("UTC")
        absent("Mi Fitness summary")
        absent("avg 121")
        compose.onNodeWithTag(HEART_PICTURE_TAG).assertDoesNotExist()
        shot("review-gym")
        fake.answer = { everyMinute(it, 135, "provider.test") }
        fake.hold()
        compose.runOnIdle { review = "s" }
        waitText("113 bpm")
        compose.waitUntil(5_000) { fake.reached.isCompleted }
        waitText("10:08")
        compose.onNodeWithText("Mi Fitness").assertExists()
        compose.onNodeWithTag("mi-heart-chart").assertDoesNotExist()
        absent("Daily readings")
        absent("UTC")
        compose.onNodeWithText("Mi Fitness file").assertDoesNotExist()
        absent("Checking heart rate")
        absent("No heart rate readings")
        absent("Avg heart rate")
        compose.onNodeWithTag(HEART_PICTURE_TAG).assertDoesNotExist()
        shot("review-swim")
        fake.release()
        waitText("avg 135")
        absent("provider.test")
        waitText("113 bpm")
        compose.onNodeWithTag(HEART_PICTURE_TAG).assertExists()
        shot("review-refresh")
    }

    private fun shot(name: String) = compose.runOnIdle { miShot(compose.activity, name) }
}

@Suppress("UNCHECKED_CAST")
internal fun miShot(activity: ComponentActivity, name: String) {
    val dir = File("build/shots-mi")
    if (!dir.isDirectory) return
    val global = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
    val views = global.javaClass.getDeclaredField("mViews").apply { isAccessible = true }.get(global) as List<View>
    val base = activity.window.decorView
    val bitmap = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    for (view in views.filter { it.isShown }) {
        val at = IntArray(2).also { view.getLocationOnScreen(it) }
        canvas.save()
        canvas.translate(at[0].toFloat(), at[1].toFloat())
        view.draw(canvas)
        canvas.restore()
    }
    File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
