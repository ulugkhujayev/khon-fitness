package dev.mirzohidkhon.khonfitness.data

data class HeartPoint(val timeMs: Long, val bpm: Int)

/** One heart rate record of the provider: the package that wrote it and all of its samples. */
data class HeartRecord(val origin: String, val samples: List<HeartPoint>)

/** One page of a provider read; [next] is the token of the next page, null or empty after the last. */
data class HeartPage(val records: List<HeartRecord>, val next: String?)

/** Where heart rate comes from: Health Connect in the app, a fake in tests. */
fun interface HeartSource {
    /**
     * Every heart rate record that touches [range], also one that begins before it or ends after it, from every page.
     * Throws when the read fails: no provider, no heart rate permission, or any error on any page.
     */
    suspend fun records(range: HrRange): List<HeartRecord>
}

/** A provider record with its own bounds, before [touching] selects it. */
data class BoundedHeartRecord(val startMs: Long, val endMs: Long, val record: HeartRecord)

const val DAY_MS = 24 * 60 * 60_000L
const val MAX_READ_MS = DAY_MS

/** Health Connect selects records by their start time, so a read asks from this long before the range starts. */
const val RECORD_LOOKBACK_MS = DAY_MS

/** The start times the provider is asked for: from [RECORD_LOOKBACK_MS] before [range] up to its end. */
fun askRange(range: HrRange): HrRange = HrRange(minusMs(range.fromMs, RECORD_LOOKBACK_MS), range.toMs)

/** The records that touch [range]: `endMs > fromMs` and `startMs < toMs`. */
fun touching(records: List<BoundedHeartRecord>, range: HrRange): List<HeartRecord> =
    records.filter { it.endMs > range.fromMs && it.startMs < range.toMs }.map { it.record }

/** The records of every page, the first page asked with a null token. A throw on any page throws. */
suspend fun readAllPages(page: suspend (token: String?) -> HeartPage): List<HeartRecord> =
    readEveryPage { token -> page(token).let { it.records to it.next } }

/** The items of every page; each page gives its items and the next token, null or empty after the last. */
suspend fun <T> readEveryPage(page: suspend (token: String?) -> Pair<List<T>, String?>): List<T> {
    val all = mutableListOf<T>()
    var token: String? = null
    do {
        val (items, next) = page(token)
        all += items
        token = next?.takeIf { it.isNotEmpty() }
    } while (token != null)
    return all
}

/** What one read of a range found ([readHeart]). */
data class HeartReading(
    val buckets: List<HrSample>,
    val rawCount: Int,
    val sampleCount: Int,
    val origin: String?,
    val origins: List<String>,
    val firstMs: Long?,
    val lastMs: Long?,
    val maxGapSec: Int?,
    val avgHr: Int?,
    val maxHr: Int?,
    val complete: Boolean,
)

const val BUCKET_SEC = 5
const val COMPLETE_INSTANTS = 10

/**
 * The reading of [records] for [range]. [HeartReading.rawCount] counts every sample of every record. A sample is
 * accepted inside `[from, to)` with a bpm from [BPM_MIN] to [BPM_MAX]; exact duplicates (time, bpm, package) count
 * once. Complete: [COMPLETE_INSTANTS] or more instants whose first to last spans at least half of the range. The origin
 * is the package with the most accepted samples among the packages whose own samples are complete, or among all when
 * none is (a tie: the first by name), and only its samples count, one per instant (the first read). Buckets of [BUCKET_SEC] seconds from `from` hold the half-up mean of their samples.
 * A range longer than [MAX_READ_MS] is not read: its reading is empty.
 */
fun readHeart(found: List<HeartRecord>, range: HrRange): HeartReading {
    val records = if (range.lengthMs <= MAX_READ_MS) found else emptyList()
    val accepted = records.flatMap { r ->
        r.samples.filter { it.timeMs >= range.fromMs && it.timeMs < range.toMs && it.bpm in BPM_MIN..BPM_MAX }.map { r.origin to it }
    }.distinct()
    val byOrigin = accepted.groupBy({ it.first }, { it.second })
    fun instants(samples: List<HeartPoint>) = samples.distinctBy { it.timeMs }.sortedBy { it.timeMs }
    fun complete(points: List<HeartPoint>): Boolean {
        val first = points.firstOrNull()?.timeMs ?: return false
        val last = points.last().timeMs
        return points.size >= COMPLETE_INSTANTS && spanMs(first, last) >= range.lengthMs / 2 + range.lengthMs % 2
    }
    val ranked = byOrigin.entries.sortedBy { it.key }
    val origin = ranked.filter { complete(instants(it.value)) }.ifEmpty { ranked }.maxByOrNull { it.value.size }?.key
    val points = instants(byOrigin[origin].orEmpty())
    val first = points.firstOrNull()?.timeMs
    val last = points.lastOrNull()?.timeMs
    val buckets = points.groupBy { ((it.timeMs - range.fromMs) / (BUCKET_SEC * 1000L)).toInt() }.toSortedMap()
        .map { (bucket, inside) -> HrSample(bucket * BUCKET_SEC, meanHalfUp(inside.map { it.bpm })!!) }
    val complete = complete(points)
    return HeartReading(
        buckets = buckets,
        rawCount = records.sumOf { it.samples.size },
        sampleCount = points.size,
        origin = origin,
        origins = records.map { it.origin }.distinct().sorted(),
        firstMs = first,
        lastMs = last,
        maxGapSec = points.zipWithNext { a, b -> b.timeMs - a.timeMs }.maxOrNull()?.let { (it / 1000).toInt() },
        avgHr = meanHalfUp(points.map { it.bpm }),
        maxHr = points.maxOfOrNull { it.bpm },
        complete = complete,
    )
}

