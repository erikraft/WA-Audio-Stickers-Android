package com.erikraft.soundstickers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeExportRulesTest {
    @Test
    fun automaticFpsSelectsTheNearestSupportedRateAndCapsAtThirty() {
        assertEquals(30, NativeExportRules.chooseFps(60.0, false))
        assertEquals(30, NativeExportRules.chooseFps(30.0, false))
        assertEquals(25, NativeExportRules.chooseFps(24.0, false))
        assertEquals(15, NativeExportRules.chooseFps(15.0, false))
        assertEquals(10, NativeExportRules.chooseFps(10.0, false))
        assertEquals(5, NativeExportRules.chooseFps(5.0, false))
    }

    @Test
    fun automaticFpsUsesThirtyWhenSourceMetadataIsMissingOrInvalid() {
        assertEquals(30, NativeExportRules.chooseFps(null, false))
        assertEquals(30, NativeExportRules.chooseFps(Double.NaN, false))
        assertEquals(30, NativeExportRules.chooseFps(0.0, false))
    }

    @Test
    fun stillImagesUseFiveFps() {
        assertEquals(5, NativeExportRules.chooseFps(30.0, true))
    }

    @Test
    fun manualFpsOnlyAcceptsSupportedIntegers() {
        assertEquals(25, NativeExportRules.resolveFps("25", 30.0, false))
        assertEquals(5, NativeExportRules.resolveFps("5", null, false))
        assertNull(NativeExportRules.resolveFps("23.976", 30.0, false))
        assertNull(NativeExportRules.resolveFps("0", 30.0, false))
        assertNull(NativeExportRules.resolveFps("999", 30.0, false))
    }

    @Test
    fun clipRangeMustBeFinitePositiveInsideSourceAndAtMostTenSeconds() {
        assertTrue(NativeExportRules.isValidClip(0.0, 10.0, 12.0))
        assertTrue(NativeExportRules.isValidClip(1.0, 10.5, 12.0))
        assertFalse(NativeExportRules.isValidClip(0.0, 10.01, 12.0))
        assertFalse(NativeExportRules.isValidClip(2.0, 12.01, 12.0))
        assertFalse(NativeExportRules.isValidClip(Double.NaN, 3.0, 12.0))
        assertFalse(NativeExportRules.isValidClip(3.0, 3.0, 12.0))
        assertFalse(NativeExportRules.isValidClip(3.0, 3.05, 12.0))
        assertTrue(NativeExportRules.isValidClip(3.0, 3.1, 12.0))
    }

    @Test
    fun timelineValuesSnapToTenthsOfASecond() {
        assertEquals(1.2, NativeExportRules.snapSeconds(1.2345), 0.0001)
        assertEquals(1.3, NativeExportRules.snapSeconds(1.25), 0.0001)
        assertEquals(0.0, NativeExportRules.snapSeconds(Double.NaN), 0.0001)
    }

    @Test
    fun clampKeepsRangeInsideSourceWithMinimumLength() {
        val clamped = NativeExportRules.clampClipRange(-2.0, 0.05, 12.0)
        assertEquals(0.0, clamped.first, 0.0001)
        assertEquals(0.1, clamped.second, 0.0001)
    }

    @Test
    fun clampCapsClipLengthAtTenSeconds() {
        val clamped = NativeExportRules.clampClipRange(1.0, 30.0, 40.0)
        assertEquals(1.0, clamped.first, 0.0001)
        assertEquals(11.0, clamped.second, 0.0001)
    }

    @Test
    fun clampKeepsRangeInsideShortSource() {
        val clamped = NativeExportRules.clampClipRange(0.0, 9.0, 2.0)
        assertEquals(0.0, clamped.first, 0.0001)
        assertEquals(2.0, clamped.second, 0.0001)
        assertTrue(NativeExportRules.isValidClip(clamped.first, clamped.second, 2.0))
    }

    @Test
    fun clampHandlesInvalidSourceDuration() {
        val clamped = NativeExportRules.clampClipRange(0.0, 5.0, Double.NaN)
        assertTrue(clamped.second > clamped.first)
    }

    @Test
    fun imageDurationStaysBetweenHalfASecondAndTenSeconds() {
        assertEquals(0.5, NativeExportRules.clampImageDuration(0.0), 0.0001)
        assertEquals(10.0, NativeExportRules.clampImageDuration(45.0), 0.0001)
        assertEquals(4.2, NativeExportRules.clampImageDuration(4.2), 0.0001)
        assertEquals(0.5, NativeExportRules.clampImageDuration(Double.NaN), 0.0001)
    }
}
