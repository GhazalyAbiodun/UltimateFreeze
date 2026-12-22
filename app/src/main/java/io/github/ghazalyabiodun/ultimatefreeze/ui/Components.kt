package io.github.ghazalyabiodun.ultimatefreeze.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppConfig
import io.github.ghazalyabiodun.ultimatefreeze.engine.AppRuntimeStatus
import io.github.ghazalyabiodun.ultimatefreeze.ui.theme.UfBrand
import io.github.ghazalyabiodun.ultimatefreeze.util.Formats

/** App icon loaded once per visible package, with a brand-gradient monogram fallback. */
@Composable
fun AppIcon(
    packageName: String,
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp
) {
    val context = LocalContext.current
    val bitmap = remember(packageName) {
        runCatching {
            context.packageManager.getApplicationIcon(packageName)
                .toBitmap(128, 128, Bitmap.Config.ARGB_8888)
                .asImageBitmap()
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = modifier.size(size).clip(RoundedCornerShape(14.dp))
        )
    } else {
        Box(
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(14.dp))
                .background(Brush.linearGradient(listOf(UfBrand.Indigo, UfBrand.Teal))),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                color = Color.White,
                fontWeight = FontWeight.ExtraBold,
                fontSize = (size.value * 0.4f).sp
            )
        }
    }
}

@Composable
fun InfoBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    dot: Boolean = false
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(containerColor)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (dot) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(contentColor.copy(alpha = 0.85f))
            )
        }
        Text(
            text = text,
            color = contentColor,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
fun NeutralBadge(text: String, modifier: Modifier = Modifier) {
    InfoBadge(
        text = text,
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
    )
}

@Composable
fun WarningBadge(text: String, critical: Boolean = false, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    if (critical) {
        InfoBadge(
            text = text,
            containerColor = colors.errorContainer,
            contentColor = colors.onErrorContainer,
            modifier = modifier
        )
    } else {
        InfoBadge(
            text = text,
            containerColor = colors.tertiaryContainer,
            contentColor = colors.onTertiaryContainer,
            modifier = modifier
        )
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        modifier = modifier,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.1.sp,
        color = MaterialTheme.colorScheme.secondary
    )
}

@Composable
fun StatusBadge(
    status: AppRuntimeStatus,
    graceSeconds: Int,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val label: String
    val container: Color
    val content: Color
    when (status) {
        AppRuntimeStatus.LOCKED -> {
            label = "Frozen"
            container = colors.secondaryContainer
            content = colors.onSecondaryContainer
        }
        AppRuntimeStatus.ACTIVE -> {
            label = "Open"
            container = colors.primaryContainer
            content = colors.onPrimaryContainer
        }
        AppRuntimeStatus.GRACE -> {
            label = "Grace ${Formats.formatGrace(graceSeconds)}"
            container = colors.tertiaryContainer
            content = colors.onTertiaryContainer
        }
        AppRuntimeStatus.STOPPING -> {
            label = "Stopping…"
            container = colors.primaryContainer
            content = colors.onPrimaryContainer
        }
        AppRuntimeStatus.PENDING -> {
            label = "Pending Shizuku"
            container = colors.surfaceVariant
            content = colors.onSurfaceVariant
        }
        AppRuntimeStatus.RESTORING -> {
            label = "Restoring…"
            container = colors.secondaryContainer
            content = colors.onSecondaryContainer
        }
        AppRuntimeStatus.RESTORE_PENDING -> {
            label = "Restore queued"
            container = colors.surfaceVariant
            content = colors.onSurfaceVariant
        }
        AppRuntimeStatus.ERROR -> {
            label = "Error"
            container = colors.errorContainer
            content = colors.onErrorContainer
        }
    }
    InfoBadge(
        text = label,
        containerColor = container,
        contentColor = content,
        modifier = modifier,
        dot = true
    )
}

@Composable
fun AppBadges(item: AppListItem) {
    val app = item.app
    val config = item.config
    val status = item.status ?: if (item.restorePending) AppRuntimeStatus.RESTORE_PENDING else null

    if (status != null) {
        StatusBadge(status = status, graceSeconds = config?.gracePeriodSeconds ?: 0)
    }
    if (item.isManaged && config?.disableWakeComponents == true) {
        NeutralBadge(Formats.componentModeLabel(config.keepComponentsDisabledWhileClosedOnly))
    }
    when {
        app.isProtected -> WarningBadge("Protected", critical = true)
        app.isCritical -> WarningBadge("Critical", critical = true)
        app.isSystem -> WarningBadge("System", critical = false)
    }
}

fun hasBadges(item: AppListItem): Boolean {
    val status = item.status ?: if (item.restorePending) AppRuntimeStatus.RESTORE_PENDING else null
    return status != null ||
        (item.isManaged && item.config?.disableWakeComponents == true) ||
        item.app.isSystem ||
        item.app.isCritical ||
        item.app.isProtected
}

fun configSummary(config: ManagedAppConfig): String {
    val grace = Formats.formatGrace(config.gracePeriodSeconds)
    val layers = Formats.activeLayerLabel(config.hardLockBackground, config.disableWakeComponents)
    return "$grace · $layers"
}
