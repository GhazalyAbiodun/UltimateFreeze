package io.github.ghazalyabiodun.ultimatefreeze.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import java.text.Collator
import java.util.Locale

/** A single entry in the complete installed-app list. */
data class InstalledApp(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val isCritical: Boolean,
    val isProtected: Boolean,
    val isHomeApp: Boolean
)

object InstalledAppLoader {
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val SYSTEMUI_PACKAGE = "com.android.systemui"
    const val FRAMEWORK_PACKAGE = "android"

    /** Loads every installed package (user, system and core) for the active user. */
    fun load(context: Context): List<InstalledApp> {
        val packageManager = context.packageManager
        val selfPackage = context.packageName
        val homePackages = runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            packageManager.queryIntentActivities(homeIntent, 0)
                .mapNotNull { it.activityInfo?.packageName }
                .toSet()
        }.getOrDefault(emptySet())

        val applications = runCatching {
            @Suppress("DEPRECATION")
            packageManager.getInstalledApplications(0)
        }.getOrDefault(emptyList())

        val collator = Collator.getInstance(Locale.getDefault())
        return applications.map { info ->
            val packageName = info.packageName
            val label = runCatching { info.loadLabel(packageManager).toString().trim() }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: packageName
            val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val isHomeApp = packageName in homePackages
            val isProtected = packageName == selfPackage ||
                packageName == SHIZUKU_PACKAGE ||
                packageName == FRAMEWORK_PACKAGE
            val isCritical = isProtected ||
                isHomeApp ||
                packageName == SYSTEMUI_PACKAGE
            InstalledApp(
                packageName = packageName,
                label = label,
                isSystem = isSystem,
                isCritical = isCritical,
                isProtected = isProtected,
                isHomeApp = isHomeApp
            )
        }.sortedWith { left, right ->
            val byLabel = collator.compare(left.label, right.label)
            if (byLabel != 0) byLabel else left.packageName.compareTo(right.packageName)
        }
    }

    /** Safety net: the engine must never target itself, Shizuku, or the framework package. */
    fun isProtectedPackage(context: Context, packageName: String): Boolean {
        return packageName == context.packageName ||
            packageName == SHIZUKU_PACKAGE ||
            packageName == FRAMEWORK_PACKAGE
    }

    fun isPackageInstalled(packageManager: PackageManager, packageName: String): Boolean {
        return runCatching {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
            true
        }.getOrDefault(false)
    }
}
