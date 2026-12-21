package dev.mirzohidkhon.khonfitness.data

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MigrationSevenTest {
    @Test fun retainsHealthAndLiveRecordsOnUpgradeFromSix() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        context.deleteDatabase("khon.db")
        val schema = Json.parseToJsonElement(File("schemas/dev.mirzohidkhon.khonfitness.data.KhonDatabase/6.json").readText())
            .jsonObject.getValue("database").jsonObject
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath("khon.db").also { it.parentFile!!.mkdirs() }, null).use { db ->
            for (e in schema.getValue("entities").jsonArray) {
                val entity = e.jsonObject
                val table = entity.getValue("tableName").jsonPrimitive.content
                for (sql in listOf(e) + entity["indices"]?.jsonArray.orEmpty()) {
                    db.execSQL(sql.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.execSQL("INSERT INTO session_hr (sessionId,fromMs,toMs,state,samples,rawCount,sampleCount,origin,origins,fetchedAt)" +
                " VALUES ('past',10,900010,'waiting','0:125',1,1,'watch','watch',24)")
            db.execSQL("INSERT INTO band_hr (sessionId,timeMs,bpm) VALUES ('past',11,126)")
            db.version = 6
        }
        val upgraded = KhonDatabase.build(context)
        try {
            val sql = upgraded.openHelper.readableDatabase
            assertEquals(7, sql.version)
            sql.query("SELECT miFitness FROM session_hr").use { rows ->
                assertTrue(rows.moveToFirst())
                assertTrue(rows.isNull(0))
            }
            assertEquals(SessionHr("past", 10, 900010, HrState.WAITING, "0:125", 1, 1, "watch", "watch", fetchedAt = 24),
                upgraded.dao().sessionHr("past"))
            assertEquals(listOf(BandHr("past", 11, 126)), upgraded.dao().bandHrOnce())
        } finally {
            upgraded.close()
            context.deleteDatabase("khon.db")
        }
    }
}
