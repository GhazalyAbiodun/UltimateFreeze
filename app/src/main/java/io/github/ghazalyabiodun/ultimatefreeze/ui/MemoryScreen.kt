package io.github.ghazalyabiodun.ultimatefreeze.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ghazalyabiodun.ultimatefreeze.system.KillPressure
import io.github.ghazalyabiodun.ultimatefreeze.system.ProcessImportance
import io.github.ghazalyabiodun.ultimatefreeze.system.RamStats
import io.github.ghazalyabiodun.ultimatefreeze.system.RunningApp
import io.github.ghazalyabiodun.ultimatefreeze.system.RunningProcess
import io.github.ghazalyabiodun.ultimatefreeze.system.RunningService
import io.github.ghazalyabiodun.ultimatefreeze.system.SystemSnapshot
import io.github.ghazalyabiodun.ultimatefreeze.system.SystemStatsParser
import io.github.ghazalyabiodun.ultimatefreeze.util.Formats
import java.util.Date
import java.util.Locale

private enum class MemoryAppFilter(val label: String) {
    ALL("All"),
    SERVICES("With services"),
    CACHED("Cached");

    fun matches(app: RunningApp): Boolean = when (this) {
        ALL -> true
        SERVICES -> app.services.isNotEmpty()
        CACHED -> app.cachedOnly
    }
}

private const val MAX_VISIBLE_SERVICES = 8

@Composable
fun MemoryScreen(
    viewModel: MainViewModel,
    bottomPadding: Dp,
    modifier: Modifier = Modifier
) {
    val state by viewModel.memoryState.collectAsStateWithLifecycle()

    // Polling only runs while this tab is resumed; switching tabs or leaving the app pauses and
    // disposes the effect, which stops the loop and releases the snapshot.
    LifecycleResumeEffect(viewModel) {
        viewModel.startMonitoring()
        onPauseOrDispose { viewModel.stopMonitoring() }
    }

    var selectedFilterName by rememberSaveable { mutableStateOf(MemoryAppFilter.ALL.name) }
    val selectedFilter = MemoryAppFilter.entries.firstOrNull { it.name == selectedFilterName }
        ?: MemoryAppFilter.ALL
    var expandedPackages by remember { mutableStateOf(emptySet<String>()) }

    val snapshot = state.snapshot
    val filteredApps = remember(snapshot, selectedFilter) {
        snapshot?.apps?.filter { selectedFilter.matches(it) }.orEmpty()
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 8.dp,
            bottom = bottomPadding + 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "memory-header") {
            MemoryHeader(
                snapshot = snapshot,
                error = state.error,
                loading = state.loading,
                refreshing = state.refreshing,
                onRefresh = viewModel::refreshMemory
            )
        }

        val error = state.error
        if (snapshot == null) {
            item(key = if (error != null) "memory-error" else "memory-loading") {
                if (error != null) {
                    MemoryErrorState(
                        message = error,
                        refreshing = state.refreshing,
                        onRetry = viewModel::refreshMemory
                    )
                } else {
                    MemoryLoadingState()
                }
            }
        } else {
            error?.let { message ->
                item(key = "memory-inline-error") {
                    InlineErrorBanner(
                        message = message,
                        refreshing = state.refreshing,
                        onRetry = viewModel::refreshMemory
                    )
                }
            }
            item(key = "ram") { RamCard(snapshot.ram) }
            item(key = "zram") { ZramCard(snapshot.ram) }
            item(key = "kill-threshold") { KillThresholdCard(snapshot) }
            item(key = "running-header") {
                RunningHeader(
                    appCount = snapshot.apps.size,
                    serviceCount = snapshot.totalServiceCount,
                    cachedCount = snapshot.apps.count { it.cachedOnly }
                )
            }
            item(key = "running-filters") {
                MemoryFilterRow(
                    selected = selectedFilter,
                    onSelect = { selectedFilterName = it.name }
                )
            }

            when {
                snapshot.apps.isEmpty() -> {
                    item(key = "running-empty") {
                        RunningEmptyCard(
                            title = "No app processes reported",
                            detail = "Android returned memory totals without per-app rows. Refresh in a few seconds or check that Shizuku is fully connected."
                        )
                    }
                }
                filteredApps.isEmpty() -> {
                    item(key = "running-filter-empty") {
                        val (title, detail) = when (selectedFilter) {
                            MemoryAppFilter.SERVICES ->
                                "No apps are running services right now" to
                                    "Active services start and stop between refreshes. Switch to All to see every running app process."
                            MemoryAppFilter.CACHED ->
                                "No cached apps right now" to
                                    "Cached background apps show up here after you leave them and Android keeps their process around for faster reopening."
                            MemoryAppFilter.ALL ->
                                "No running apps reported" to
                                    "Android did not return per-app process rows for this snapshot."
                        }
                        RunningEmptyCard(
                            title = title,
                            detail = detail,
                            actionLabel = if (selectedFilter == MemoryAppFilter.ALL) null else "Show all apps",
                            onAction = { selectedFilterName = MemoryAppFilter.ALL.name }
                        )
                    }
                }
                else -> {
                    items(
                        items = filteredApps,
                        key = { it.packageName }
                    ) { app ->
                        RunningAppCard(
                            app = app,
                            expanded = app.packageName in expandedPackages,
                            onToggle = {
                                expandedPackages = if (app.packageName in expandedPackages) {
                                    expandedPackages - app.packageName
                                } else {
                                    expandedPackages + app.packageName
                                }
                            }
                        )
                    }
                }
            }

            if (snapshot.nativeProcessCount > 0 || snapshot.nativePssKb > 0L) {
                item(key = "native-summary") {
                    NativeSummary(
                        nativeProcessCount = snapshot.nativeProcessCount,
                        nativePssKb = snapshot.nativePssKb
                    )
                }
            }
            item(key = "memory-footer") { MemoryFooter() }
        }
    }
}

