package de.batterymonitor.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UiPresentationTest {
    @Test
    fun electricalStatusLabelsMatchAgreedGermanWording() {
        assertEquals("Ladezustand in Ordnung", overviewStatusName(1, true))
        assertEquals("Ladezustand niedrig", overviewStatusName(2, true))
        assertEquals("Ladezustand kritisch", overviewStatusName(3, true))
        assertEquals("Laden erkannt", overviewStatusName(4, true))
        assertEquals("Status unbekannt", overviewStatusName(0, true))
        assertEquals("Status unbekannt", overviewStatusName(null, true))
    }

    @Test
    fun electricalStatusIsTranslatedAndUnknownRemainsUnknown() {
        assertEquals("Charge level OK", overviewStatusName(1, false))
        assertEquals("Charge level low", overviewStatusName(2, false))
        assertEquals("Charge level critical", overviewStatusName(3, false))
        assertEquals("Charging detected", overviewStatusName(4, false))
        assertEquals("Status unknown", overviewStatusName(99, false))
    }

    @Test
    fun crankingThresholdIsTheDocumentedE6HeaderValueNotCurveMinimum() {
        assertEquals(9.60f, BM2_CRANK_OK_MIN_VOLTS, 0.001f)
        assertEquals(12f, CRANK_RANGE_DISPLAY_MAX_VOLTS, 0.001f)
    }

    @Test
    fun curveAxisUsesApproximateTenMillisecondSampling() {
        assertEquals(0f, crankCurveDurationSeconds(0), 0.001f)
        assertEquals(0f, crankCurveDurationSeconds(1), 0.001f)
        assertEquals(3.55f, crankCurveDurationSeconds(356), 0.001f)
        assertEquals(listOf(0f, 1f, 2f, 3f), crankTimeTicksSeconds(356))
        assertEquals(listOf(0f, 0.5f, 1f, 1.5f), crankTimeTicksSeconds(151))
        assertTrue(crankTimeTicksSeconds(1).isEmpty())
    }
}
