package com.hoco.intercom.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hoco.intercom.model.AudioRoute
import com.hoco.intercom.model.ChatMessage
import com.hoco.intercom.net.HotspotController
import com.hoco.intercom.ui.components.HocoIcons
import com.hoco.intercom.ui.components.MatteGlassPill
import com.hoco.intercom.ui.theme.HocoColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class SegmentedOption(
    val label: String,
    val icon: ImageVector? = null,
    val badgeCount: Int = 0,
    val accent: Color = HocoColors.AccentMist
)

@Composable
internal fun SegmentedSwitch(
    options: List<SegmentedOption>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(HocoColors.SegmentTrack)
            .border(1.dp, HocoColors.GlassBorderSubtle, RoundedCornerShape(10.dp))
            .padding(3.dp)
    ) {
        options.forEachIndexed { index, option ->
            val selected = index == selectedIndex
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (selected) option.accent.copy(alpha = 0.16f) else Color.Transparent)
                    .then(
                        if (selected) {
                            Modifier.border(
                                1.dp,
                                option.accent.copy(alpha = 0.50f),
                                RoundedCornerShape(7.dp)
                            )
                        } else {
                            Modifier
                        }
                    )
                    .clickable { onSelect(index) }
                    .padding(horizontal = 10.dp, vertical = 9.dp)
            ) {
                if (option.icon != null) {
                    Icon(
                        imageVector = option.icon,
                        contentDescription = null,
                        tint = if (selected) option.accent else HocoColors.TextMuted,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = option.label,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    color = if (selected) HocoColors.TextPrimary else HocoColors.TextSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (option.badgeCount > 0) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(option.accent)
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = option.badgeCount.toString(),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = HocoColors.DarkInk
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = HocoColors.TextMuted,
        modifier = modifier.padding(start = 2.dp)
    )
}

@Composable
internal fun BackHeader(title: String, subtitle: String, onBack: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onBack)
            .padding(vertical = 6.dp, horizontal = 4.dp)
    ) {
        Icon(
            imageVector = HocoIcons.Back,
            contentDescription = "Back",
            tint = HocoColors.TextPrimary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = "Back",
            style = MaterialTheme.typography.labelLarge,
            color = HocoColors.TextPrimary
        )
    }
    Spacer(modifier = Modifier.height(14.dp))
    Text(
        text = title,
        style = MaterialTheme.typography.displaySmall,
        color = HocoColors.TextPrimary
    )
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = HocoColors.TextSecondary
    )
}

@Composable
internal fun AudioRoutePill(
    audioRoute: AudioRoute,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val (label, icon, tint) = when (audioRoute) {
        AudioRoute.WIRED_HEADSET -> Triple(
            if (compact) "Wired" else "Wired earphones",
            HocoIcons.Headphones,
            HocoColors.AccentEmerald
        )
        AudioRoute.BLUETOOTH -> Triple("Bluetooth", HocoIcons.Bluetooth, HocoColors.AccentAmber)
        AudioRoute.SPEAKER_OR_EARPIECE -> Triple(
            if (compact) "Speaker" else "Phone speaker",
            HocoIcons.Speaker,
            HocoColors.TextSecondary
        )
    }

    MatteGlassPill(
        modifier = modifier,
        fillColor = HocoColors.GlassFill,
        borderTint = tint.copy(alpha = 0.28f)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = HocoColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun NoiseFilterChip(
    enabled: Boolean,
    onToggle: () -> Unit
) {
    val tint = if (enabled) HocoColors.AccentEmerald else HocoColors.AccentMist
    MatteGlassPill(
        fillColor = if (enabled) HocoColors.AccentEmerald.copy(alpha = 0.16f) else HocoColors.AccentMist.copy(alpha = 0.14f),
        borderTint = tint.copy(alpha = 0.45f),
        modifier = Modifier.clickable(onClick = onToggle)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
        ) {
            Icon(
                imageVector = HocoIcons.NoiseFilter,
                contentDescription = "Toggle voice filter",
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                text = if (enabled) "Voice filter" else "Raw audio",
                style = MaterialTheme.typography.labelMedium,
                color = HocoColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun MessageBubble(msg: ChatMessage) {
    val timeText = formatClockTime(msg.timestampMs)
    Column(
        horizontalAlignment = if (msg.isLocal) Alignment.End else Alignment.Start,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = "${if (msg.isLocal) "You" else msg.senderName} · $timeText",
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
            color = HocoColors.TextMuted,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
        Box(
            modifier = Modifier
                .widthIn(max = 280.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    when {
                        msg.deliveryFailed -> Color(0xFF2B181B)
                        msg.isLocal -> Color(0xFF152733)
                        else -> HocoColors.GlassFillStrong
                    }
                )
                .border(
                    width = 1.dp,
                    color = when {
                        msg.deliveryFailed -> HocoColors.AccentCoral.copy(alpha = 0.55f)
                        msg.isLocal -> HocoColors.AccentMist.copy(alpha = 0.42f)
                        else -> HocoColors.GlassBorder
                    },
                    shape = RoundedCornerShape(10.dp)
                )
                .padding(horizontal = 13.dp, vertical = 9.dp)
        ) {
            Text(
                text = msg.text,
                style = MaterialTheme.typography.bodyMedium,
                color = HocoColors.TextPrimary
            )
        }
        if (msg.deliveryFailed) {
            Text(
                text = "Not delivered",
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                color = HocoColors.AccentCoral,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
internal fun glassFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = HocoColors.TextPrimary,
    unfocusedTextColor = HocoColors.TextPrimary,
    focusedBorderColor = HocoColors.AccentMist.copy(alpha = 0.8f),
    unfocusedBorderColor = HocoColors.GlassBorder,
    focusedLabelColor = HocoColors.AccentMist,
    unfocusedLabelColor = HocoColors.TextSecondary,
    cursorColor = HocoColors.AccentMist,
    focusedContainerColor = HocoColors.GlassFillSubtle,
    unfocusedContainerColor = HocoColors.GlassFillSubtle
)

internal fun sanitizeCustomRoomName(input: String): String {
    val cleaned = input
        .replace("\r", "")
        .replace("\n", "")
        .replace("\u0000", "")
        .removePrefix(HotspotController.P2P_PREFIX)
    return trimToUtf8Bytes(cleaned, HotspotController.MAX_CUSTOM_NAME_BYTES)
}

internal fun sanitizeSharedRoomName(input: String): String {
    val cleaned = input
        .replace("\r", "")
        .replace("\n", "")
        .replace("\u0000", "")
    return trimToUtf8Bytes(cleaned, HotspotController.MAX_SSID_BYTES)
}

internal fun sanitizeRoomCodeInput(input: String): String {
    val clean = input.lowercase().filter { it.isLetterOrDigit() || it == '-' }
    return clean.take(11) // 10 chars + optional dash
}

internal fun trimToUtf8Bytes(text: String, maxBytes: Int): String {
    if (text.toByteArray(Charsets.UTF_8).size <= maxBytes) return text
    var end = text.length
    while (end > 0) {
        if (Character.isHighSurrogate(text[end - 1])) {
            end--
            continue
        }
        if (text.substring(0, end).toByteArray(Charsets.UTF_8).size <= maxBytes) {
            return text.substring(0, end)
        }
        end--
    }
    return ""
}

internal fun formatClockTime(timestampMs: Long): String {
    return try {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestampMs))
    } catch (_: Throwable) {
        ""
    }
}

internal fun copySensitive(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText(label, text)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    cm.setPrimaryClip(clip)
}
