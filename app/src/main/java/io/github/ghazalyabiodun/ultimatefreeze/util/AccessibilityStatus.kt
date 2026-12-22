package io.github.ghazalyabiodun.ultimatefreeze.util

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import io.github.ghazalyabiodun.ultimatefreeze.service.AppExitAccessibilityService

object AccessibilityStatus {
    /** Returns true when the Ultimate Freeze exit detector is enabled in system settings. */
    fun isExitDetectorEnabled(context: Context): Boolean {
        val expected = ComponentName(context.packageName, AppExitAccessibilityService::class.java.name)

        val manager = context.getSystemService(AccessibilityManager::class.java)
        val boundServices = runCatching {
            manager?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .orEmpty()
        }.getOrDefault(emptyList())

        val listedBySystem = boundServices.any { info ->
            val serviceInfo = info.resolveInfo?.serviceInfo ?: return@any false
            val pkg = serviceInfo.packageName
            val rawName = serviceInfo.name ?: return@any false
            val fullName = if (rawName.startsWith(".")) pkg + rawName else rawName
            pkg == expected.packageName && fullName == expected.className
        }
        if (listedBySystem) return true

        // Fallback: the service may be enabled in secure settings but not yet bound.
        val enabled = runCatching {
            Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
        }.getOrDefault(false)
        if (!enabled) return false

        val raw = runCatching {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
        }.getOrNull().orEmpty()

        return raw.split(':')
            .mapNotNull { ComponentName.unflattenFromString(it.trim()) }
            .any { it == expected }
    }
}
