package io.github.ghazalyabiodun.ultimatefreeze.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeComponentPolicyTest {

    @Test
    fun plainNonExportedServiceIsLeftEnabled() {
        assertNull(
            WakeComponentPolicy.serviceWakeReason(
                exported = false,
                permission = null,
                className = "com.example.app.SyncService",
                actions = emptySet()
            )
        )
    }

    @Test
    fun exportedServicesAreTargeted() {
        val reason = WakeComponentPolicy.serviceWakeReason(
            exported = true,
            permission = null,
            className = "com.example.app.SyncService",
            actions = emptySet()
        )
        assertNotNull(reason)
        assertTrue(reason!!.contains("Exported"))
    }

    @Test
    fun firebaseMessagingActionAndClassMarkersAreTargeted() {
        val byAction = WakeComponentPolicy.serviceWakeReason(
            exported = false,
            permission = null,
            className = "com.example.app.PushService",
            actions = setOf(WakeComponentPolicy.FCM_ACTION)
        )
        assertNotNull(byAction)
        assertTrue(byAction!!.contains("Firebase"))

        val byClass = WakeComponentPolicy.serviceWakeReason(
            exported = false,
            permission = null,
            className = "com.example.app.MyFirebaseMessagingService",
            actions = emptySet()
        )
        assertNotNull(byClass)
        assertTrue(byClass!!.contains("Firebase"))
    }

    @Test
    fun jobServicePermissionAndNameMarkersAreTargeted() {
        val byPermission = WakeComponentPolicy.serviceWakeReason(
            exported = false,
            permission = WakeComponentPolicy.BIND_JOB_SERVICE,
            className = "com.example.app.BackgroundWorker",
            actions = emptySet()
        )
        assertNotNull(byPermission)
        assertTrue(byPermission!!.contains("JobScheduler"))

        val byClass = WakeComponentPolicy.serviceWakeReason(
            exported = false,
            permission = null,
            className = "com.example.app.SyncJobService",
            actions = emptySet()
        )
        assertNotNull(byClass)
        assertTrue(byClass!!.contains("JobScheduler"))
    }

    @Test
    fun combinedReasonsAreListedTogether() {
        val reason = WakeComponentPolicy.serviceWakeReason(
            exported = true,
            permission = WakeComponentPolicy.BIND_JOB_SERVICE,
            className = "com.example.app.SyncFirebaseMessagingService",
            actions = setOf(WakeComponentPolicy.FCM_ACTION)
        )
        assertNotNull(reason)
        assertTrue(reason!!.contains("Firebase"))
        assertTrue(reason.contains("JobScheduler"))
        assertTrue(reason.contains("Exported"))
    }

    @Test
    fun interactiveBindingServicesAreNeverTargeted() {
        val interactivePermissions = listOf(
            "android.permission.BIND_INPUT_METHOD",
            "android.permission.BIND_ACCESSIBILITY_SERVICE",
            "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
            "android.permission.BIND_QUICK_SETTINGS_TILE",
            "android.permission.BIND_VPN_SERVICE",
            "android.permission.BIND_WALLPAPER",
            "android.permission.BIND_VOICE_INTERACTION",
            "android.permission.BIND_AUTOFILL_SERVICE",
            "android.permission.BIND_MEDIA_BROWSER_SERVICE",
            "android.permission.BIND_DEVICE_ADMIN"
        )
        interactivePermissions.forEach { permission ->
            assertTrue(WakeComponentPolicy.isInteractiveBindingService(permission, emptySet()))
            assertNull(
                "Expected $permission to be skipped",
                WakeComponentPolicy.serviceWakeReason(
                    exported = true,
                    permission = permission,
                    className = "com.example.app.MyFirebaseMessagingService",
                    actions = setOf(WakeComponentPolicy.FCM_ACTION)
                )
            )
        }
    }

    @Test
    fun interactiveServiceActionsAreRecognised() {
        listOf(
            "android.media.browse.MediaBrowserService",
            "android.service.notification.NotificationListenerService",
            "android.service.quicksettings.action.QS_TILE",
            "android.service.wallpaper.WallpaperService",
            "android.service.voice.VoiceInteractionService",
            "android.service.autofill.AutofillService"
        ).forEach { action ->
            assertTrue(WakeComponentPolicy.isInteractiveBindingService(null, setOf(action)))
            assertNull(
                WakeComponentPolicy.serviceWakeReason(
                    exported = true,
                    permission = null,
                    className = "com.example.app.SomeService",
                    actions = setOf(action)
                )
            )
        }
    }

    @Test
    fun nonInteractivePermissionDoesNotSuppressExportedReason() {
        val reason = WakeComponentPolicy.serviceWakeReason(
            exported = true,
            permission = "com.example.permission.BIND_SOMETHING",
            className = "com.example.app.SyncService",
            actions = emptySet()
        )
        assertNotNull(reason)
        assertFalse(reason!!.contains("Firebase"))
    }

    @Test
    fun privateReceiverWithUnrelatedFilterIsLeftEnabled() {
        assertNull(
            WakeComponentPolicy.receiverWakeReason(
                exported = false,
                actions = setOf("com.example.app.INTERNAL_ACTION")
            )
        )
        assertNull(WakeComponentPolicy.receiverWakeReason(exported = false, actions = emptySet()))
    }

    @Test
    fun receiversForBootPackageReplacedAndConnectivityAreTargeted() {
        val boot = WakeComponentPolicy.receiverWakeReason(
            exported = false,
            actions = setOf(WakeComponentPolicy.BOOT_COMPLETED)
        )
        assertNotNull(boot)
        assertTrue(boot!!.contains("BOOT_COMPLETED"))

        val replaced = WakeComponentPolicy.receiverWakeReason(
            exported = false,
            actions = setOf(WakeComponentPolicy.MY_PACKAGE_REPLACED)
        )
        assertNotNull(replaced)
        assertTrue(replaced!!.contains("MY_PACKAGE_REPLACED"))

        val connectivity = WakeComponentPolicy.receiverWakeReason(
            exported = false,
            actions = setOf(WakeComponentPolicy.CONNECTIVITY_CHANGE)
        )
        assertNotNull(connectivity)
        assertTrue(connectivity!!.contains("CONNECTIVITY_CHANGE"))
    }

    @Test
    fun exportedReceiverIsTargetedEvenWithoutWakeActions() {
        val reason = WakeComponentPolicy.receiverWakeReason(
            exported = true,
            actions = setOf("com.example.app.INTERNAL_ACTION")
        )
        assertNotNull(reason)
        assertTrue(reason!!.contains("Exported"))
        assertFalse(reason.contains("BOOT_COMPLETED"))
    }

    @Test
    fun receiverReasonsAreCombinedAndSorted() {
        val reason = WakeComponentPolicy.receiverWakeReason(
            exported = true,
            actions = setOf(
                WakeComponentPolicy.CONNECTIVITY_CHANGE,
                WakeComponentPolicy.BOOT_COMPLETED
            )
        )
        assertNotNull(reason)
        assertTrue(reason!!.contains("BOOT_COMPLETED, CONNECTIVITY_CHANGE"))
        assertTrue(reason.contains("Exported"))
    }
}
