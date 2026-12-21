package dev.mirzohidkhon.khonfitness.health

import dev.mirzohidkhon.khonfitness.data.ItemType
import dev.mirzohidkhon.khonfitness.data.Session
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class WorkoutOffsetTest {
    private val offset = ZoneOffset.ofHours(5)
    private val start = Instant.parse("2025-04-18T05:00:00Z")
    private val end = start.plusSeconds(2100)
    private val swim = Session("s", "2025-04-18", start.toEpochMilli(), end.toEpochMilli(), ItemType.CARDIO,
        sourceId = "one", timedFrom = start.toEpochMilli(), timedTo = end.toEpochMilli())
    private val record = ImportDraft("one", start, end, "Swim", "swim", null, null, emptyList(), emptyList(),
        workoutOffset = offset)

    @Test fun idsTypeAndBothBoundsMustMatchTheOriginalSwim() {
        assertEquals(offset, HealthImport.matchingOffset(swim, listOf(record)))
        for (changed in listOf(record.copy(sourceId = "two"), record.copy(start = start.plusMillis(1)),
            record.copy(end = end.minusMillis(1)), record.copy(modalityId = "bike"), record.copy(workoutOffset = null))) {
            assertNull(HealthImport.matchingOffset(swim, listOf(changed)))
        }
        for (id in listOf(null, "", " ", ",", "one,one", "one,,two")) {
            assertTrue(HealthImport.workoutRecordIds(swim.copy(sourceId = id)).isEmpty())
        }
    }

    @Test fun aMergedWorkoutRequiresAllOffsetsAndConnectedIntervals() {
        val combined = swim.copy(sourceId = "one,two")
        val a = record.copy(end = start.plusSeconds(1200))
        val b = record.copy(sourceId = "two", start = start.plusSeconds(1190))
        assertEquals(offset, HealthImport.matchingOffset(combined, listOf(a, b)))
        assertNull(HealthImport.matchingOffset(combined, listOf(a)))
        assertNull(HealthImport.matchingOffset(combined, listOf(a, b.copy(start = a.end.plusSeconds(60)))))
        for (other in listOf(null, ZoneOffset.ofHours(6))) {
            val records = listOf(a, b.copy(workoutOffset = other))
            assertNull(HealthImport.mergeOverlaps(records).single().workoutOffset)
            assertNull(HealthImport.matchingOffset(combined, records))
        }
    }

    @Test fun aLinkedGymSessionCannotUseTheClockOfASwim() {
        val gym = swim.copy(itemType = ItemType.PROGRAM, sourceId = null, linkedIds = "one")
        assertNull(HealthImport.matchingOffset(gym, listOf(record)))
        assertEquals(offset, HealthImport.matchingOffset(gym, listOf(record.copy(strength = true, modalityId = null))))
    }
}
