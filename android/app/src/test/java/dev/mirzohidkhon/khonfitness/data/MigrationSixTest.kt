package dev.mirzohidkhon.khonfitness.data

import android.app.Application
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.lang.reflect.Modifier
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A version 5 database, made from its exported schema with rows of every kind, opens at version 8 through
 * [KhonDatabase.build]: every old row reads back equal and `band_hr` is empty, with the table and index of a fresh install.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MigrationSixTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val opened = mutableListOf<KhonDatabase>()

    @After fun close() { opened.forEach { it.close() } }

    private fun createAt5(): SQLiteDatabase {
        val schema = Json.parseToJsonElement(File("schemas/dev.mirzohidkhon.khonfitness.data.KhonDatabase/5.json").readText()).jsonObject["database"]!!.jsonObject
        val file = context.getDatabasePath("khon.db").also { it.parentFile!!.mkdirs(); it.delete() }
        val sql = SQLiteDatabase.openOrCreateDatabase(file, null)
        for (e in schema["entities"]!!.jsonArray) {
            val entity = e.jsonObject
            val table = entity["tableName"]!!.jsonPrimitive.content
            sql.execSQL(entity["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            entity["indices"]?.jsonArray?.forEach { sql.execSQL(it.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
        }
        schema["setupQueries"]!!.jsonArray.forEach { sql.execSQL(it.jsonPrimitive.content) }
        sql.version = 5
        return sql
    }

    /** One row of [table] from an entity: each Java field is a column of the same name. */
    private fun SQLiteDatabase.insertEntity(table: String, row: Any) {
        val cv = ContentValues()
        for (f in row.javaClass.declaredFields) {
            if (Modifier.isStatic(f.modifiers) || f.isSynthetic) continue
            if (table == "session_hr" && f.name in setOf("miFitness", "earlier")) continue
            f.isAccessible = true
            val k = "`${f.name}`"
            when (val v = f.get(row)) {
                null -> cv.putNull(k)
                is String -> cv.put(k, v)
                is Int -> cv.put(k, v)
                is Long -> cv.put(k, v)
                is Double -> cv.put(k, v)
                is Boolean -> cv.put(k, if (v) 1 else 0)
                else -> error(v)
            }
        }
        assertTrue(insertOrThrow(table, null, cv) >= 0)
    }

    private val t = at(18, 0)
    private val sessions = listOf(
        Session("filled", "2026-11-20", t, finishedAt = t + 40 * MIN, itemType = ItemType.CARDIO, exerciseId = "nor", exerciseName = "Norwegian 4x4",
            note = "n", effort = 8, timeSec = 2_100, avgHr = 150, timedFrom = t, timedTo = t + 35 * MIN, startedElapsed = 5_000, timerRun = 1, timerDone = 1),
        Session("waiting", "2026-11-20", t, finishedAt = t + 60 * MIN, itemType = ItemType.PROGRAM, programId = "p", programName = "Push",
            timedFrom = t, timedTo = t + 60 * MIN, linkedIds = "x,y"),
        Session("none", "2026-11-19", t - DAY_MS, finishedAt = t - DAY_MS + 30 * MIN, itemType = ItemType.CARDIO, exerciseId = "row",
            sourceId = "hc-1", timedFrom = t - DAY_MS, timedTo = t - DAY_MS + 30 * MIN),
        Session("off", "2026-11-18", t - 2 * DAY_MS, finishedAt = t - 2 * DAY_MS + 30 * MIN, itemType = ItemType.CARDIO, exerciseId = "row",
            timedFrom = t - 2 * DAY_MS, timedTo = t - 2 * DAY_MS + 29 * MIN),
        Session("open", "2026-11-20", t + 2 * 60 * MIN, itemType = ItemType.CARDIO, exerciseId = "nor"),
    )
    private val setLog = SetLog("l1", "waiting", 0, true, 1, 2, 3, "bench", "Bench Press", 6, 10, 2.5, 60.0, 8, SetStatus.DONE, checkedAt = t + 5 * MIN)
    private val rounds = (0 until 4).map { IntervalLog("r$it", "filled", it, avgHr = 160 + it, watts = 200, startedAt = t + (3 + 7 * it) * MIN, endedAt = t + (7 + 7 * it) * MIN) }
    private val hr = listOf(
        SessionHr("filled", t, t + 36 * MIN, HrState.FILLED, "0:140,5:142", 2, 2, BAND_ORIGIN, BAND_ORIGIN, t, t + 5_000, 5, 141, 142, fetchedAt = t + 41 * MIN),
        SessionHr("waiting", t, t + 60 * MIN, HrState.WAITING, "0:120", 3, 3, "mi", "mi", t, t + 2 * MIN, 60, fetchedAt = t + 61 * MIN),
        SessionHr("none", t - DAY_MS, t - DAY_MS + 30 * MIN, HrState.NONE, "", 0, 0, null, "", fetchedAt = t),
        SessionHr("off", t - 2 * DAY_MS, t - 2 * DAY_MS + 30 * MIN, HrState.OFF, fetchedAt = t),
    )

    private fun SupportSQLiteDatabase.schemaOf(): List<String> =
        query("SELECT type, name, sql FROM sqlite_master WHERE tbl_name = 'band_hr' ORDER BY type, name").use { c ->
            buildList { while (c.moveToNext()) add("${c.getString(0)} ${c.getString(1)} ${c.getString(2)}") }
        }

    private fun SupportSQLiteDatabase.pragma(sql: String): List<String> = query(sql).use { c ->
        buildList { while (c.moveToNext()) add((0 until c.columnCount).joinToString("|") { c.getString(it) ?: "null" }) }
    }

    @Test fun `C1 C26 a version 5 database opens at 8 with every row unchanged and an empty band_hr`() = runBlocking {
        createAt5().apply {
            sessions.forEach { insertEntity("sessions", it) }
            insertEntity("set_logs", setLog)
            rounds.forEach { insertEntity("interval_logs", it) }
            hr.forEach { insertEntity("session_hr", it) }
            close()
        }
        val db = KhonDatabase.build(context).also { opened += it }
        val dao = db.dao()
        assertEquals(8, db.openHelper.readableDatabase.version)
        assertEquals(sessions.sortedBy { it.id }, dao.sessionsOnce().sortedBy { it.id })
        assertEquals(listOf(setLog), dao.allSetLogsOnce())
        assertEquals(rounds, dao.intervalLogsOnce().sortedBy { it.id })
        assertEquals(hr.sortedBy { it.sessionId }, dao.sessionHrOnce().sortedBy { it.sessionId })
        assertEquals(emptyList<BandHr>(), dao.bandHrOnce())
        dao.recordBandHr("filled", t, 140)
        assertEquals(listOf(BandHr("filled", t, 140)), dao.bandHrOnce())
    }

    @Test fun `C26 a fresh install has the same band_hr table, primary key and timeMs index as a migrated one`() = runBlocking {
        createAt5().close()
        val migrated = KhonDatabase.build(context).also { opened += it }.openHelper.writableDatabase
        val fresh = Room.databaseBuilder(context, KhonDatabase::class.java, "fresh.db").build().also { opened += it }.openHelper.writableDatabase
        assertEquals(8, fresh.version)
        val schema = fresh.schemaOf()
        assertEquals(schema, migrated.schemaOf())
        assertEquals(listOf("index", "index", "table"), schema.map { it.substringBefore(" ") })
        assertTrue(schema.any { it.startsWith("index sqlite_autoindex_band_hr_1 ") })
        assertTrue(schema.any { it.startsWith("index index_band_hr_timeMs ") && it.endsWith("(`timeMs`)") })
        for (p in listOf("PRAGMA table_info(`band_hr`)", "PRAGMA index_list(`band_hr`)", "PRAGMA index_info(`index_band_hr_timeMs`)")) {
            assertEquals(p, fresh.pragma(p), migrated.pragma(p))
        }
        assertEquals(
            listOf("0|sessionId|TEXT|1|null|1", "1|timeMs|INTEGER|1|null|2", "2|bpm|INTEGER|1|null|0"),
            fresh.pragma("PRAGMA table_info(`band_hr`)"),
        )
    }
}
