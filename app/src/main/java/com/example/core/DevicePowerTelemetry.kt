package com.example.core

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import java.io.File

data class DevicePowerSnapshot(
    val batteryLevelPct: Int,
    val isCharging: Boolean,
    val powerSaveMode: Boolean,
    val thermalStatus: Int,
    val tempTenthsC: Int,
    val freeStorageMb: Long
)

/**
 * Reads genuine Android battery, power-saver, thermal, and storage headroom telemetry
 * without requiring extra Android permissions.
 */
object DevicePowerTelemetry {

    fun read(context: Context): DevicePowerSnapshot {
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) ((level * 100) / scale).coerceIn(0, 100) else 100

        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300

        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val powerSave = runCatching { pm?.isPowerSaveMode == true }.getOrDefault(false)
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { pm?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE }.getOrDefault(0)
        } else {
            0
        }

        val freeMb = runCatching {
            val dir: File = context.cacheDir ?: context.filesDir
            val stat = StatFs(dir.absolutePath)
            stat.availableBytes / (1024L * 1024L)
        }.getOrDefault(4096L)

        return DevicePowerSnapshot(
            batteryLevelPct = pct,
            isCharging = isCharging,
            powerSaveMode = powerSave,
            thermalStatus = thermal,
            tempTenthsC = tempTenths,
            freeStorageMb = freeMb
        )
    }

    fun evaluateMaintenancePlan(
        power: DevicePowerSnapshot,
        pressureCode: String,
        cacheUsedBytes: Long,
        faviconDirBytes: Long,
        budgetMb: Long,
        isForeground: Boolean
    ): NativeBridge.NativeIdleMaintenancePlan {
        NativeBridge.planIdleMaintenance(
            power = power,
            pressureCode = pressureCode,
            cacheUsedBytes = cacheUsedBytes,
            faviconDirBytes = faviconDirBytes,
            budgetMb = budgetMb,
            isForeground = isForeground
        )?.let { return it }

        val batteryProfile = when {
            power.thermalStatus >= 4 || power.tempTenthsC >= 450 -> "CRITICAL_THERMAL"
            power.powerSaveMode || (!power.isCharging && power.batteryLevelPct <= 20) -> "POWER_SAVER"
            !power.isCharging && power.batteryLevelPct <= 35 && power.thermalStatus >= 2 -> "MODERATE_SAVER"
            else -> "NORMAL"
        }

        val lowDisk = power.freeStorageMb in 1L..399L
        val targetFaviconBytes = if (power.freeStorageMb in 1L..511L) {
            4L * 1024L * 1024L
        } else {
            12L * 1024L * 1024L
        }
        val budgetBytes = budgetMb.coerceIn(16L, 512L) * 1024L * 1024L
        val overBudget = cacheUsedBytes > budgetBytes || faviconDirBytes > targetFaviconBytes

        val storageHealth = when {
            lowDisk -> "LOW_DISK"
            overBudget -> "TRIM_RECOMMENDED"
            else -> "HEALTHY"
        }
        val shouldEvictFavicons = faviconDirBytes > targetFaviconBytes || lowDisk
        val canDoDiskCleanup = batteryProfile != "CRITICAL_THERMAL" && (!isForeground || shouldEvictFavicons)

        val allowSync = batteryProfile != "CRITICAL_THERMAL" &&
            batteryProfile != "POWER_SAVER" &&
            (pressureCode == "NORMAL" || pressureCode == "MODERATE")

        return NativeBridge.NativeIdleMaintenancePlan(
            batteryProfile = batteryProfile,
            storageHealth = storageHealth,
            runCacheEviction = canDoDiskCleanup && shouldEvictFavicons,
            runTempCleanup = true,
            runFilterSync = allowSync,
            throttleBackgroundTimers = batteryProfile != "NORMAL" || !isForeground,
            faviconTargetBytes = targetFaviconBytes,
            tabStateMaxAgeSecs = if (lowDisk) 3L * 24L * 3600L else 14L * 24L * 3600L
        )
    }
}
