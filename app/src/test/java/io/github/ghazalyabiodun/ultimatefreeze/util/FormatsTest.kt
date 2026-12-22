package io.github.ghazalyabiodun.ultimatefreeze.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatsTest {

    @Test
    fun gracePresetsMatchTheRequiredOptions() {
        assertEquals(
            listOf("Instant", "10s", "30s", "1m", "2m", "5m"),
            Formats.gracePresets.map { it.label }
        )
        assertEquals(
            listOf(0, 10, 30, 60, 120, 300),
            Formats.gracePresets.map { it.seconds }
        )
    }

    @Test
    fun formatGraceHandlesZeroSecondsMinutesAndMixedValues() {
        assertEquals("Instant", Formats.formatGrace(0))
        assertEquals("Instant", Formats.formatGrace(-5))
        assertEquals("10s", Formats.formatGrace(10))
        assertEquals("59s", Formats.formatGrace(59))
        assertEquals("1m", Formats.formatGrace(60))
        assertEquals("1m 30s", Formats.formatGrace(90))
        assertEquals("2m", Formats.formatGrace(120))
        assertEquals("5m", Formats.formatGrace(300))
        assertEquals("1m 1s", Formats.formatGrace(61))
    }

    @Test
    fun formatGraceLongUsesReadableUnits() {
        assertEquals("Instant (500 ms safety debounce)", Formats.formatGraceLong(0))
        assertEquals("1 second", Formats.formatGraceLong(1))
        assertEquals("45 seconds", Formats.formatGraceLong(45))
        assertEquals("1 minute", Formats.formatGraceLong(60))
        assertEquals("2 minutes", Formats.formatGraceLong(120))
        assertEquals("1 min 30 sec", Formats.formatGraceLong(90))
    }

    @Test
    fun effectiveDelayAppliesAMinimumFiveHundredMillisecondDebounce() {
        assertEquals(500L, Formats.effectiveDelayMs(0))
        assertEquals(500L, Formats.effectiveDelayMs(-10))
        assertEquals(1_000L, Formats.effectiveDelayMs(1))
        assertEquals(10_000L, Formats.effectiveDelayMs(10))
        assertEquals(300_000L, Formats.effectiveDelayMs(300))
    }

    @Test
    fun componentModeLabelsDescribeBothModes() {
        assertEquals("Permanent", Formats.componentModeLabel(false))
        assertEquals("Re-enable while open", Formats.componentModeLabel(true))
        assertFalse(Formats.componentModeLabel(false) == "Re-enable while open")
        assertTrue(Formats.componentModeLabel(true).contains("open"))
    }

    @Test
    fun shortComponentNameKeepsOnlyTheClassSimpleName() {
        assertEquals("BootReceiver", Formats.shortComponentName("com.example.app/com.example.app.BootReceiver"))
        assertEquals("PushService", Formats.shortComponentName("com.example.app/com.example.app.push.PushService"))
        assertEquals("Outer\$Inner", Formats.shortComponentName("com.example.app/com.example.app.Outer\$Inner"))
    }

    @Test
    fun layerCountAndLabelReflectTheEnabledLayers() {
        assertEquals(3, Formats.layerCount(hardLockBackground = true, disableWakeComponents = true))
        assertEquals(2, Formats.layerCount(hardLockBackground = true, disableWakeComponents = false))
        assertEquals(2, Formats.layerCount(hardLockBackground = false, disableWakeComponents = true))
        assertEquals(1, Formats.layerCount(hardLockBackground = false, disableWakeComponents = false))

        assertEquals("Layers 1–3", Formats.activeLayerLabel(true, true))
        assertEquals("Layers 1–2", Formats.activeLayerLabel(true, false))
        assertEquals("Layers 1 & 3", Formats.activeLayerLabel(false, true))
        assertEquals("Layer 1 only", Formats.activeLayerLabel(false, false))
    }
}
