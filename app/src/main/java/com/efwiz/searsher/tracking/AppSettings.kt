package com.efwiz.searsher.tracking

import android.content.SharedPreferences

data class AppSettings(
    val maxHands: Int = 1,
    val useGpu: Boolean = true,
    val request60Fps: Boolean = true,
    val inputWidth: Int = 320,
    val inputHeight: Int = 240,
    val showPalmArea: Boolean = true,
    val showSkeleton: Boolean = true,
    val showLandmarks: Boolean = true,
    val showStats: Boolean = true,
    val dynamicColors: Boolean = true,
    val themeMode: Int = 0
) {
    fun save(preferences: SharedPreferences) {
        preferences.edit()
            .putInt("maxHands", maxHands)
            .putBoolean("useGpu", useGpu)
            .putBoolean("request60Fps", request60Fps)
            .putInt("inputWidth", inputWidth)
            .putInt("inputHeight", inputHeight)
            .putBoolean("showPalmArea", showPalmArea)
            .putBoolean("showSkeleton", showSkeleton)
            .putBoolean("showLandmarks", showLandmarks)
            .putBoolean("showStats", showStats)
            .putBoolean("dynamicColors", dynamicColors)
            .putInt("themeMode", themeMode)
            .apply()
    }

    companion object {
        fun load(preferences: SharedPreferences): AppSettings = AppSettings(
            maxHands = preferences.getInt("maxHands", 1).coerceIn(1, 2),
            useGpu = preferences.getBoolean("useGpu", true),
            request60Fps = preferences.getBoolean("request60Fps", true),
            inputWidth = preferences.getInt("inputWidth", 320).let { if (it == 320) 320 else 640 },
            inputHeight = preferences.getInt("inputHeight", 240).let { if (it == 240) 240 else 480 },
            showPalmArea = preferences.getBoolean("showPalmArea", true),
            showSkeleton = preferences.getBoolean("showSkeleton", true),
            showLandmarks = preferences.getBoolean("showLandmarks", true),
            showStats = preferences.getBoolean("showStats", true),
            dynamicColors = preferences.getBoolean("dynamicColors", true),
            themeMode = preferences.getInt("themeMode", 0).coerceIn(0, 2)
        )
    }
}
