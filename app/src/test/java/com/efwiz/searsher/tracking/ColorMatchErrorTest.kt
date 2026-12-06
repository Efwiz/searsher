package com.efwiz.searsher.tracking

import org.junit.Assert.assertTrue
import org.junit.Test

class ColorMatchErrorTest {
    @Test
    fun similarHueAndChromaPassDefaultTolerance() {
        val error = colorMatchError(
            targetHue = 210f,
            targetSaturation = 0.72f,
            targetValue = 0.72f,
            sampleHue = 214f,
            sampleSaturation = 0.68f,
            sampleValue = 0.70f,
            hueTolerance = 9f,
            saturationTolerance = 0.18f,
            lightingToleranceEv = 0.65f
        )
        assertTrue("Similar color should pass", error <= 1f)
    }

    @Test
    fun unrelatedHueIsRejected() {
        val error = colorMatchError(
            targetHue = 4f,
            targetSaturation = 0.80f,
            targetValue = 0.75f,
            sampleHue = 115f,
            sampleSaturation = 0.80f,
            sampleValue = 0.75f,
            hueTolerance = 9f,
            saturationTolerance = 0.18f,
            lightingToleranceEv = 0.65f
        )
        assertTrue("A different hue must not be accepted", error > 1f)
    }

    @Test
    fun lightingToleranceIsIndependentFromHue() {
        val lowTolerance = colorMatchError(
            30f, 0.70f, 0.70f,
            30f, 0.70f, 0.34f,
            9f, 0.18f, 0.15f
        )
        val highTolerance = colorMatchError(
            30f, 0.70f, 0.70f,
            30f, 0.70f, 0.34f,
            9f, 0.18f, 1.2f
        )
        assertTrue("Low illumination tolerance should reject exposure change", lowTolerance > 1f)
        assertTrue("Higher illumination tolerance should allow exposure change", highTolerance <= 1f)
    }

    @Test
    fun similarGrayDoesNotUseUnstableHue() {
        val error = colorMatchError(
            0f, 0.04f, 0.55f,
            230f, 0.06f, 0.56f,
            8f, 0.12f, 0.5f
        )
        assertTrue("Near-gray pixels should be compared by chroma and brightness", error <= 1f)
    }
}
