package io.github.ghazalyabiodun.ultimatefreeze.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ghazalyabiodun.ultimatefreeze.R
import io.github.ghazalyabiodun.ultimatefreeze.data.InstalledApp
import io.github.ghazalyabiodun.ultimatefreeze.data.InstalledAppLoader
import io.github.ghazalyabiodun.ultimatefreeze.shizuku.ShizukuStatus
import io.github.ghazalyabiodun.ultimatefreeze.ui.theme.UfBrand
import io.github.ghazalyabiodun.ultimatefreeze.util.AppFilter
import io.github.ghazalyabiodun.ultimatefreeze.util.Formats
import kotlinx.coroutines.flow.collectLatest

private enum class MainTab(val label: String) {
    APPS("Apps"),
    MEMORY("Memory")
}

private val MAIN_TABS = listOf(MainTab.APPS, MainTab.MEMORY)

@Composable
fun MainScreen(viewModel: MainViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedTabIndex by rememberSaveable { mutableStateOf(0) }
    val selectedTab = MAIN_TABS[selectedTabIndex.coerceIn(0, MAIN_TABS.lastIndex)]
    BackHandler(enabled = selectedTab == MainTab.MEMORY) {
        selectedTabIndex = MAIN_TABS.indexOf(MainTab.APPS)
    }

    var pendingConfirm by remember { mutableStateOf<InstalledApp?>(null) }
    var protectedInfo by remember { mutableStateOf<AppListItem?>(null) }
    var selectedPackage by rememberSaveable { mutableStateOf<String?>(null) }

    val sheetItem = selectedPackage?.let { pkg ->
        uiState.items.firstOrNull { it.app.packageName == pkg }
    }
    val sheetConfig = sheetItem?.config?.takeIf { it.enabled }

    LaunchedEffect(selectedPackage, sheetConfig, sheetItem) {
        if (selectedPackage != null && (sheetItem == null || sheetConfig == null)) {
            selectedPackage = null
        }
    }

    LaunchedEffect(viewModel, snackbarHostState) {
        viewModel.messages.collectLatest { message ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = message.text,
                withDismissAction = true,
                duration = if (message.isError) SnackbarDuration.Long else SnackbarDuration.Short
            )
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    shape = RoundedCornerShape(16.dp),
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    actionColor = MaterialTheme.colorScheme.inversePrimary
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
        ) {
            MainTabBar(
                selected = selectedTab,
                onSelect = { tab -> selectedTabIndex = MAIN_TABS.indexOf(tab) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 2.dp)
            )
            when (selectedTab) {
                MainTab.APPS -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = innerPadding.calculateBottomPadding() + 24.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item(key = "hero") {
                            ShizukuHeroCard(
                                shizuku = uiState.shizuku,
                                onAction = viewModel::onShizukuAction
                            )
                        }
                        item(key = "detector") {
                            ExitDetectorCard(
                                enabled = uiState.accessibilityEnabled,
                                onOpenSettings = viewModel::openAccessibilitySettings
                            )
                        }
                        item(key = "stats") {
                            StatsRow(
                                managed = uiState.managedCount,
                                frozen = uiState.frozenCount,
                                inGrace = uiState.inGraceCount
                            )
                        }
                        item(key = "search") {
                            SearchField(
                                query = uiState.query,
                                onQueryChange = viewModel::setQuery
                            )
                        }
                        item(key = "filters") {
                            FilterChipRow(
                                selected = uiState.filter,
                                onSelect = viewModel::setFilter
                            )
                        }

                        when {
                            uiState.loadingApps && uiState.totalCount == 0 -> {
                                item(key = "loading") { LoadingState() }
                            }
                            uiState.items.isEmpty() -> {
                                item(key = "empty") {
                                    EmptyState(
                                        query = uiState.query,
                                        filter = uiState.filter,
                                        totalCount = uiState.totalCount,
                                        onClear = {
                                            viewModel.setQuery("")
                                            viewModel.setFilter(AppFilter.ALL)
                                        }
                                    )
                                }
                            }
                            else -> {
                                item(key = "list-header") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        SectionLabel(text = "Apps", modifier = Modifier.weight(1f))
                                        Text(
                                            text = "Showing ${uiState.items.size} of ${uiState.totalCount}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                items(
                                    items = uiState.items,
                                    key = { it.app.packageName }
                                ) { item ->
                                    AppCard(
                                        item = item,
                                        onToggle = { checked ->
                                            val app = item.app
                                            when {
                                                app.isProtected -> protectedInfo = item
                                                checked && (app.isCritical || app.isSystem) -> pendingConfirm = app
                                                else -> viewModel.setAppEnabled(app.packageName, checked)
                                            }
                                        },
                                        onConfigure = { selectedPackage = item.app.packageName },
                                        onProtectedClick = { protectedInfo = item }
                                    )
                                }
                                item(key = "footer") { SafetyFooter() }
                            }
                        }
                    }
                }
                MainTab.MEMORY -> {
                    MemoryScreen(
                        viewModel = viewModel,
                        bottomPadding = innerPadding.calculateBottomPadding(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }
        }
    }

    pendingConfirm?.let { app ->
        EnableConfirmDialog(
            app = app,
            onConfirm = {
                pendingConfirm = null
                viewModel.setAppEnabled(app.packageName, true)
            },
            onDismiss = { pendingConfirm = null }
        )
    }

    protectedInfo?.let { item ->
        ProtectedAppDialog(
            app = item.app,
            onDismiss = { protectedInfo = null }
        )
    }

    if (sheetItem != null && sheetConfig != null) {
        AppConfigSheet(
            item = sheetItem,
            config = sheetConfig,
            onDismiss = { selectedPackage = null },
            onGraceChange = { viewModel.setGrace(sheetItem.app.packageName, it) },
            onHardLockChange = { viewModel.setHardLockBackground(sheetItem.app.packageName, it) },
            onDisableWakeComponentsChange = {
                viewModel.setDisableWakeComponents(sheetItem.app.packageName, it)
            },
            onKeepComponentsDisabledWhileClosedOnlyChange = {
                viewModel.setKeepComponentsDisabledWhileClosedOnly(sheetItem.app.packageName, it)
            },
            onLockNow = {
                viewModel.lockNow(sheetItem.app.packageName)
                selectedPackage = null
            },
            onTurnOff = {
                viewModel.turnOffAndRestore(sheetItem.app.packageName)
                selectedPackage = null
            }
        )
    }
}

