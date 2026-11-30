package dev.mirzohidkhon.khonfitness.band

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BandKeyTest {
    private val dir: File = Files.createTempDirectory("band-key").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val key = BandKey(PreferenceDataStoreFactory.create(scope = scope) { File(dir, "band_link.preferences_pb") })

    @After fun close() { scope.cancel(); dir.deleteRecursively() }

    private fun stored() = runBlocking { key.flow.first() }

    @Test fun `C12 upper case and an 0x prefix are stored lower case without the prefix`() = runBlocking {
        assertTrue(key.set(TEST_KEY.uppercase()))
        assertEquals(TEST_KEY, stored())
        assertTrue(key.set("0x$OTHER_KEY"))
        assertEquals(OTHER_KEY, stored())
        assertTrue(key.set("0X" + TEST_KEY.uppercase()))
        assertEquals(TEST_KEY, stored())
        assertArrayEquals(hexBytes(TEST_KEY), key.secret())
    }

    @Test fun `C12 31 characters or a non-hex character are refused and change nothing`() = runBlocking {
        assertTrue(key.set(TEST_KEY))
        assertFalse(key.set(TEST_KEY.dropLast(1)))
        assertFalse(key.set(TEST_KEY.dropLast(1) + "g"))
        assertFalse(key.set(""))
        assertEquals(TEST_KEY, stored())
        assertFalse(BandKey.isValid(TEST_KEY.dropLast(1)))
        assertFalse(BandKey.isValid(TEST_KEY.dropLast(1) + "z"))
        assertTrue(BandKey.isValid("0x" + TEST_KEY.uppercase()))
    }

    @Test fun `clear removes the key`() = runBlocking {
        assertTrue(key.set(TEST_KEY))
        key.clear()
        assertNull(stored())
        assertNull(key.secret())
    }
}
