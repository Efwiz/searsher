package com.efwiz.searsher.tracking

data class TrackerConfig(
    val pixelStep: Int = 1,
    val processingScale: Int = 1,
    val preferGpu: Boolean = true,
    val hueTolerance: Float = 9f,
    val saturationTolerance: Float = 0.18f,
    val lightingToleranceEv: Float = 0.65f,
    val smoothing: Float = 0.56f,
    val minRegionPixels: Int = 3,
    val minRegionFraction: Float = 0.00018f,
    val searchRadius: Float = 0.22f,
    val reacquireAfterFrames: Int = 5,
    val allowGlobalReacquire: Boolean = true,
    val motionBlurAssist: Boolean = true
)

data class AppSettings(
    val quality: Int = 2,
    val hueTolerance: Float = 9f,
    val saturationTolerance: Float = 0.18f,
    val lightingToleranceEv: Float = 0.65f,
    val smoothing: Float = 0.56f,
    val minRegionPercent: Float = 0.018f,
    val searchRadius: Float = 0.22f,
    val autoReacquire: Boolean = true,
    val showBoxes: Boolean = true,
    val showStats: Boolean = true,
    val dynamicColors: Boolean = true,
    val themeMode: Int = 0,
    val experimental60Fps: Boolean = false,
    val analysisWidth: Int = 640,
    val analysisHeight: Int = 480,
    val motionBlurAssist: Boolean = true,
    val processingScale: Int = 1,
    val gpuTracking: Boolean = true
) {
    fun trackerConfig(): TrackerConfig = TrackerConfig(
        pixelStep = when (quality.coerceIn(0, 2)) {
            0 -> 4
            1 -> 2
            else -> 1
        },
        processingScale = processingScale.coerceIn(1, 8),
        preferGpu = gpuTracking,
        hueTolerance = hueTolerance.coerceIn(2f, 35f),
        saturationTolerance = saturationTolerance.coerceIn(0.03f, 0.50f),
        lightingToleranceEv = lightingToleranceEv.coerceIn(0f, 1.8f),
        smoothing = smoothing.coerceIn(0f, 0.90f),
        minRegionPixels = 3,
        minRegionFraction = minRegionPercent.coerceIn(0.005f, 0.20f) / 100f,
        searchRadius = searchRadius.coerceIn(0.08f, 0.50f),
        allowGlobalReacquire = autoReacquire,
        motionBlurAssist = motionBlurAssist
    )

    fun save(preferences: android.content.SharedPreferences) {
        preferences.edit()
            .putInt("quality", quality)
            .putFloat("hueTolerance", hueTolerance)
            .putFloat("saturationTolerance", saturationTolerance)
            .putFloat("lightingToleranceEv", lightingToleranceEv)
            .putFloat("smoothing", smoothing)
            .putFloat("minRegionPercent", minRegionPercent)
            .putFloat("searchRadius", searchRadius)
            .putBoolean("autoReacquire", autoReacquire)
            .putBoolean("showBoxes", showBoxes)
            .putBoolean("showStats", showStats)
            .putBoolean("dynamicColors", dynamicColors)
            .putInt("themeMode", themeMode)
            .putBoolean("experimental60Fps", experimental60Fps)
            .putInt("analysisWidth", analysisWidth)
            .putInt("analysisHeight", analysisHeight)
            .putBoolean("motionBlurAssist", motionBlurAssist)
            .putInt("processingScale", processingScale)
            .putBoolean("gpuTracking", gpuTracking)
            .apply()
    }

    companion object {
        fun load(preferences: android.content.SharedPreferences): AppSettings = AppSettings(
            quality = preferences.getInt("quality", 2),
            hueTolerance = preferences.getFloat("hueTolerance", 9f),
            saturationTolerance = preferences.getFloat("saturationTolerance", 0.18f),
            lightingToleranceEv = preferences.getFloat("lightingToleranceEv", 0.65f),
            smoothing = preferences.getFloat("smoothing", 0.56f),
            minRegionPercent = preferences.getFloat("minRegionPercent", 0.018f),
            searchRadius = preferences.getFloat("searchRadius", 0.22f),
            autoReacquire = preferences.getBoolean("autoReacquire", true),
            showBoxes = preferences.getBoolean("showBoxes", true),
            showStats = preferences.getBoolean("showStats", true),
            dynamicColors = preferences.getBoolean("dynamicColors", true),
            themeMode = preferences.getInt("themeMode", 0),
            experimental60Fps = preferences.getBoolean("experimental60Fps", false),
            analysisWidth = preferences.getInt("analysisWidth", 640),
            analysisHeight = preferences.getInt("analysisHeight", 480),
            motionBlurAssist = preferences.getBoolean("motionBlurAssist", true),
            processingScale = preferences.getInt("processingScale", 1),
            gpuTracking = preferences.getBoolean("gpuTracking", true)
        )
    }
}