const val WAITING_MS = 7 * DAY_MS
const val FILL_AGE_MS = 30 * DAY_MS

/** Whether an automatic pass reads a range that ended at [toMs]: in the last 30 days, not in the future. */
fun fillDue(toMs: Long, now: Long): Boolean = toMs <= now && spanMs(toMs, now) <= FILL_AGE_MS

/**
 * The row a read writes: `filled` with its average and maximum when complete; else `waiting` while the range ended 7
 * days ago or less, then `none`, with samples and counts and no values. Its `fetchedAt` is later than [from]'s.
 */
fun hrRow(sessionId: String, range: HrRange, reading: HeartReading, now: Long, from: SessionHr?): SessionHr {
    val state = when {
        reading.complete -> HrState.FILLED
        spanMs(range.toMs, now) <= WAITING_MS -> HrState.WAITING
        else -> HrState.NONE
    }
    val filled = state == HrState.FILLED
    val prior = from?.takeIf {
        it.state != HrState.OFF && it.sessionId == sessionId && it.fromMs == range.fromMs && it.toMs == range.toMs
    }
    return SessionHr(
        sessionId = sessionId, fromMs = range.fromMs, toMs = range.toMs, state = state,
        samples = formatSamples(reading.buckets), rawCount = reading.rawCount, sampleCount = reading.sampleCount,
        origin = reading.origin, origins = reading.origins.joinToString(","),
        firstMs = reading.firstMs, lastMs = reading.lastMs, maxGapSec = reading.maxGapSec,
        avgHr = reading.avgHr.takeIf { filled }, maxHr = reading.maxHr.takeIf { filled },
        fetchedAt = laterThan(from, now),
        miFitness = prior?.miFitness,
        earlier = prior?.earlier,
    )
}

/**
 * [now], or one ms after [row]'s `fetchedAt` when the clock has not passed it: a new row never repeats the old stamp.
 * A stamp of [Long.MAX_VALUE] has no later one, so [now] replaces it.
 */
fun laterThan(row: SessionHr?, now: Long): Long =
    if (row == null || row.fetchedAt == Long.MAX_VALUE) now else maxOf(now, row.fetchedAt + 1)

internal fun validBuckets(text: String, fromMs: Long, toMs: Long): Boolean {
    if (fromMs < 0 || fromMs >= toMs) return false
    val seconds = (toMs - fromMs - 1) / 1000 + 1
    val samples = parseSamples(text) ?: return false
    if (samples.any { it.offsetSec < 0 || it.offsetSec >= seconds || it.offsetSec % BUCKET_SEC != 0 || it.bpm !in BPM_MIN..BPM_MAX }) return false
    return samples.zipWithNext().all { (a, b) -> b.offsetSec > a.offsetSec }
}

/**
 * Whether a heart rate row from a backup file holds what a read or "Remove" could have written: `fromMs < toMs`, one of
 * the four states, `fromMs` of 0 or more, samples that parse with every offset in seconds from 0 to below the range's
 * length rounded up to whole seconds, offsets strictly rising multiples of [BUCKET_SEC], and every bpm from [BPM_MIN]
 * to [BPM_MAX];
 * `filled` with at least one sample and both values in that bpm range; `off` with no sample and no value.
 */
fun validFileHr(row: SessionHr): Boolean {
    if (!validBuckets(row.samples, row.fromMs, row.toMs)) return false
    fun bpm(v: Int?) = v != null && v in BPM_MIN..BPM_MAX
    return when (row.state) {
        HrState.FILLED -> row.samples.isNotEmpty() && bpm(row.avgHr) && bpm(row.maxHr)
        HrState.OFF -> row.samples.isEmpty() && row.avgHr == null && row.maxHr == null
        HrState.WAITING, HrState.NONE -> true
        else -> false
    }
}
