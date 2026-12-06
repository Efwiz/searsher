package com.efwiz.searsher.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandLandmarkTopologyTest {
    @Test
    fun topologyOnlyReferencesTheTwentyOneMediaPipeLandmarks() {
        assertTrue(HandLandmarkTopology.connections.all { (a, b) ->
            a in 0..20 && b in 0..20
        })
        assertEquals(21, HandLandmarkTopology.connections.size)
    }

    @Test
    fun fingertipIndicesMatchTheFiveFingers() {
        assertEquals(listOf(4, 8, 12, 16, 20), HandLandmarkTopology.fingertips)
    }

    @Test
    fun palmContourUsesOnlyPalmBaseLandmarks() {
        assertEquals(listOf(0, 1, 2, 5, 9, 13, 17), HandLandmarkTopology.palmContour)
    }
}
