package io.github.ghazalyabiodun.ultimatefreeze.util

import io.github.ghazalyabiodun.ultimatefreeze.data.InstalledApp
import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppConfig
import java.util.Locale

enum class AppFilter { ALL, USER, SYSTEM, MANAGED }

object AppFilters {
    /** Pure predicate behind the search field and the All / User / System / Managed chips. */
    fun matches(
        app: InstalledApp,
        config: ManagedAppConfig?,
        query: String,
        filter: AppFilter
    ): Boolean {
        val managed = config?.enabled == true
        val passesFilter = when (filter) {
            AppFilter.ALL -> true
            AppFilter.USER -> !app.isSystem
            AppFilter.SYSTEM -> app.isSystem
            AppFilter.MANAGED -> managed
        }
        if (!passesFilter) return false

        val needle = query.trim().lowercase(Locale.ROOT)
        if (needle.isEmpty()) return true
        return app.label.lowercase(Locale.ROOT).contains(needle) ||
            app.packageName.lowercase(Locale.ROOT).contains(needle)
    }
}
