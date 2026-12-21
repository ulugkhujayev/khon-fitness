package dev.mirzohidkhon.khonfitness.sync

import android.content.Context
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import dev.mirzohidkhon.khonfitness.band.MiFitness
import dev.mirzohidkhon.khonfitness.health.HealthHeartSource
import dev.mirzohidkhon.khonfitness.health.HealthImport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class MiSyncStatus { IDLE, CHECKING, READING_CHART, SAVED, NO_READINGS, UP_TO_DATE, INTERRUPTED, UNSUPPORTED, FAILED }

internal data class MiSyncState(
    val enabled: Boolean = false,
    val connected: Boolean = false,
    val installed: Boolean = false,
    val bandConnectedAllowed: Boolean = false,
    val backgroundSupported: Boolean = false,
    val backgroundGranted: Boolean = false,
    val heartGranted: Boolean = false,
    val scheduled: Boolean = false,
    val status: MiSyncStatus = MiSyncStatus.IDLE,
    val saved: Int = 0,
    val lastChecked: Long = 0,
)

internal data class MiSyncAccess(
    val mi: MiFitness,
    val supportsBackground: Boolean = false,
    val heart: Boolean = false,
    val background: Boolean = false,
) {
    val canSchedule get() = supportsBackground && heart && background

    companion object {
        suspend fun read(context: Context): MiSyncAccess = withContext(Dispatchers.IO) {
            val mi = MiFitness.of(context)
            try {
                withTimeoutOrNull(5_000) {
                    val client = HealthImport.client(context)
                    val supports = client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) ==
                        HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
                    val permissions = client.permissionController.getGrantedPermissions()
                    MiSyncAccess(mi, supports, HealthHeartSource.HEART_READ in permissions,
                        supports && HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in permissions)
                } ?: MiSyncAccess(mi)
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                MiSyncAccess(mi)
            }
        }
    }
}
