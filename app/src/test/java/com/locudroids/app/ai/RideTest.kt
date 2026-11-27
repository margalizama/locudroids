package com.locudroids.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RideTest {
    @Test
    fun manualWins() {
        assertEquals(RideProfile.MOTO, RideRules.resolve(2, Motion.OTHER, false))
        assertEquals(RideProfile.NONE, RideRules.resolve(0, Motion.VEHICLE, true))
    }

    @Test
    fun automaticModes() {
        assertEquals(RideProfile.NONE, RideRules.resolve(-1, Motion.OTHER, false))
        assertEquals(RideProfile.CAR, RideRules.resolve(-1, Motion.VEHICLE, false))
        assertEquals(RideProfile.MOTO, RideRules.resolve(-1, Motion.VEHICLE, true))
        assertEquals(RideProfile.MOTO, RideRules.resolve(-1, Motion.OTHER, true))
        assertEquals(RideProfile.BIKE, RideRules.resolve(-1, Motion.BICYCLE, true))
    }

    @Test
    fun ruleBits() {
        var r = RideRules.DEFAULT_CAR
        assertTrue(RideRules.has(r, RideRules.MSG))
        assertFalse(RideRules.has(r, RideRules.SHORT))
        r = RideRules.toggle(r, RideRules.SHORT, true)
        assertTrue(RideRules.has(r, RideRules.SHORT))
        r = RideRules.toggle(r, RideRules.MSG, false)
        assertFalse(RideRules.has(r, RideRules.MSG))
        assertTrue(RideRules.has(r, RideRules.TRAFFIC))
    }
}
