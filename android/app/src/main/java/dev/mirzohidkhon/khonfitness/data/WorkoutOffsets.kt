package dev.mirzohidkhon.khonfitness.data

import android.content.SharedPreferences
import java.time.ZoneOffset

/** Local clock evidence for the wall times shown on the daily chart. */
class WorkoutOffsets(private val prefs: SharedPreferences) {
    private fun stamp(session: Session) = "${session.startedAt}:${session.itemType}:"

    internal fun minutes(session: Session): Int? {
        val value = prefs.getString(session.id, null) ?: return null
        val stamp = stamp(session)
        if (!value.startsWith(stamp)) return null
        return value.substring(stamp.length).toIntOrNull()?.takeIf { it in -1080..1080 }
    }

    internal fun remember(session: Session, offset: ZoneOffset?) {
        if (offset == null || offset.totalSeconds % 60 != 0) return
        prefs.edit().putString(session.id, stamp(session) + offset.totalSeconds / 60).apply()
    }

    internal fun remove(id: String) = prefs.edit().remove(id).apply()

    internal fun retain(sessions: List<Session>) {
        val keep = sessions.filter { minutes(it) != null }.mapTo(mutableSetOf()) { it.id }
        val edit = prefs.edit()
        for (key in prefs.all.keys) if (key !in keep) edit.remove(key)
        edit.apply()
    }

    internal fun clear() = prefs.edit().clear().apply()
}
