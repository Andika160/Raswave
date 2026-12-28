package com.example.core.ai

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PersistedAiUsage(
    val usageDate: String = todayKey(),
    val requestsToday: Int = 0,
    val groundedRequestsToday: Int = 0,
    val onDeviceRequestsToday: Int = 0,
    val totalRequestsAllTime: Long = 0L,
    val onDeviceTotalAllTime: Long = 0L,
    val lastServerStatus: AiServerQuotaStatus = AiServerQuotaStatus.NORMAL,
    val lastServerDetail: String = "",
    val lastServerEventMs: Long = 0L
) {
    fun normalizedForToday(today: String = todayKey()): PersistedAiUsage =
        if (usageDate == today) this else copy(
            usageDate = today,
            requestsToday = 0,
            groundedRequestsToday = 0,
            onDeviceRequestsToday = 0
        )

    companion object {
        fun todayKey(nowMs: Long = System.currentTimeMillis()): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))
    }
}

interface AiUsageStore {
    suspend fun loadUsage(): PersistedAiUsage
    suspend fun saveUsage(usage: PersistedAiUsage)
    suspend fun resetUsage()
}