@Composable
private fun MemoryHeader(
    snapshot: SystemSnapshot?,
    error: String?,
    loading: Boolean,
    refreshing: Boolean,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val timeFormatter = remember(context) { android.text.format.DateFormat.getTimeFormat(context) }
    val updatedAt = snapshot?.capturedAt?.takeIf { it > 0L }?.let { timestamp ->
        timeFormatter.format(Date(timestamp))
    }
    val subtitle = when {
        snapshot == null && error != null -> "No snapshot yet"
        snapshot == null -> "Reading live system stats…"
        error != null -> "Last updated ${updatedAt ?: "now"} · retrying automatically"
        else -> "Updated ${updatedAt ?: "now"} · auto-refresh"
    }
    val refreshEnabled = !refreshing && !loading

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = "Memory & processes",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                color = colors.onSurface
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(8.dp))
        IconButton(
            onClick = onRefresh,
            enabled = refreshEnabled,
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(colors.surfaceContainerHigh)
        ) {
            if (refreshing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = colors.primary
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Refresh memory stats",
                    tint = if (refreshEnabled) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun MemoryLoadingState() {
    val colors = MaterialTheme.colorScheme
    MetricCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CircularProgressIndicator(color = colors.primary)
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Reading live memory stats…",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Asking Android for RAM, ZRAM, kill limits and running processes.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                lineHeight = 17.sp
            )
        }
    }
}

@Composable
private fun MemoryErrorState(
    message: String,
    refreshing: Boolean,
    onRetry: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    MetricCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.errorContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = colors.onErrorContainer,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Memory stats unavailable",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                lineHeight = 17.sp
            )
            Spacer(Modifier.height(12.dp))
            FilledTonalButton(
                onClick = onRetry,
                enabled = !refreshing,
                shape = RoundedCornerShape(14.dp)
            ) {
                if (refreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = colors.primary
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (refreshing) "Retrying…" else "Retry",
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "It also retries automatically while this tab stays open.",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun InlineErrorBanner(
    message: String,
    refreshing: Boolean,
    onRetry: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = colors.errorContainer,
        border = BorderStroke(1.dp, colors.error.copy(alpha = 0.25f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = colors.onErrorContainer,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Showing the last snapshot",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.onErrorContainer
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onErrorContainer,
                    lineHeight = 16.sp
                )
            }
            Spacer(Modifier.width(4.dp))
            TextButton(
                onClick = onRetry,
                enabled = !refreshing,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = if (refreshing) "Retrying…" else "Retry",
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onErrorContainer
                )
            }
        }
    }
}

