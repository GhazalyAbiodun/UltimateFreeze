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

    @Test
    fun formatMemoryKbUsesReadableUnits() {
        assertEquals("0 KB", Formats.formatMemoryKb(0))
        assertEquals("0 KB", Formats.formatMemoryKb(-2048))
        assertEquals("512 KB", Formats.formatMemoryKb(512))
        assertEquals("1 MB", Formats.formatMemoryKb(1024))
        assertEquals("2.5 MB", Formats.formatMemoryKb(2_560))
        assertEquals("12 MB", Formats.formatMemoryKb(12_288))
        assertEquals("99.5 MB", Formats.formatMemoryKb((99.5 * 1024).toLong()))
        assertEquals("100 MB", Formats.formatMemoryKb(100 * 1024))
        assertEquals("150 MB", Formats.formatMemoryKb(150 * 1024))
        assertEquals("1023 MB", Formats.formatMemoryKb(1023 * 1024))
        assertEquals("1.00 GB", Formats.formatMemoryKb(1024 * 1024))
        assertEquals("1.50 GB", Formats.formatMemoryKb((1.5 * 1024 * 1024).toLong()))
        assertEquals("3.83 GB", Formats.formatMemoryKb(4_018_000))
    }

    @Test
    fun formatPercentRoundsAndClampsFractions() {
        assertEquals("0%", Formats.formatPercent(0f))
        assertEquals("0%", Formats.formatPercent(-0.2f))
        assertEquals("74%", Formats.formatPercent(0.739f))
        assertEquals("85%", Formats.formatPercent(0.85f))
        assertEquals("100%", Formats.formatPercent(1f))
        assertEquals("100%", Formats.formatPercent(1.4f))
    }
}