@Composable
private fun MainTabBar(
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            MAIN_TABS.forEach { tab ->
                val isSelected = tab == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isSelected) colors.primary else Color.Transparent)
                        .selectable(
                            selected = isSelected,
                            onClick = { onSelect(tab) },
                            role = Role.Tab
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) colors.onPrimary else colors.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ShizukuHeroCard(
    shizuku: ShizukuUiState,
    onAction: () -> Unit
) {
    val state = shizuku.state
    val status = state.status
    val title = status.label

    val subtitle = when (status) {
        ShizukuStatus.NOT_RUNNING -> if (shizuku.installed) {
            "Shizuku is not running. Start it from the Shizuku app to unlock the 3-layer stop engine."
        } else {
            "Shizuku is not installed. Set it up to unlock the 3-layer stop engine."
        }
        ShizukuStatus.RUNNING ->
            "Shizuku is running. Grant Ultimate Freeze access to connect the privileged service."
        ShizukuStatus.PERMISSION_GRANTED -> when {
            state.serviceConnected -> "Privileged service online" +
                (state.version?.let { " · Shizuku v$it" } ?: "") +
                ". Your 3-layer stop engine is ready."
            state.serviceConnecting -> "Permission granted. Connecting to the privileged service…"
            else -> state.lastError
                ?: "Permission granted. Waiting for the privileged service to connect…"
        }
    }

    val (pillText, pillColor) = when {
        state.engineReady -> "READY" to UfBrand.TealSoft
        status == ShizukuStatus.PERMISSION_GRANTED && state.serviceConnecting ->
            "CONNECTING" to UfBrand.AmberLight
        status == ShizukuStatus.PERMISSION_GRANTED -> "WAITING" to UfBrand.AmberLight
        status == ShizukuStatus.RUNNING -> "PERMISSION" to UfBrand.AmberLight
        else -> "OFFLINE" to UfBrand.Rose
    }

    val heroIcon: ImageVector = when {
        state.engineReady -> Icons.Default.CheckCircle
        status == ShizukuStatus.PERMISSION_GRANTED && !state.serviceConnecting -> Icons.Default.Warning
        status == ShizukuStatus.PERMISSION_GRANTED -> Icons.Default.Refresh
        status == ShizukuStatus.RUNNING -> Icons.Default.Lock
        else -> Icons.Default.Warning
    }

    val buttonLabel: String = when (status) {
        ShizukuStatus.NOT_RUNNING -> if (shizuku.installed) "Open Shizuku" else "Set up Shizuku"
        ShizukuStatus.RUNNING -> "Grant permission"
        ShizukuStatus.PERMISSION_GRANTED -> when {
            state.serviceConnected -> "Refresh"
            state.serviceConnecting -> "Connecting…"
            else -> "Reconnect"
        }
    }
    val buttonIcon: ImageVector = when (status) {
        ShizukuStatus.NOT_RUNNING ->
            if (shizuku.installed) Icons.Default.ArrowForward else Icons.Default.Settings
        ShizukuStatus.RUNNING -> Icons.Default.Lock
        ShizukuStatus.PERMISSION_GRANTED -> Icons.Default.Refresh
    }
    val buttonEnabled = !(status == ShizukuStatus.PERMISSION_GRANTED && state.serviceConnecting)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(UfBrand.HeroGradient))
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawCircle(
                color = Color.White.copy(alpha = 0.06f),
                radius = size.minDimension * 0.58f,
                center = Offset(size.width * 0.94f, size.height * 0.06f)
            )
            drawCircle(
                color = UfBrand.TealBright.copy(alpha = 0.16f),
                radius = size.minDimension * 0.4f,
                center = Offset(size.width * 0.8f, size.height * 1.06f)
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.08f),
                radius = size.minDimension * 0.44f,
                center = Offset(size.width * 0.92f, size.height * 0.46f),
                style = Stroke(width = 1.5.dp.toPx())
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_snowflake),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(9.dp))
                    Column {
                        Text(
                            text = "ULTIMATE FREEZE",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.1.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "3-layer stop engine",
                            color = Color.White.copy(alpha = 0.84f),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    color = Color.White.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(50)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(pillColor)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = pillText,
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = heroIcon,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(25.dp)
                    )
                }
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "SHIZUKU STATUS",
                        color = Color.White.copy(alpha = 0.82f),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.7.sp
                    )
                    Text(
                        text = title,
                        color = Color.White,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = subtitle,
                color = Color.White.copy(alpha = 0.86f),
                style = MaterialTheme.typography.bodyMedium,
                lineHeight = 20.sp
            )

            val daemonLabel = when {
                state.daemonIpcConnected ->
                    "Guard daemon: alive & connected" +
                        (state.daemonPid?.let { " · PID $it" } ?: "")
                state.daemonRunning -> "Guard daemon: alive · reconnecting IPC"
                state.serviceConnected -> "Guard daemon: starting…"
                else -> "Guard daemon: offline"
            }
            val daemonDot = when {
                state.daemonIpcConnected -> UfBrand.TealBright
                state.daemonRunning || state.serviceConnected -> UfBrand.AmberLight
                else -> UfBrand.Rose
            }
            val protectionLabel = when {
                state.selfProtected -> "Self-protection: active"
                state.serviceConnected -> "Self-protection: pending"
                else -> "Self-protection: off"
            }
            val protectionDot = if (state.selfProtected) UfBrand.TealBright else Color.White.copy(alpha = 0.45f)

            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HeroStatusChip(dotColor = daemonDot, label = daemonLabel)
                HeroStatusChip(dotColor = protectionDot, label = protectionLabel)
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = "Guard daemon runs inside Shizuku, saves your managed list to disk, re-stops apps Android respawns in the background and keeps enforcing exits if Android kills Ultimate Freeze. Self-protection exempts Ultimate Freeze from battery and background limits so the daemon stays reachable.",
                color = Color.White.copy(alpha = 0.86f),
                style = MaterialTheme.typography.bodySmall,
                lineHeight = 17.sp
            )

            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onAction,
                enabled = buttonEnabled,
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = UfBrand.IndigoDeep,
                    disabledContainerColor = Color.White.copy(alpha = 0.22f),
                    disabledContentColor = Color.White.copy(alpha = 0.85f)
                )
            ) {
                if (status == ShizukuStatus.PERMISSION_GRANTED && state.serviceConnecting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                } else {
                    Icon(
                        imageVector = buttonIcon,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(text = buttonLabel, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun HeroStatusChip(dotColor: Color, label: String) {
    Surface(
        color = Color.White.copy(alpha = 0.12f),
        shape = RoundedCornerShape(50)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                color = Color.White.copy(alpha = 0.9f),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ExitDetectorCard(
    enabled: Boolean,
    onOpenSettings: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (enabled) colors.secondaryContainer else colors.tertiaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (enabled) Icons.Default.CheckCircle else Icons.Default.Warning,
                        contentDescription = null,
                        tint = if (enabled) colors.onSecondaryContainer else colors.onTertiaryContainer,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Exit detector",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (enabled) {
                            "Watching window transitions only · no polling"
                        } else {
                            "Off · needed to start grace timers when you leave an app"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(8.dp))
                InfoBadge(
                    text = if (enabled) "Active" else "Off",
                    containerColor = if (enabled) colors.secondaryContainer else colors.tertiaryContainer,
                    contentColor = if (enabled) colors.onSecondaryContainer else colors.onTertiaryContainer,
                    dot = true
                )
            }
            Spacer(Modifier.height(12.dp))
            FilledTonalButton(
                onClick = onOpenSettings,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = if (enabled) colors.surfaceVariant else colors.primaryContainer,
                    contentColor = if (enabled) colors.onSurfaceVariant else colors.onPrimaryContainer
                )
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (enabled) "Accessibility settings" else "Enable exit detector",
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun StatsRow(
    managed: Int,
    frozen: Int,
    inGrace: Int
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        StatCard(
            modifier = Modifier.weight(1f),
            value = managed,
            label = "Managed",
            accent = MaterialTheme.colorScheme.primary,
            container = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
        )
        StatCard(
            modifier = Modifier.weight(1f),
            value = frozen,
            label = "Frozen",
            accent = MaterialTheme.colorScheme.secondary,
            container = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
        )
        StatCard(
            modifier = Modifier.weight(1f),
            value = inGrace,
            label = "In grace",
            accent = MaterialTheme.colorScheme.tertiary,
            container = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f)
        )
    }
}

@Composable
private fun StatCard(
    modifier: Modifier,
    value: Int,
    label: String,
    accent: Color,
    container: Color
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = container
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Text(
                text = value.toString(),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit
) {
    val trailingIcon: (@Composable () -> Unit)? = if (query.isNotEmpty()) {
        {
            IconButton(onClick = { onQueryChange("") }) {
                Icon(imageVector = Icons.Default.Close, contentDescription = "Clear search")
            }
        }
    } else {
        null
    }

    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(18.dp),
        placeholder = {
            Text(
                text = "Search apps or packages",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingIcon = {
            Icon(imageVector = Icons.Default.Search, contentDescription = null)
        },
        trailingIcon = trailingIcon,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
        )
    )
}

@Composable
private fun FilterChipRow(
    selected: AppFilter,
    onSelect: (AppFilter) -> Unit
) {
    val options = listOf(
        AppFilter.ALL to "All",
        AppFilter.USER to "User",
        AppFilter.SYSTEM to "System / Core",
        AppFilter.MANAGED to "Managed"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (filter, label) ->
            val isSelected = selected == filter
            val leadingIcon: (@Composable () -> Unit)? = if (isSelected) {
                {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            } else {
                null
            }
            FilterChip(
                selected = isSelected,
                onClick = { onSelect(filter) },
                label = {
                    Text(
                        text = label,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                },
                leadingIcon = leadingIcon,
                shape = RoundedCornerShape(50),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    }
}

@Composable
private fun LoadingState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        Text(
            text = "Loading installed apps…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun EmptyState(
    query: String,
    filter: AppFilter,
    totalCount: Int,
    onClear: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val filtering = query.isNotBlank() || filter != AppFilter.ALL
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = colors.surfaceContainer,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(34.dp)
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = when {
                    totalCount == 0 -> "No installed apps found"
                    filtering -> "No apps match your search"
                    else -> "No apps to show"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (filtering) {
                    "Try a different name, package or filter chip."
                } else {
                    "Pull up this screen again to refresh the installed app list."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
            if (filtering && totalCount > 0) {
                Spacer(Modifier.height(10.dp))
                TextButton(onClick = onClear) {
                    Text("Clear search & filters", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppCard(
    item: AppListItem,
    onToggle: (Boolean) -> Unit,
    onConfigure: () -> Unit,
    onProtectedClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val app = item.app
    val config = item.config
    val managed = item.isManaged
    val shape = RoundedCornerShape(22.dp)
    val cardModifier = Modifier
        .fillMaxWidth()
        .then(
            if (app.isProtected) {
                Modifier.clickable(
                    onClickLabel = "Why this app is protected",
                    role = Role.Button,
                    onClick = onProtectedClick
                )
            } else {
                Modifier
            }
        )

    Card(
        modifier = cardModifier,
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = if (managed) colors.surfaceContainerHigh else colors.surfaceContainer
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (managed) colors.primary.copy(alpha = 0.45f) else colors.outlineVariant.copy(alpha = 0.65f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 14.dp,
                    end = 10.dp,
                    top = 12.dp,
                    bottom = 12.dp
                )
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(
                    packageName = app.packageName,
                    label = app.label,
                    size = 46.dp
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = app.label,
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
                    if (managed && config != null) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = configSummary(config),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Switch(
                    checked = managed,
                    onCheckedChange = onToggle,
                    enabled = !app.isProtected
                )
            }

            if (hasBadges(item) || managed) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, start = 58.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (hasBadges(item)) {
                        FlowRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AppBadges(item)
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    if (managed) {
                        Spacer(Modifier.width(4.dp))
                        TextButton(
                            onClick = onConfigure,
                            modifier = Modifier.heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(text = "Configure", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            if (!managed && app.isProtected) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, start = 58.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Protected · Ultimate Freeze never locks this app",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SafetyFooter() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = Icons.Default.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(15.dp)
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = "Launcher icons and Activities are never disabled, hidden or suspended. Turning an app off restores every disabled component, AppOps permission and the standby bucket.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun EnableConfirmDialog(
    app: InstalledApp,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val critical = app.isCritical
    val explanation = when {
        !critical -> "This is a system app. Locking it down can break background sync, notifications, updates or other features you rely on. Only enable it if you know it is safe to freeze."
        app.isHomeApp ->
            "This is your launcher (home screen). Freezing it can make the home screen unresponsive and may leave you without a way to open apps. Keep a backup launcher or be ready to turn Ultimate Freeze off."
        app.packageName == InstalledAppLoader.SYSTEMUI_PACKAGE ->
            "SystemUI powers the status bar, notifications, recents and navigation. Freezing it can make the phone unusable until it restarts. Only continue if you fully understand the risk."
        else ->
            "This is a critical system component. Freezing it can break core phone features until you turn it off again. Only continue if you fully understand the risk."
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainerHigh,
        icon = {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = if (critical) colors.error else colors.tertiary
            )
        },
        title = {
            Text(
                text = if (critical) "Enable critical system app?" else "Enable system app?",
                fontWeight = FontWeight.ExtraBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = app.label, fontWeight = FontWeight.Bold)
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                Text(text = explanation, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = colors.error)
            ) {
                Text(text = "Enable anyway", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun ProtectedAppDialog(
    app: InstalledApp,
    onDismiss: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val reason = when (app.packageName) {
        InstalledAppLoader.SHIZUKU_PACKAGE ->
            "Shizuku powers the privileged service that runs Ultimate Freeze's stop engine. Locking it down would disable every managed app's controls."
        InstalledAppLoader.FRAMEWORK_PACKAGE ->
            "\"android\" is the Android framework itself. It is never managed because restricting it would break the whole system."
        else ->
            "Ultimate Freeze protects itself so you can always open the app and turn lockdowns off."
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceContainerHigh,
        icon = {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = colors.error
            )
        },
        title = { Text(text = "Protected app", fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = app.label, fontWeight = FontWeight.Bold)
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                Text(text = reason, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "Got it", fontWeight = FontWeight.Bold)
            }
        }
    )
}
