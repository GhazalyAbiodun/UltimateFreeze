package io.github.ghazalyabiodun.ultimatefreeze.engine

object WakeComponentPolicy {
    const val FCM_ACTION = "com.google.firebase.MESSAGING_EVENT"
    const val BIND_JOB_SERVICE = "android.permission.BIND_JOB_SERVICE"

    const val BOOT_COMPLETED = "android.intent.action.BOOT_COMPLETED"
    const val MY_PACKAGE_REPLACED = "android.intent.action.MY_PACKAGE_REPLACED"
    const val CONNECTIVITY_CHANGE = "android.net.conn.CONNECTIVITY_CHANGE"

    /** Broadcasts that can start a stopped app in the background. */
    val RECEIVER_WAKE_ACTIONS: Set<String> = setOf(
        BOOT_COMPLETED,
        MY_PACKAGE_REPLACED,
        CONNECTIVITY_CHANGE
    )

    /**
     * Services that are bound only while the user is actively interacting with a feature
     * (keyboard, accessibility tool, notification listener, tile, VPN, wallpaper, media browser,
     * call UI, device admin, ...). They are not background wake-up channels, and disabling them
     * would break the app's foreground experience, so they are deliberately left enabled.
     */
    val INTERACTIVE_SERVICE_PERMISSIONS: Set<String> = setOf(
        "android.permission.BIND_INPUT_METHOD",
        "android.permission.BIND_ACCESSIBILITY_SERVICE",
        "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
        "android.permission.BIND_QUICK_SETTINGS_TILE",
        "android.permission.BIND_VPN_SERVICE",
        "android.permission.BIND_WALLPAPER",
        "android.permission.BIND_VOICE_INTERACTION",
        "android.permission.BIND_AUTOFILL_SERVICE",
        "android.permission.BIND_MEDIA_BROWSER_SERVICE",
        "android.permission.BIND_DREAM_SERVICE",
        "android.permission.BIND_INCALL_SERVICE",
        "android.permission.BIND_TELECOM_CONNECTION_SERVICE",
        "android.permission.BIND_TEXT_SERVICE",
        "android.permission.BIND_CONDITION_PROVIDER_SERVICE",
        "android.permission.BIND_DEVICE_ADMIN",
        "android.permission.BIND_CHOOSER_TARGET_SERVICE"
    )

    val INTERACTIVE_SERVICE_ACTIONS: Set<String> = setOf(
        "android.media.browse.MediaBrowserService",
        "androidx.media3.session.MediaSessionService",
        "android.service.notification.NotificationListenerService",
        "android.service.quicksettings.action.QS_TILE",
        "android.service.wallpaper.WallpaperService",
        "android.service.voice.VoiceInteractionService",
        "android.service.autofill.AutofillService",
        "android.service.dreams.DreamService",
        "android.nfc.cardmanipulation.action.HOST_APDU_SERVICE",
        "android.nfc.cardemulation.action.HOST_APDU_SERVICE",
        "android.telecom.InCallService"
    )

    private val MESSAGING_MARKERS = listOf(
        "FirebaseMessagingService",
        "FcmMessagingService",
        "MessagingService"
    )

    private val JOB_MARKERS = listOf(
        "JobService",
        "JobIntentService",
        "SystemJobService",
        "SystemForegroundService",
        "WorkManager"
    )

    fun isInteractiveBindingService(permission: String?, actions: Set<String>): Boolean {
        if (permission != null && permission in INTERACTIVE_SERVICE_PERMISSIONS) return true
        return actions.any { it in INTERACTIVE_SERVICE_ACTIONS }
    }

    /**
     * Returns a human-readable reason when a BroadcastReceiver is a background wake-up channel:
     * it listens for boot, package-replaced or connectivity broadcasts, or it is exported.
     * Private receivers with unrelated filters (widgets, in-app actions, ...) stay enabled.
     */
    fun receiverWakeReason(exported: Boolean, actions: Set<String>): String? {
        val reasons = ArrayList<String>(2)
        val wakeActions = actions.filter { it in RECEIVER_WAKE_ACTIONS }.sorted()
        if (wakeActions.isNotEmpty()) {
            val labels = wakeActions.map { action ->
                when (action) {
                    BOOT_COMPLETED -> "BOOT_COMPLETED"
                    MY_PACKAGE_REPLACED -> "MY_PACKAGE_REPLACED"
                    CONNECTIVITY_CHANGE -> "CONNECTIVITY_CHANGE"
                    else -> action
                }
            }
            reasons += "Targets ${labels.joinToString(", ")}"
        }
        if (exported) {
            reasons += "Exported broadcast receiver"
        }
        return reasons.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /**
     * Returns a human-readable reason when a service is a background wake-up channel, or null
     * when it should stay enabled. Exported background services, Firebase messaging services and
     * JobService/WorkManager services are targeted.
     */
    fun serviceWakeReason(
        exported: Boolean,
        permission: String?,
        className: String,
        actions: Set<String>
    ): String? {
        if (isInteractiveBindingService(permission, actions)) return null
        val reasons = ArrayList<String>(3)
        if (FCM_ACTION in actions || MESSAGING_MARKERS.any { it in className }) {
            reasons += "Firebase / messaging service"
        }
        val jobByPermission = permission == BIND_JOB_SERVICE
        if (jobByPermission || JOB_MARKERS.any { it in className }) {
            reasons += "JobScheduler / WorkManager service"
        }
        if (exported) {
            reasons += "Exported background service"
        }
        return reasons.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
}
