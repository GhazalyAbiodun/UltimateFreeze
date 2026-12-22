package io.github.ghazalyabiodun.ultimatefreeze.util

data class GracePreset(val seconds: Int, val label: String)

object Formats {
    const val MIN_DEBOUNCE_MS = 500L

    val gracePresets: List<GracePreset> = listOf(
        GracePreset(0, "Instant"),
        GracePreset(10, "10s"),
        GracePreset(30, "30s"),
        GracePreset(60, "1m"),
        GracePreset(120, "2m"),
        GracePreset(300, "5m")
    )

    fun formatGrace(seconds: Int): String = when {
        seconds <= 0 -> "Instant"
        seconds < 60 -> "${seconds}s"
        seconds % 60 == 0 -> "${seconds / 60}m"
        else -> "${seconds / 60}m ${seconds % 60}s"
    }

    fun formatGraceLong(seconds: Int): String = when {
        seconds <= 0 -> "Instant (500 ms safety debounce)"
        seconds == 1 -> "1 second"
        seconds < 60 -> "$seconds seconds"
        seconds % 60 == 0 -> {
            val minutes = seconds / 60
            if (minutes == 1) "1 minute" else "$minutes minutes"
        }
        else -> "${seconds / 60} min ${seconds % 60} sec"
    }

    fun componentModeLabel(keepDisabledWhileClosedOnly: Boolean): String =
        if (keepDisabledWhileClosedOnly) "Re-enable while open" else "Permanent"

    fun shortComponentName(component: String): String {
        val className = component.substringAfter('/', component)
        return className.substringAfterLast('.')
    }

    fun layerCount(hardLockBackground: Boolean, disableWakeComponents: Boolean): Int =
        1 + (if (hardLockBackground) 1 else 0) + (if (disableWakeComponents) 1 else 0)

    fun activeLayerLabel(hardLockBackground: Boolean, disableWakeComponents: Boolean): String = when {
        hardLockBackground && disableWakeComponents -> "Layers 1–3"
        hardLockBackground -> "Layers 1–2"
        disableWakeComponents -> "Layers 1 & 3"
        else -> "Layer 1 only"
    }

    /** Enforces the ~500 ms minimum debounce even when the grace period is Instant (0 s). */
    fun effectiveDelayMs(gracePeriodSeconds: Int): Long =
        maxOf(gracePeriodSeconds.coerceAtLeast(0) * 1_000L, MIN_DEBOUNCE_MS)
}
