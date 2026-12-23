package dev.mirzohidkhon.khonfitness.health

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ReadRecordsResponse
import dev.mirzohidkhon.khonfitness.data.*
import java.lang.reflect.Proxy
import java.time.Instant
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class HealthHistorySourceTest {
    private val history = "android.permission.health.READ_HEALTH_DATA_HISTORY"
    private val heart = HealthHeartSource.HEART_READ
    private var status = HcStatus.AVAILABLE
    private var supported = true
    private var grants = setOf(history, heart)
    private var getGrants: suspend () -> Set<String> = { grants }
    private val requests = mutableListOf<ReadRecordsRequest<*>>()
    private var onPage: () -> String? = { null }
    private val controller = object : PermissionController {
        override suspend fun getGrantedPermissions() = getGrants()
        override suspend fun revokeAllPermissions() = error("Unexpected revoke")
    }
    private val features = object : HealthConnectFeatures {
        override fun getFeatureStatus(feature: Int): Int {
            assertEquals(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY, feature)
            return if (supported) HealthConnectFeatures.FEATURE_STATUS_AVAILABLE else HealthConnectFeatures.FEATURE_STATUS_UNAVAILABLE
        }
    }
    private val source = HealthHistorySource({ status }) {
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(HealthConnectClient::class.java)) { _, method, args ->
            when (method.name) {
                "getPermissionController" -> controller
                "getFeatures" -> features
                "readRecords" -> {
                    requests += args.first() as ReadRecordsRequest<*>
                    ReadRecordsResponse(emptyList<HeartRateRecord>(), onPage())
                }
                else -> error("Unexpected Health Connect operation: ${method.name}")
            }
        } as HealthConnectClient
    }
    private val range = HrRange(10 * DAY_MS, 10 * DAY_MS + 60_000L)

    @Test fun requiresSupportAndSeparateGrants() = runBlocking {
        assertEquals(setOf(history), HealthHistorySource.permissions)
        for (provider in HcStatus.entries) for (feature in listOf(false, true)) for (mask in 0..3) {
            status = provider
            supported = feature
            grants = buildSet {
                add(HealthSleepSource.SLEEP_READ)
                addAll(HealthImport.readPermissions - heart)
                if (mask and 1 != 0) add(heart)
                if (mask and 2 != 0) add(history)
            }
            val expected = when {
                !feature || provider != HcStatus.AVAILABLE || heart !in grants -> HistoryAccess.UNAVAILABLE
                history !in grants -> HistoryAccess.REQUESTABLE
                else -> HistoryAccess.GRANTED
            }
            assertEquals(expected, source.access())
            if (expected != HistoryAccess.GRANTED) assertTrue(runCatching { source.records(range) }.isFailure)
        }
        assertTrue(requests.isEmpty())
    }

    @Test fun aMissingOrBrokenProviderDoesNotStartARead() = runBlocking {
        val missing = HealthHistorySource({ HcStatus.NOT_INSTALLED }) { throw AssertionError("Created client") }
        assertEquals(HistoryAccess.UNAVAILABLE, missing.access())
        val broken = HealthHistorySource({ HcStatus.AVAILABLE }) { error("Provider disappeared") }
        assertEquals(HistoryAccess.UNAVAILABLE, broken.access())
        getGrants = { throw SecurityException() }
        assertEquals(HistoryAccess.UNAVAILABLE, source.access())
        val waiting = CompletableDeferred<Unit>()
        getGrants = { waiting.complete(Unit); awaitCancellation() }
        val caller = async { source.access() }
        withTimeout(5000) { waiting.await() }
        caller.cancelAndJoin()
        assertTrue(caller.isCancelled)
        assertTrue(requests.isEmpty())
    }

    @Test fun readsOnlyHeartRateAndChecksBothGrantsForEveryPage() = runBlocking {
        grants = grants + HealthImport.readPermissions + HealthSleepSource.SLEEP_READ
        onPage = { if (requests.size == 1) "second" else null }
        assertTrue(source.records(range).isEmpty())
        assertEquals(listOf(null, "second"), requests.map { it.pageToken })
        for (request in requests) {
            assertEquals(HeartRateRecord::class, request.recordType)
            assertEquals(Instant.ofEpochMilli(askRange(range).fromMs), request.timeRangeFilter.startTime)
            assertEquals(Instant.ofEpochMilli(range.toMs), request.timeRangeFilter.endTime)
        }
        for (permission in listOf(heart, history)) {
            grants = setOf(heart, history)
            requests.clear()
            onPage = { grants -= permission; "second" }
            assertTrue(runCatching { source.records(range) }.exceptionOrNull() is SecurityException)
            assertEquals(1, requests.size)
        }
    }

    @Test fun aChangedWorkoutStopsTheVeryNextPage() = runBlocking {
        var removed = false
        onPage = {
            removed = true
            if (requests.size == 1) "next" else null
        }
        val result = runCatching { source.records(range) { check(!removed) } }
        assertEquals(1, requests.size)
        assertTrue(result.exceptionOrNull() is IllegalStateException)
    }
}
