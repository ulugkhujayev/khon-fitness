package dev.mirzohidkhon.khonfitness.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import dev.mirzohidkhon.khonfitness.data.HeartRecord
import dev.mirzohidkhon.khonfitness.data.HistoryAccess
import dev.mirzohidkhon.khonfitness.data.HrRange
import dev.mirzohidkhon.khonfitness.data.OlderHeartSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class HealthHistorySource(
    private val status: () -> HcStatus,
    client: () -> HealthConnectClient,
) : OlderHeartSource {
    constructor(context: Context) : this({ HealthImport.status(context) }, { HealthImport.client(context) })

    private val client by lazy(client)

    override suspend fun access(): HistoryAccess = withContext(Dispatchers.IO) {
        withTimeoutOrNull(5_000) {
            try {
                if (status() != HcStatus.AVAILABLE) return@withTimeoutOrNull HistoryAccess.UNAVAILABLE
                val feature = client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY)
                if (feature != HealthConnectFeatures.FEATURE_STATUS_AVAILABLE) return@withTimeoutOrNull HistoryAccess.UNAVAILABLE
                val grants = client.permissionController.getGrantedPermissions()
                when {
                    HealthHeartSource.HEART_READ !in grants -> HistoryAccess.UNAVAILABLE
                    grants.containsAll(permissions) -> HistoryAccess.GRANTED
                    else -> HistoryAccess.REQUESTABLE
                }
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                HistoryAccess.UNAVAILABLE
            }
        } ?: HistoryAccess.UNAVAILABLE
    }

    override suspend fun records(range: HrRange): List<HeartRecord> = records(range) {}

    override suspend fun records(range: HrRange, beforePage: suspend () -> Unit): List<HeartRecord> =
        client.heartRecords(range) {
            if (access() != HistoryAccess.GRANTED) throw SecurityException("History access unavailable")
            beforePage()
        }

    companion object {
        val permissions = setOf(HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY)
    }
}