@Composable
private fun MetricCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            content = content
        )
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color? = null
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceVariant.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = valueColor ?: colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun FractionBar(
    fraction: Float,
    color: Color,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val clamped = fraction.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(50))
            .background(colors.surfaceVariant)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(clamped, 0f..1f) }
    ) {
        if (clamped > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(clamped)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(50))
                    .background(color)
            )
        }
    }
}

@Composable
private fun RamCard(ram: RamStats) {
    val colors = MaterialTheme.colorScheme
    val highUsage = ram.usedFraction >= 0.85f
    val accent = if (highUsage) colors.tertiary else colors.primary

    MetricCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("RAM")
                    if (highUsage) {
                        Spacer(Modifier.width(8.dp))
                        WarningBadge("High usage")
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${Formats.formatMemoryKb(ram.usedKb)} used of ${Formats.formatMemoryKb(ram.totalKb)}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = Formats.formatPercent(ram.usedFraction),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                color = if (highUsage) colors.tertiary else colors.onSurface
            )
        }
        Spacer(Modifier.height(10.dp))
        FractionBar(fraction = ram.usedFraction, color = accent)
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MetricTile(
                label = "Available",
                value = Formats.formatMemoryKb(ram.availableKb),
                modifier = Modifier.weight(1f)
            )
            MetricTile(
                label = "Free",
                value = if (ram.memFreeKb > 0L) Formats.formatMemoryKb(ram.memFreeKb) else "n/a",
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Available includes memory Android can reclaim from caches. Free is memory sitting completely idle right now.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            lineHeight = 17.sp
        )
    }
}

@Composable
private fun ZramCard(ram: RamStats) {
    val colors = MaterialTheme.colorScheme
    val ratio = ram.zramCompressionRatio
    val ratioText = if (ratio != null) String.format(Locale.US, "%.2f×", ratio) else "n/a"
    val swapAccent = if (ram.swapUsedFraction >= 0.85f) colors.tertiary else colors.secondary

    MetricCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SectionLabel("ZRAM")
                Spacer(Modifier.height(2.dp))
                Text(
                    text = when {
                        ram.hasZram ->
                            "${Formats.formatMemoryKb(ram.swapUsedKb)} used of ${Formats.formatMemoryKb(ram.swapTotalKb)} swap"
                        ram.swapTotalKb > 0L -> "Swap active · no ZRAM detail"
                        else -> "No ZRAM swap configured"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            if (ram.hasZram) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = Formats.formatPercent(ram.swapUsedFraction),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = swapAccent
                )
            }
        }

        if (ram.hasZram) {
            Spacer(Modifier.height(10.dp))
            FractionBar(fraction = ram.swapUsedFraction, color = swapAccent)
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricTile(
                    label = "Physical RAM",
                    value = Formats.formatMemoryKb(ram.zramPhysicalUsedKb),
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Free swap",
                    value = Formats.formatMemoryKb(ram.swapFreeKb),
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Compression",
                    value = ratioText,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "ZRAM keeps compressed swapped pages in RAM. Physical RAM is what those pages really occupy, so a higher ratio fits more swapped data into the same memory.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                lineHeight = 17.sp
            )
        } else if (ram.swapTotalKb > 0L) {
            Spacer(Modifier.height(10.dp))
            FractionBar(fraction = ram.swapUsedFraction, color = colors.secondary)
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricTile(
                    label = "Swap used",
                    value = Formats.formatMemoryKb(ram.swapUsedKb),
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "Free swap",
                    value = Formats.formatMemoryKb(ram.swapFreeKb),
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Swap is active, but this device does not report how much physical RAM ZRAM is using.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                lineHeight = 17.sp
            )
        } else {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "No swap space is configured, so Android cannot compress idle app pages into RAM. Background apps depend on physical RAM and the cached-app kill line below.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                lineHeight = 17.sp
            )
        }
    }
}

