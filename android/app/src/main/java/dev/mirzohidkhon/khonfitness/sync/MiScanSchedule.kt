package dev.mirzohidkhon.khonfitness.sync

import android.content.SharedPreferences
import dev.mirzohidkhon.khonfitness.data.DAY_MS
import dev.mirzohidkhon.khonfitness.data.MiScan
import dev.mirzohidkhon.khonfitness.data.spanMs
import java.security.MessageDigest

internal class MiScanSchedule(private val prefs: SharedPreferences) {
    private fun key(scan: MiScan): String {
        val value = with(scan) { "${session.id}|${session.timedFrom}|${session.timedTo}|$day|$zone" }
        val hash = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return "attempt." + android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP)
    }

    fun due(scans: List<MiScan>, now: Long): List<MiScan> {
        val byKey = scans.associateBy(::key)
        val stale = prefs.all.keys.filter { it.startsWith("attempt.") && it !in byKey }
        if (stale.isNotEmpty()) prefs.edit().apply { stale.forEach { remove(it) } }.apply()
        return byKey.mapNotNull { (key, scan) ->
            val due = prefs.getLong(key, 0)
            when {
                due == Long.MAX_VALUE -> if (hasReadings(scan)) null else scan to 0L
                spanMs(now, due) in 1..DAY_MS -> null
                else -> scan to due
            }
        }.sortedWith(compareBy({ it.second }, { hasReadings(it.first) })).map { it.first }
    }

    private fun hasReadings(scan: MiScan): Boolean {
        val start = scan.day.atStartOfDay(scan.zone).toInstant().toEpochMilli()
        return scan.source.minutes.any { it.timeMs in start until start + DAY_MS }
    }

    fun attempted(scan: MiScan, now: Long, status: MiSyncStatus = MiSyncStatus.CHECKING) {
        val age = spanMs(scan.source.toMs, now)
        val due = when {
            status == MiSyncStatus.UNSUPPORTED -> now + DAY_MS
            status != MiSyncStatus.SAVED && status != MiSyncStatus.NO_READINGS -> now + 5 * 60_000L
            age >= DAY_MS && (status == MiSyncStatus.SAVED || hasReadings(scan)) -> Long.MAX_VALUE
            age < 2 * 60 * 60_000L -> now + 30 * 60_000L
            age < DAY_MS -> now + 6 * 60 * 60_000L
            else -> now + DAY_MS
        }
        prefs.edit().putLong(key(scan), due).apply()
    }
}
