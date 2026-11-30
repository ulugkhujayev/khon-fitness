package dev.mirzohidkhon.khonfitness.ui.screens

import android.Manifest
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.mirzohidkhon.khonfitness.band.BandKey
import dev.mirzohidkhon.khonfitness.ui.components.GroupedList
import dev.mirzohidkhon.khonfitness.ui.theme.KhonTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** The "Band heart rate" row and sheet: key entry, removal, and the Bluetooth permission. The key is made up. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BandLinkSheetTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val key by lazy { BandKey(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "band_link.preferences_pb") }) }

    @After fun close() { scope.cancel() }

    private fun stored(): String? = runBlocking { key.flow.first() }
    private fun store() = runBlocking { key.set(FAKE) }
    private fun grant() = shadowOf(compose.activity.application).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
    private fun waitText(text: String) = compose.waitUntil(5_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
    private fun gone(text: String) = compose.waitUntil(5_000) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty() }

    private fun showRow(supported: Boolean = true) {
        compose.setContent { KhonTheme { GroupedList { BandLinkRow(divider = false, key = key, supported = supported) } } }
    }

    /** A sheet may still be sliding in, so a touch can miss; the click action does not. */
    private fun tap(text: String) = compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)

    private fun openSheet() { compose.onNodeWithText("Band heart rate").performClick(); waitText(BAND_NOTE) }

    @Test fun `row states`() {
        assertEquals("Off", bandRowState(keyStored = false, permitted = true).text)
        assertEquals("Needs Bluetooth permission", bandRowState(keyStored = true, permitted = false).text)
        assertEquals("On", bandRowState(keyStored = true, permitted = true).text)
        showRow()
        waitText("Off")
        store()
        waitText("Needs Bluetooth permission")
    }

    @Test fun `row is on with key and permission`() {
        grant()
        store()
        showRow()
        waitText("On")
    }

    @Test fun `save follows the key's validity`() {
        showRow()
        openSheet()
        val field = compose.onNodeWithContentDescription("Band key")
        field.performTextInput(FAKE.dropLast(1))
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText(BAND_KEY_HINT).assertExists()
        field.performTextInput(FAKE.last().toString())
        compose.onNodeWithText("Save").assertIsEnabled()
        compose.onNodeWithText(BAND_KEY_HINT).assertDoesNotExist()
        field.performTextReplacement("g" + FAKE.drop(1))
        compose.onNodeWithText("Save").assertIsNotEnabled()
        compose.onNodeWithText(BAND_KEY_HINT).assertExists()
    }

    @Test fun `save stores the key in lower case and never shows it again`() {
        showRow()
        openSheet()
        compose.onNodeWithContentDescription("Band key").performTextInput("0x" + FAKE.uppercase())
        tap("Save")
        waitText("Key saved")
        assertEquals(FAKE, stored())
        compose.onNodeWithContentDescription("Band key").assertDoesNotExist()
        for (shown in listOf(FAKE, FAKE.uppercase(), FAKE.take(8), FAKE.takeLast(8))) {
            assertTrue(shown, compose.onAllNodes(hasText(shown, substring = true, ignoreCase = true)).fetchSemanticsNodes().isEmpty())
            assertTrue(shown, compose.onAllNodes(hasContentDescription(shown, substring = true, ignoreCase = true)).fetchSemanticsNodes().isEmpty())
        }
    }

    @Test fun `remove asks first and cancel keeps the key`() {
        store()
        showRow()
        waitText("Needs Bluetooth permission")
        openSheet()
        tap("Remove key")
        waitText("Remove band key?")
        tap("Cancel")
        waitText("Key saved")
        assertNotNull(stored())
        tap("Remove key")
        waitText("Remove band key?")
        tap("Remove key")
        gone("Remove band key?")
        compose.waitUntil(5_000) { stored() == null }
        assertNull(stored())
        waitText("Off")
    }

    @Test fun `allow bluetooth shows only while the permission is missing`() {
        store()
        showRow()
        openSheet()
        waitText("Key saved")
        compose.onNodeWithText("Allow Bluetooth").assertExists()
    }

    @Test fun `allow bluetooth hides with the permission`() {
        grant()
        store()
        showRow()
        waitText("On")
        openSheet()
        waitText("Key saved")
        compose.onNodeWithText("Allow Bluetooth").assertDoesNotExist()
    }

    @Test fun `below android 12 the sheet only says so`() {
        showRow(supported = false)
        compose.onNodeWithText("Band heart rate").performClick()
        waitText("Needs Android 12 or newer.")
        compose.onNodeWithText(BAND_NOTE).assertDoesNotExist()
        compose.onNodeWithContentDescription("Band key").assertDoesNotExist()
    }

    companion object { const val FAKE = "0123456789abcdef0123456789abcdef" }
}
