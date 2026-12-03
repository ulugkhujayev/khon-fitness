package dev.mirzohidkhon.khonfitness.band

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager

/**
 * Mi Fitness and the band's serial port. With the Nearby devices permission it takes the port back every 60 s during
 * a run; each time the band shows "Connection restored" and sends no heart rate for 10 to 14 s. Without the
 * permission it leaves the port to Khon, and it cannot sync the band either.
 */
enum class MiFitness {
    ABSENT,
    HOLDS_BAND,
    OFF_BAND;

    companion object {
        const val PACKAGE = "com.xiaomi.wearable"

        fun of(context: Context): MiFitness {
            val pm = context.packageManager
            if (runCatching { pm.getPackageInfo(PACKAGE, 0) }.isFailure) return ABSENT
            val granted = pm.checkPermission(Manifest.permission.BLUETOOTH_CONNECT, PACKAGE) == PackageManager.PERMISSION_GRANTED
            return if (granted) HOLDS_BAND else OFF_BAND
        }
    }
}
