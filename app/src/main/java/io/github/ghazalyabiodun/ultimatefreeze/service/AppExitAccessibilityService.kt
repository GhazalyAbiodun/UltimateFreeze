package io.github.ghazalyabiodun.ultimatefreeze.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import io.github.ghazalyabiodun.ultimatefreeze.UltimateFreezeApp

/**
 * Lightweight exit detector. It subscribes strictly to TYPE_WINDOW_STATE_CHANGED and forwards
 * the package name to the application-scoped [io.github.ghazalyabiodun.ultimatefreeze.engine.LockdownCoordinator].
 * No screen content is read and no polling is performed here.
 */
class AppExitAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val packageName = event.packageName?.toString()?.trim().orEmpty()
        if (packageName.isEmpty()) return
        val app = application as? UltimateFreezeApp ?: return
        app.coordinator.onForegroundPackageChanged(packageName)
    }

    override fun onInterrupt() = Unit

    override fun onServiceConnected() {
        super.onServiceConnected()
        (application as? UltimateFreezeApp)?.shizukuManager?.refresh()
    }
}