@Composable
private fun KillThresholdCard(snapshot: SystemSnapshot) {
    val colors = MaterialTheme.colorScheme
    val pressure = snapshot.killPressure
    val threshold = snapshot.killStartThresholdKb
    val accent = when (pressure) {
        KillPressure.NORMAL -> colors.secondary
        KillPressure.TIGHT -> colors.tertiary
        KillPressure.KILLING -> colors.error
        KillPressure.UNKNOWN -> colors.outline
    }
    val (badgeLabel, badgeContainer, badgeContent) = when (pressure) {
        KillPressure.NORMAL -> Triple("Normal", colors.secondaryContainer, colors.onSecondaryContainer)
        KillPressure.TIGHT -> Triple("Tight", colors.tertiaryContainer, colors.onTertiaryContainer)
        KillPressure.KILLING -> Triple("Killing", colors.errorContainer, colors.onErrorContainer)
        KillPressure.UNKNOWN -> Triple("Unavailable", colors.surfaceVariant, colors.onSurfaceVariant)
    }
    val ladder = snapshot.killLadder

    MetricCard {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                SectionLabel("Background kills")
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "When Android starts killing apps",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.width(8.dp))
            InfoBadge(
                text = badgeLabel,
                containerColor = badgeContainer,
                contentColor = badgeContent,
                dot = true
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Android kills cached background apps first, then moves down the ladder toward the app on screen as available memory drops. The marker on the bar is the first cached-app kill line; available RAM is free memory plus reclaimable cache, the same measure Android compares.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            lineHeight = 17.sp
        )
        Spacer(Modifier.height(12.dp))
        KillLineGauge(
            snapshot = snapshot,
            accent = accent,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MetricTile(
                label = "Available RAM",
                value = Formats.formatMemoryKb(snapshot.freeMemoryKb),
                modifier = Modifier.weight(1f)
            )
            MetricTile(
                label = "Kill line",
                value = threshold?.let { Formats.formatMemoryKb(it) } ?: "n/a",
                modifier = Modifier.weight(1f)
            )
            MetricTile(
                label = "Headroom",
                value = snapshot.freeHeadroomKb?.let { formatSignedMemoryKb(it) } ?: "n/a",
                modifier = Modifier.weight(1f),
                valueColor = if (pressure == KillPressure.UNKNOWN) colors.onSurface else accent
            )
        }

        if (ladder.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text(
                text = "KILL ORDER",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = colors.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            ladder.forEachIndexed { index, level ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (index == 0) accent else colors.outline)
                    )
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = SystemStatsParser.oomLevelLabel(level),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (index == 0) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (index == 0) "adj ${level.adj} · first to be killed" else "adj ${level.adj}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = Formats.formatMemoryKb(level.thresholdKb),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface
                    )
                }
            }
        }

        val memoryInfo = snapshot.androidMemory
        if (memoryInfo.lowMemoryThresholdKb > 0L) {
            val flagged = memoryInfo.lowMemory
            Spacer(Modifier.height(10.dp))
            Surface(
                color = if (flagged) colors.errorContainer else colors.surfaceVariant.copy(alpha = 0.55f),
                shape = RoundedCornerShape(14.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (flagged) Icons.Default.Warning else Icons.Default.Info,
                        contentDescription = null,
                        tint = if (flagged) colors.onErrorContainer else colors.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "ActivityManager low-memory line",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (flagged) colors.onErrorContainer else colors.onSurface
                        )
                        Text(
                            text = "${Formats.formatMemoryKb(memoryInfo.lowMemoryThresholdKb)} · " +
                                if (flagged) "flagged right now" else "not flagged",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (flagged) colors.onErrorContainer else colors.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(15.dp)
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = "Ultimate Freeze can stop managed apps earlier when you leave them, so this line only estimates when Android itself starts killing cached background apps.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                lineHeight = 17.sp
            )
        }
    }
}

