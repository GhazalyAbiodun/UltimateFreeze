package io.github.ghazalyabiodun.ultimatefreeze.engine

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

enum class WakeComponentKind { RECEIVER, SERVICE }

data class WakeComponent(
    val name: String,
    val kind: WakeComponentKind,
    val reason: String
)

/**
 * Enumerates the manifest wake-up components of a package using PackageManager.
 *
 * Only BroadcastReceivers and background Services are ever returned. Activities are not part of
 * the scan, which keeps every launcher icon and activity untouched.
 */
class WakeComponentScanner(context: Context) {
    private val appContext = context.applicationContext

    fun scan(packageName: String): List<WakeComponent> {
        val packageManager = appContext.packageManager
        val flags = PackageManager.GET_RECEIVERS or
            PackageManager.GET_SERVICES or
            PackageManager.MATCH_DISABLED_COMPONENTS
        val packageInfo = runCatching {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, flags)
        }.getOrNull() ?: return emptyList()
        if (packageInfo.applicationInfo?.enabled == false) return emptyList()

        val trackedServiceActions = WakeComponentPolicy.INTERACTIVE_SERVICE_ACTIONS +
            WakeComponentPolicy.FCM_ACTION
        val serviceActions = queryServiceActions(packageManager, packageName, trackedServiceActions)
        val receiverActions = queryReceiverActions(
            packageManager,
            packageName,
            WakeComponentPolicy.RECEIVER_WAKE_ACTIONS
        )

        val found = LinkedHashMap<String, WakeComponent>()

        packageInfo.receivers.orEmpty().forEach { receiver ->
            val fullName = normalizeClassName(packageName, receiver.name) ?: return@forEach
            if (!receiver.enabled) return@forEach
            if (!isCurrentlyEnabled(packageManager, packageName, fullName)) return@forEach
            val reason = WakeComponentPolicy.receiverWakeReason(
                exported = receiver.exported,
                actions = receiverActions[fullName].orEmpty()
            ) ?: return@forEach
            val component = "$packageName/$fullName"
            found[component] = WakeComponent(
                name = component,
                kind = WakeComponentKind.RECEIVER,
                reason = reason
            )
        }

        packageInfo.services.orEmpty().forEach { service ->
            val fullName = normalizeClassName(packageName, service.name) ?: return@forEach
            if (!service.enabled) return@forEach
            if (!isCurrentlyEnabled(packageManager, packageName, fullName)) return@forEach
            val actions = serviceActions[fullName].orEmpty()
            val reason = WakeComponentPolicy.serviceWakeReason(
                exported = service.exported,
                permission = service.permission,
                className = fullName,
                actions = actions
            ) ?: return@forEach
            val component = "$packageName/$fullName"
            found[component] = WakeComponent(
                name = component,
                kind = WakeComponentKind.SERVICE,
                reason = reason
            )
        }

        return found.values.sortedWith(
            compareBy<WakeComponent> { it.kind.ordinal }.thenBy { it.name }
        )
    }

    private fun queryServiceActions(
        packageManager: PackageManager,
        packageName: String,
        actions: Set<String>
    ): Map<String, Set<String>> {
        val result = HashMap<String, MutableSet<String>>()
        actions.forEach { action ->
            val intent = Intent(action).setPackage(packageName)
            val resolved = runCatching {
                @Suppress("DEPRECATION")
                packageManager.queryIntentServices(intent, PackageManager.MATCH_DISABLED_COMPONENTS)
            }.getOrDefault(emptyList())
            resolved.forEach { resolveInfo ->
                val serviceInfo = resolveInfo.serviceInfo ?: return@forEach
                if (serviceInfo.packageName != packageName) return@forEach
                val fullName = normalizeClassName(packageName, serviceInfo.name) ?: return@forEach
                result.getOrPut(fullName) { LinkedHashSet() }.add(action)
            }
        }
        return result
    }

    private fun queryReceiverActions(
        packageManager: PackageManager,
        packageName: String,
        actions: Set<String>
    ): Map<String, Set<String>> {
        val result = HashMap<String, MutableSet<String>>()
        actions.forEach { action ->
            val intent = Intent(action).setPackage(packageName)
            val resolved = runCatching {
                @Suppress("DEPRECATION")
                packageManager.queryBroadcastReceivers(intent, PackageManager.MATCH_DISABLED_COMPONENTS)
            }.getOrDefault(emptyList())
            resolved.forEach { resolveInfo ->
                val receiverInfo = resolveInfo.activityInfo ?: return@forEach
                if (receiverInfo.packageName != packageName) return@forEach
                val fullName = normalizeClassName(packageName, receiverInfo.name) ?: return@forEach
                result.getOrPut(fullName) { LinkedHashSet() }.add(action)
            }
        }
        return result
    }

    private fun isCurrentlyEnabled(
        packageManager: PackageManager,
        packageName: String,
        fullClassName: String
    ): Boolean {
        val state = runCatching {
            packageManager.getComponentEnabledSetting(ComponentName(packageName, fullClassName))
        }.getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        return state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT ||
            state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }

    private fun normalizeClassName(packageName: String, rawName: String?): String? {
        val name = rawName?.trim().orEmpty()
        if (name.isEmpty()) return null
        val fullName = if (name.startsWith(".")) packageName + name else name
        if (!fullName.startsWith("$packageName.")) return null
        return fullName
    }
}
