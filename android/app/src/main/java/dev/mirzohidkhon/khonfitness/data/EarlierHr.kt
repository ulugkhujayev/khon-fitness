package dev.mirzohidkhon.khonfitness.data

import androidx.room.TypeConverter
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Separate five-second buckets for the same session range. Only the active recording supplies statistics. */
@Serializable
data class EarlierHr(val origin: String?, val samples: String)

class EarlierHrConverter {
    @TypeConverter fun encode(value: List<EarlierHr>?): String? = value?.let { Json.encodeToString(it) }
    @TypeConverter fun decode(value: String?): List<EarlierHr>? = value?.let { Json.decodeFromString<List<EarlierHr>>(it) }
}

internal fun SessionHr.keepEarlier(previous: SessionHr): SessionHr {
    val prior = EarlierHr(previous.origin, previous.samples)
    return if (prior in earlier.orEmpty()) this else copy(earlier = earlier.orEmpty() + prior)
}

internal fun SessionHr.checkedEarlier(): SessionHr {
    if (earlier == null) return this
    if (state == HrState.OFF) return copy(earlier = null)
    val valid = earlier.filter { it.samples.isNotEmpty() && validBuckets(it.samples, fromMs, toMs) }.distinct()
    return copy(earlier = valid.ifEmpty { null })
}
