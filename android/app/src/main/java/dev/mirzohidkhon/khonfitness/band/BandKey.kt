package dev.mirzohidkhon.khonfitness.band

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File

/**
 * The band's pairing key: 32 hex characters in its own store `band_link`, outside the settings and the backup.
 * Never log it or anything derived from it.
 */
class BandKey(private val store: DataStore<Preferences>) {
    /** The stored key, lower case, or null. */
    val flow: Flow<String?> = store.data.map { normalize(it[KEY]) }.catch { emit(null) }.distinctUntilChanged()

    /** Stores [text] as the key; false, with nothing changed, when it is not 32 hex characters (an `0x` prefix is fine). */
    suspend fun set(text: String): Boolean {
        val hex = normalize(text) ?: return false
        store.edit { it[KEY] = hex }
        return true
    }

    suspend fun clear() { store.edit { it.remove(KEY) } }

    /** The key's 16 bytes, or null without a valid key. */
    suspend fun secret(): ByteArray? = flow.first()?.let(::secretOf)

    companion object {
        private val KEY = stringPreferencesKey("band_key")
        private val HEX = Regex("[0-9a-f]{32}")
        private var shared: Pair<File, BandKey>? = null

        fun isValid(text: String): Boolean = normalize(text) != null

        /** The 16 bytes of a key from [flow]. */
        fun secretOf(hex: String): ByteArray = ByteArray(16) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

        private fun normalize(text: String?): String? {
            val t = text?.trim()?.lowercase()?.removePrefix("0x") ?: return null
            return t.takeIf { HEX.matches(it) }
        }

        /** The process's one store for this app's files directory. */
        fun of(context: Context): BandKey = synchronized(this) {
            val file = context.applicationContext.preferencesDataStoreFile("band_link")
            shared?.takeIf { it.first == file }?.second ?: BandKey(
                PreferenceDataStoreFactory.create(scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) { file },
            ).also { shared = file to it }
        }
    }
}
