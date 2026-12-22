package io.github.ghazalyabiodun.ultimatefreeze.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivilegedCommandPolicyTest {

    @Test
    fun acceptsWellFormedThirdPartyPackages() {
        assertTrue(PrivilegedCommandPolicy.isValidPackage("com.example.app"))
        assertTrue(PrivilegedCommandPolicy.isValidPackage("io.github.ghazalyabiodun.ultimatefreeze"))
        assertTrue(PrivilegedCommandPolicy.isValidPackage("com.example.app_v2.debug"))
    }

    @Test
    fun rejectsMalformedPackagesAndTheFrameworkPackage() {
        assertFalse(PrivilegedCommandPolicy.isValidPackage(""))
        assertFalse(PrivilegedCommandPolicy.isValidPackage("single"))
        assertFalse(PrivilegedCommandPolicy.isValidPackage("android"))
        assertFalse(PrivilegedCommandPolicy.isValidPackage("com..bad"))
        assertFalse(PrivilegedCommandPolicy.isValidPackage("com.example.app; rm -rf /"))
        assertFalse(PrivilegedCommandPolicy.isValidPackage("com.example.app pkg"))
        assertFalse(PrivilegedCommandPolicy.isValidPackage("1com.example.app"))
        assertFalse(PrivilegedCommandPolicy.isValidPackage("com.example.app/"))
        assertFalse(PrivilegedCommandPolicy.isValidPackage("com.example.'app'"))
    }

    @Test
    fun acceptsFullyQualifiedReceiversAndServicesInsideThePackage() {
        assertTrue(
            PrivilegedCommandPolicy.isValidComponent(
                "com.example.app",
                "com.example.app/com.example.app.BootReceiver"
            )
        )
        assertTrue(
            PrivilegedCommandPolicy.isValidComponent(
                "com.example.app",
                "com.example.app/com.example.app.push.PushService"
            )
        )
        assertTrue(
            PrivilegedCommandPolicy.isValidComponent(
                "com.example.app",
                "com.example.app/com.example.app.Outer\$InnerWorker"
            )
        )
    }

    @Test
    fun rejectsShorthandForeignAndInjectedComponents() {
        val pkg = "com.example.app"
        val rejected = listOf(
            "",
            "com.example.app",
            "com.example.app/",
            "com.example.app/.BootReceiver",
            "com.example.app/BootReceiver",
            "com.other.app/com.example.app.BootReceiver",
            "com.example.app/com.other.app.BootReceiver",
            "com.example.app/com.example.app.Evil/Extra",
            "com.example.app/com.example.app.BootReceiver; rm -rf /",
            "com.example.app/com.example.app.Boot Receiver",
            "com.example.app/com.example.app.BootReceiver && reboot",
            "com.example.app/com.example.app../Receiver",
            "com.example.app/com.example.app.'Receiver'",
            "com.android.systemui/com.android.systemui.SomeReceiver"
        )
        rejected.forEach { component ->
            assertFalse("Expected rejection for: $component", PrivilegedCommandPolicy.isValidComponent(pkg, component))
        }
    }

    @Test
    fun rejectsComponentsWhenPackageIsInvalidOrFramework() {
        assertFalse(
            PrivilegedCommandPolicy.isValidComponent(
                "android",
                "android/android.app.SomeReceiver"
            )
        )
        assertFalse(
            PrivilegedCommandPolicy.isValidComponent(
                "android/com.android.server.SomeReceiver",
                "android/com.android.server.SomeReceiver"
            )
        )
        assertFalse(
            PrivilegedCommandPolicy.isValidComponent(
                "com.example.app;reboot",
                "com.example.app;reboot/com.example.app;reboot.Receiver"
            )
        )
    }

    @Test
    fun shellQuoteWrapsValuesAndEscapesSingleQuotes() {
        assertEquals("'com.example.app'", PrivilegedCommandPolicy.quote("com.example.app"))
        assertEquals("'a b'", PrivilegedCommandPolicy.quote("a b"))
        assertEquals("'a'\\''b'", PrivilegedCommandPolicy.quote("a'b"))
        assertEquals("'x'\\''y'\\''z'", PrivilegedCommandPolicy.quote("x'y'z"))
    }
}