@Composable
private fun KillLineGauge(
    snapshot: SystemSnapshot,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val totalKb = snapshot.ram.totalKb.coerceAtLeast(1L)
    val freeFraction = (snapshot.freeMemoryKb.toFloat() / totalKb.toFloat()).coerceIn(0f, 1f)
    val thresholdKb = snapshot.killStartThresholdKb
    val thresholdFraction = ((thresholdKb?.toFloat() ?: 0f) / totalKb.toFloat()).coerceIn(0f, 1f)
    val description = buildString {
        append("Available RAM ")
        append(Formats.formatMemoryKb(snapshot.freeMemoryKb))
        append(" of ")
        append(Formats.formatMemoryKb(totalKb))
        if (thresholdKb != null) {
            append(", kill line at ")
            append(Formats.formatMemoryKb(thresholdKb))
        }
    }
    val trackColor = colors.surfaceVariant
    val markerColor = colors.onSurface

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(22.dp)
            .semantics { contentDescription = description }
    ) {
        val barHeight = 10.dp.toPx()
        val top = (size.height - barHeight) / 2f
        val corner = CornerRadius(barHeight / 2f, barHeight / 2f)
        drawRoundRect(
            color = trackColor,
            topLeft = Offset(0f, top),
            size = Size(size.width, barHeight),
            cornerRadius = corner
        )
        if (freeFraction > 0f) {
            val fillWidth = (size.width * freeFraction).coerceAtLeast(barHeight).coerceAtMost(size.width)
            drawRoundRect(
                color = accent,
                topLeft = Offset(0f, top),
                size = Size(fillWidth, barHeight),
                cornerRadius = corner
            )
        }
        if (thresholdKb != null) {
            val stroke = 2.dp.toPx()
            val x = (size.width * thresholdFraction).coerceIn(stroke, (size.width - stroke).coerceAtLeast(stroke))
            drawLine(
                color = markerColor,
                start = Offset(x, top - 4.dp.toPx()),
                end = Offset(x, top + barHeight + 4.dp.toPx()),
                strokeWidth = stroke
            )
        }
    }
}

