package io.github.ghazalyabiodun.ultimatefreeze.util

import io.github.ghazalyabiodun.ultimatefreeze.data.InstalledApp
import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppFiltersTest {

    private val chat = InstalledApp(
        packageName = "com.chatly.app",
        label = "Chatly",
        isSystem = false,
        isCritical = false,
        isProtected = false,
        isHomeApp = false
    )
    private val settings = InstalledApp(
        packageName = "com.android.settings",
        label = "System Settings",
        isSystem = true,
        isCritical = false,
        isProtected = false,
        isHomeApp = false
    )
    private val protectedFramework = InstalledApp(
        packageName = "android",
        label = "Android System",
        isSystem = true,
        isCritical = true,
        isProtected = true,
        isHomeApp = false
    )
    private val chatConfig = ManagedAppConfig(packageName = "com.chatly.app", enabled = true)
    private val disabledConfig = ManagedAppConfig(packageName = "com.chatly.app", enabled = false)

    @Test
    fun allFilterMatchesEveryAppWithoutAQuery() {
        assertTrue(AppFilters.matches(chat, null, "", AppFilter.ALL))
        assertTrue(AppFilters.matches(settings, null, "   ", AppFilter.ALL))
        assertTrue(AppFilters.matches(protectedFramework, null, "", AppFilter.ALL))
    }

    @Test
    fun userFilterExcludesSystemApps() {
        assertTrue(AppFilters.matches(chat, null, "", AppFilter.USER))
        assertFalse(AppFilters.matches(settings, null, "", AppFilter.USER))
        assertFalse(AppFilters.matches(protectedFramework, null, "", AppFilter.USER))
    }

    @Test
    fun systemFilterIncludesSystemAndCoreApps() {
        assertFalse(AppFilters.matches(chat, null, "", AppFilter.SYSTEM))
        assertTrue(AppFilters.matches(settings, null, "", AppFilter.SYSTEM))
        assertTrue(AppFilters.matches(protectedFramework, null, "", AppFilter.SYSTEM))
    }

    @Test
    fun managedFilterRequiresEnabledConfiguration() {
        assertTrue(AppFilters.matches(chat, chatConfig, "", AppFilter.MANAGED))
        assertFalse(AppFilters.matches(chat, disabledConfig, "", AppFilter.MANAGED))
        assertFalse(AppFilters.matches(chat, null, "", AppFilter.MANAGED))
        assertFalse(AppFilters.matches(settings, null, "", AppFilter.MANAGED))
    }

    @Test
    fun searchMatchesLabelOrPackageCaseInsensitively() {
        assertTrue(AppFilters.matches(chat, null, "chat", AppFilter.ALL))
        assertTrue(AppFilters.matches(chat, null, "CHATLY", AppFilter.ALL))
        assertTrue(AppFilters.matches(chat, null, "chatly.ap", AppFilter.ALL))
        assertTrue(AppFilters.matches(settings, null, "  settings  ", AppFilter.ALL))
        assertTrue(AppFilters.matches(settings, null, "ANDROID.SETTINGS", AppFilter.ALL))
        assertFalse(AppFilters.matches(chat, null, "settings", AppFilter.ALL))
        assertFalse(AppFilters.matches(settings, null, "chatly", AppFilter.ALL))
    }

    @Test
    fun searchAndFilterAreCombined() {
        assertTrue(AppFilters.matches(chat, chatConfig, "chat", AppFilter.MANAGED))
        assertFalse(AppFilters.matches(chat, disabledConfig, "chat", AppFilter.MANAGED))
        assertFalse(AppFilters.matches(chat, chatConfig, "android", AppFilter.MANAGED))
        assertTrue(AppFilters.matches(settings, null, "android", AppFilter.SYSTEM))
        assertFalse(AppFilters.matches(settings, null, "android", AppFilter.USER))
    }
}
