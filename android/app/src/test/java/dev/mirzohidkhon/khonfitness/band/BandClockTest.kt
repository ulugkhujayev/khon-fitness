package dev.mirzohidkhon.khonfitness.band

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BandClockTest {
    private val band = File("src/main/java/dev/mirzohidkhon/khonfitness/band")
    private val service = File("src/main/java/dev/mirzohidkhon/khonfitness/timer/TimerService.kt")

    @Test fun `sample ages and protocol deadlines never read the wall clock`() {
        assertTrue(band.absolutePath, band.isDirectory)
        val wall = band.listFiles()!!.filter { it.readText().contains("currentTimeMillis") }.map { it.name }
        assertEquals(emptyList<String>(), wall)
    }

    @Test fun `the service gives the link the elapsed realtime clock`() {
        val link = service.readText().substringAfter("BandLink(").substringBefore(".start()")
        assertTrue(link, link.contains("now = SystemClock::elapsedRealtime"))
    }
}