@Composable
private fun RunningHeader(
    appCount: Int,
    serviceCount: Int,
    cachedCount: Int
) {
    val appsText = if (appCount == 1) "1 app" else "$appCount apps"
    val servicesText = if (serviceCount == 1) "1 service" else "$serviceCount services"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp)
    ) {
        SectionLabel("Running apps & services")
        Spacer(Modifier.height(3.dp))
        Text(
            text = "$appsText · $servicesText · $cachedCount cached",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun MemoryFilterRow(
    selected: MemoryAppFilter,
    onSelect: (MemoryAppFilter) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MemoryAppFilter.entries.forEach { option ->
            val isSelected = selected == option
            FilterChip(
                selected = isSelected,
                onClick = { onSelect(option) },
                label = {
                    Text(
                        text = option.label,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                },
                leadingIcon = if (isSelected) {
                    {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                } else {
                    null
                },
                shape = RoundedCornerShape(50),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = colors.primaryContainer,
                    selectedLabelColor = colors.onPrimaryContainer,
                    selectedLeadingIconColor = colors.onPrimaryContainer
                )
            )
        }
    }
}

@Composable
private fun RunningEmptyCard(
    title: String,
    detail: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = colors.surfaceContainer,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                lineHeight = 17.sp
            )
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = onAction) {
                    Text(text = actionLabel, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RunningAppCard(
    app: RunningApp,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val label = rememberAppLabel(app.packageName)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(
                        onClickLabel = if (expanded) "Hide details" else "Show details",
                        role = Role.Button,
                        onClick = onToggle
                    )
                    .semantics {
                        stateDescription = if (expanded) "Expanded" else "Collapsed"
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppIcon(
                    packageName = app.packageName,
                    label = label,
                    size = 44.dp
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = app.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = if (app.processes.isEmpty()) "No process" else Formats.formatMemoryKb(app.totalPssKb),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                        maxLines = 1
                    )
                    Text(
                        text = if (app.totalSwapPssKb > 0L) {
                            "swap ${Formats.formatMemoryKb(app.totalSwapPssKb)}"
                        } else {
                            "no swap"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }

            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, start = 56.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ImportanceBadge(app.importance)
                if (app.processCount > 1) {
                    NeutralBadge("${app.processCount} processes")
                }
                if (app.serviceCount > 0) {
                    NeutralBadge(
                        if (app.serviceCount == 1) "1 service" else "${app.serviceCount} services"
                    )
                }
                if (app.foregroundServiceCount > 0) {
                    InfoBadge(
                        text = if (app.foregroundServiceCount == 1) {
                            "1 foreground service"
                        } else {
                            "${app.foregroundServiceCount} foreground services"
                        },
                        containerColor = colors.primaryContainer,
                        contentColor = colors.onPrimaryContainer
                    )
                }
            }

            if (expanded) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = colors.surfaceContainerLow,
                    border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (app.processes.isNotEmpty()) {
                            DetailHeading(
                                if (app.processCount == 1) "PROCESS" else "PROCESSES (${app.processCount})"
                            )
                            app.processes.forEach { process ->
                                ProcessRow(process)
                            }
                        }
                        if (app.services.isNotEmpty()) {
                            DetailHeading(
                                if (app.serviceCount == 1) "SERVICE (1)" else "SERVICES (${app.serviceCount})"
                            )
                            app.services.take(MAX_VISIBLE_SERVICES).forEach { service ->
                                ServiceRow(service)
                            }
                            if (app.serviceCount > MAX_VISIBLE_SERVICES) {
                                Text(
                                    text = "+${app.serviceCount - MAX_VISIBLE_SERVICES} more services",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportanceBadge(importance: ProcessImportance) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (importance) {
        ProcessImportance.FOREGROUND -> colors.primaryContainer to colors.onPrimaryContainer
        ProcessImportance.VISIBLE, ProcessImportance.PERCEPTIBLE ->
            colors.secondaryContainer to colors.onSecondaryContainer
        else -> colors.surfaceVariant to colors.onSurfaceVariant
    }
    InfoBadge(
        text = importance.label,
        containerColor = container,
        contentColor = content,
        dot = true
    )
}

@Composable
private fun DetailHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun ProcessRow(process: RunningProcess) {
    val colors = MaterialTheme.colorScheme
    val adj = process.oomAdj?.let { it.toString() } ?: "n/a"
    val state = process.stateCode ?: process.category?.uppercase(Locale.US) ?: "n/a"
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = process.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = "PID ${process.pid} · adj $adj · state $state",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                lineHeight = 15.sp
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = "PSS ${Formats.formatMemoryKb(process.pssKb)}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                maxLines = 1
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = "swap ${Formats.formatMemoryKb(process.swapPssKb)}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ServiceRow(service: RunningService) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (service.isForeground) colors.primary else colors.outline)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = service.simpleName,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (service.isForeground) {
            Spacer(Modifier.width(6.dp))
            InfoBadge(
                text = "Foreground",
                containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer
            )
        }
    }
}

@Composable
private fun NativeSummary(
    nativeProcessCount: Int,
    nativePssKb: Long
) {
    val colors = MaterialTheme.colorScheme
    val processesText = if (nativeProcessCount == 1) {
        "1 native system process"
    } else {
        "$nativeProcessCount native system processes"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Icons.Default.Info,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(15.dp)
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = "$processesText use ${Formats.formatMemoryKb(nativePssKb)} PSS in total. They are summarized as one figure because Android does not track them as apps.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            lineHeight = 17.sp
        )
    }
}

@Composable
private fun MemoryFooter() {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Icons.Default.Info,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(15.dp)
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = "Read live through Shizuku from Android's own meminfo, ActivityManager and OOM limits. Refreshing stops as soon as you leave this tab or put Ultimate Freeze in the background.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            lineHeight = 17.sp
        )
    }
}

@Composable
private fun rememberAppLabel(packageName: String): String {
    val context = LocalContext.current
    return remember(packageName, context) {
        runCatching {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            context.packageManager.getApplicationLabel(info).toString()
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: packageName
    }
}

private fun formatSignedMemoryKb(kb: Long): String =
    if (kb < 0L) "-${Formats.formatMemoryKb(-kb)}" else Formats.formatMemoryKb(kb)
