package com.hoco.intercom.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hoco.intercom.R
import com.hoco.intercom.model.AudioRoute
import com.hoco.intercom.model.ChatMessage
import com.hoco.intercom.model.DiscoveredRoom
import com.hoco.intercom.model.RoomAccess
import com.hoco.intercom.model.RoomNetworkMode
import com.hoco.intercom.net.HotspotController
import com.hoco.intercom.security.HocoCrypto
import com.hoco.intercom.ui.components.HocoIcons
import com.hoco.intercom.ui.components.MatteGlassCard
import com.hoco.intercom.ui.components.MatteGlassPill
import com.hoco.intercom.ui.theme.HocoColors

@Composable
internal fun HomeContent(
    audioRoute: AudioRoute,
    savedRoomCount: Int,
    savedMessageCount: Int,
    permissionHint: String?,
    onStartHost: () -> Unit,
    onOpenJoin: () -> Unit,
    onOpenSavedMessages: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.padding(top = 18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF0B0F17))
                            .border(
                                width = 1.dp,
                                color = HocoColors.AccentMist.copy(alpha = 0.36f),
                                shape = RoundedCornerShape(10.dp)
                            )
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_hoco_brand),
                            contentDescription = "hoco logo",
                            modifier = Modifier.size(34.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "hoco",
                        style = MaterialTheme.typography.displaySmall,
                        color = HocoColors.TextPrimary
                    )
                }
                AudioRoutePill(audioRoute = audioRoute, compact = false)
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Encrypted offline voice & chat over Wi-Fi or hotspot. Zero mobile data.",
                style = MaterialTheme.typography.bodyMedium,
                color = HocoColors.TextSecondary,
                lineHeight = 22.sp
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (permissionHint != null) {
                MatteGlassCard(
                    cornerRadius = 10.dp,
                    fillColor = HocoColors.AccentAmber.copy(alpha = 0.14f),
                    borderTint = HocoColors.AccentAmber.copy(alpha = 0.38f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = permissionHint,
                        style = MaterialTheme.typography.bodyMedium,
                        color = HocoColors.TextPrimary,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }

            ActionGlassCard(
                title = "Start a Room",
                subtitle = "Host voice & chat on Wi-Fi or a hotspot",
                icon = HocoIcons.WifiHost,
                accentColor = HocoColors.AccentEmerald,
                onClick = onStartHost
            )

            ActionGlassCard(
                title = "Join a Room",
                subtitle = "Enter a room code or connect to a hotspot",
                icon = HocoIcons.WifiJoin,
                accentColor = HocoColors.AccentMist,
                onClick = onOpenJoin
            )

            ActionGlassCard(
                title = "Saved Messages",
                subtitle = if (savedMessageCount > 0) {
                    "$savedMessageCount message${if (savedMessageCount == 1) "" else "s"} · $savedRoomCount room${if (savedRoomCount == 1) "" else "s"}"
                } else {
                    "Chat history saved only on this phone"
                },
                icon = HocoIcons.Chat,
                accentColor = HocoColors.AccentAmber,
                onClick = onOpenSavedMessages
            )
        }

        MatteGlassPill(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp),
            fillColor = HocoColors.GlassFillSubtle,
            borderTint = HocoColors.GlassBorderSubtle
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Icon(
                    imageVector = HocoIcons.Headphones,
                    contentDescription = null,
                    tint = HocoColors.TextSecondary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Wired earphones recommended for best audio clarity",
                    style = MaterialTheme.typography.labelMedium,
                    color = HocoColors.TextSecondary
                )
            }
        }
    }
}

@Composable
private fun ActionGlassCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    onClick: () -> Unit
) {
    MatteGlassCard(
        cornerRadius = 12.dp,
        fillColor = HocoColors.GlassFill,
        borderTint = HocoColors.GlassBorder,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accentColor.copy(alpha = 0.18f))
                    .border(
                        width = 1.dp,
                        color = accentColor.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(10.dp)
                    )
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall.copy(fontSize = 19.sp),
                    color = HocoColors.TextPrimary
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = HocoColors.TextSecondary
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = HocoIcons.ChevronRight,
                contentDescription = null,
                tint = HocoColors.TextMuted,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
internal fun HostSetupContent(
    mode: RoomNetworkMode,
    lastHotspotMode: RoomNetworkMode,
    access: RoomAccess,
    displayName: String,
    roomName: String,
    passphrase: String,
    permissionHint: String?,
    onModeChange: (RoomNetworkMode) -> Unit,
    onAccessChange: (RoomAccess) -> Unit,
    onDisplayNameChange: (String) -> Unit,
    onRoomNameChange: (String) -> Unit,
    onPassphraseChange: (String) -> Unit,
    onBack: () -> Unit,
    onStart: () -> Unit
) {
    val isSharedWifi = mode == RoomNetworkMode.SHARED_WIFI
    val isDirectHotspot = mode == RoomNetworkMode.PRIVATE_HOTSPOT
    val isPhoneHotspot = mode == RoomNetworkMode.PHONE_HOTSPOT
    val supportsCustomHotspot = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val nameValid = when (mode) {
        RoomNetworkMode.SHARED_WIFI -> HotspotController.validateSsid(roomName) != null
        RoomNetworkMode.PRIVATE_HOTSPOT -> !supportsCustomHotspot || HotspotController.formatP2pNetworkName(roomName) != null
        RoomNetworkMode.PHONE_HOTSPOT -> true
    }
    val passValid = if (isDirectHotspot && supportsCustomHotspot) {
        HotspotController.validatePassphrase(passphrase) != null
    } else {
        true
    }
    val canStart = nameValid && passValid

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        BackHeader(
            title = "Start a Room",
            subtitle = "Choose how nearby phones will connect.",
            onBack = onBack
        )

        Spacer(modifier = Modifier.height(18.dp))
        SectionLabel("Connection")
        Spacer(modifier = Modifier.height(8.dp))
        SegmentedSwitch(
            options = listOf(
                SegmentedOption("Wi-Fi", icon = HocoIcons.WifiJoin, accent = HocoColors.AccentEmerald),
                SegmentedOption("Hotspot", icon = HocoIcons.WifiHost, accent = HocoColors.AccentMist)
            ),
            selectedIndex = if (isSharedWifi) 0 else 1,
            onSelect = { index ->
                if (index == 0) {
                    onModeChange(RoomNetworkMode.SHARED_WIFI)
                } else {
                    onModeChange(lastHotspotMode)
                }
            }
        )

        AnimatedVisibility(visible = !isSharedWifi) {
            Column(
                modifier = Modifier.padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HotspotTypeCard(
                    title = "Direct Hotspot",
                    tag = "Instant",
                    description = "hoco creates a private hotspot automatically",
                    selected = isDirectHotspot,
                    onClick = { onModeChange(RoomNetworkMode.PRIVATE_HOTSPOT) }
                )
                HotspotTypeCard(
                    title = "Phone Hotspot",
                    tag = "Manual",
                    description = "Use Android's Mobile Hotspot with a room code",
                    selected = isPhoneHotspot,
                    onClick = { onModeChange(RoomNetworkMode.PHONE_HOTSPOT) }
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        SectionLabel("Room access")
        Spacer(modifier = Modifier.height(8.dp))
        SegmentedSwitch(
            options = listOf(
                SegmentedOption("Private", icon = HocoIcons.Lock, accent = HocoColors.AccentEmerald),
                SegmentedOption("Public", icon = HocoIcons.WifiHost, accent = HocoColors.AccentAmber)
            ),
            selectedIndex = if (access == RoomAccess.PRIVATE) 0 else 1,
            onSelect = { index ->
                onAccessChange(if (index == 0) RoomAccess.PRIVATE else RoomAccess.PUBLIC)
            }
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (access == RoomAccess.PRIVATE) {
                "Host must approve every join request."
            } else {
                "Anyone on this network can join immediately."
            },
            style = MaterialTheme.typography.labelMedium,
            color = HocoColors.TextMuted,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        Spacer(modifier = Modifier.height(14.dp))

        MatteGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (isSharedWifi) {
                    Text(
                        text = "Everyone is on the same Wi-Fi network. A private room code is generated automatically.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = HocoColors.TextSecondary
                    )
                } else if (isDirectHotspot) {
                    Text(
                        text = "Create a dedicated Wi-Fi Direct hotspot with a name and password — no router needed.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = HocoColors.TextSecondary
                    )
                }

                OutlinedTextField(
                    value = displayName,
                    onValueChange = onDisplayNameChange,
                    label = { Text("Display name") },
                    singleLine = true,
                    colors = glassFieldColors(),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                when (mode) {
                    RoomNetworkMode.SHARED_WIFI -> {
                        val maxLen = HotspotController.MAX_SSID_BYTES
                        OutlinedTextField(
                            value = roomName,
                            onValueChange = onRoomNameChange,
                            label = { Text("Room name") },
                            placeholder = { Text("e.g. road-trip", color = HocoColors.TextMuted) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.None,
                                autoCorrectEnabled = false
                            ),
                            colors = glassFieldColors(),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (roomName.isNotEmpty() && !nameValid) {
                            Text(
                                text = "Enter a valid room name (up to $maxLen characters).",
                                style = MaterialTheme.typography.labelMedium,
                                color = HocoColors.AccentCoral
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(HocoColors.GlassFillSubtle)
                                .border(1.dp, HocoColors.GlassBorderSubtle, RoundedCornerShape(8.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                imageVector = HocoIcons.Lock,
                                contentDescription = null,
                                tint = HocoColors.AccentEmerald,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Encrypted · 10-character room code generated on start",
                                style = MaterialTheme.typography.labelMedium,
                                color = HocoColors.TextSecondary
                            )
                        }
                    }

                    RoomNetworkMode.PRIVATE_HOTSPOT -> {
                        if (supportsCustomHotspot) {
                            val maxLen = HotspotController.MAX_CUSTOM_NAME_BYTES
                            OutlinedTextField(
                                value = roomName,
                                onValueChange = onRoomNameChange,
                                label = { Text("Hotspot name") },
                                prefix = { Text(HotspotController.P2P_PREFIX, color = HocoColors.TextMuted) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.None,
                                    autoCorrectEnabled = false
                                ),
                                colors = glassFieldColors(),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (roomName.isNotEmpty() && !nameValid) {
                                Text(
                                    text = "Enter a valid hotspot name (up to $maxLen characters).",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = HocoColors.AccentCoral
                                )
                            }
                            OutlinedTextField(
                                value = passphrase,
                                onValueChange = onPassphraseChange,
                                label = { Text("Password") },
                                supportingText = if (passphrase.isNotEmpty() && !passValid) {
                                    {
                                        Text(
                                            text = "Use 8–63 standard keyboard characters.",
                                            color = HocoColors.AccentCoral
                                        )
                                    }
                                } else {
                                    null
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Ascii,
                                    autoCorrectEnabled = false
                                ),
                                colors = glassFieldColors(),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Text(
                                text = "Android 9 and older assigns the hotspot name and password automatically.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = HocoColors.TextSecondary
                            )
                        }
                    }

                    RoomNetworkMode.PHONE_HOTSPOT -> {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(HocoColors.GlassFillSubtle)
                                .border(1.dp, HocoColors.GlassBorderSubtle, RoundedCornerShape(8.dp))
                                .padding(14.dp)
                        ) {
                            Text(
                                text = "1. Turn on Mobile Hotspot in Settings first for best results.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = HocoColors.TextPrimary
                            )
                            Text(
                                text = "2. Friends join your hotspot, then open Join → Room Code.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = HocoColors.TextPrimary
                            )
                        }
                    }
                }

                if (permissionHint != null) {
                    Text(
                        text = permissionHint,
                        style = MaterialTheme.typography.labelMedium,
                        color = HocoColors.AccentAmber
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = onStart,
                    enabled = canStart,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HocoColors.AccentEmerald,
                        contentColor = HocoColors.DarkInk,
                        disabledContainerColor = HocoColors.GlassFillStrong,
                        disabledContentColor = HocoColors.TextMuted
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                ) {
                    Text(
                        text = when (mode) {
                            RoomNetworkMode.SHARED_WIFI -> "Start Wi-Fi Room"
                            RoomNetworkMode.PRIVATE_HOTSPOT -> "Start Direct Hotspot"
                            RoomNetworkMode.PHONE_HOTSPOT -> "Start with Phone Hotspot"
                        },
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }
        }
    }
}

@Composable
private fun HotspotTypeCard(
    title: String,
    tag: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    MatteGlassCard(
        cornerRadius = 10.dp,
        fillColor = if (selected) HocoColors.AccentMist.copy(alpha = 0.12f) else HocoColors.GlassFillSubtle,
        borderTint = if (selected) HocoColors.AccentMist.copy(alpha = 0.58f) else HocoColors.GlassBorderSubtle,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 13.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .border(
                        width = if (selected) 2.dp else 1.5.dp,
                        color = if (selected) HocoColors.AccentMist else HocoColors.TextMuted,
                        shape = CircleShape
                    )
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(HocoColors.AccentMist)
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = HocoColors.TextPrimary
                    )
                    Text(
                        text = tag,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = if (selected) HocoColors.AccentMist else HocoColors.TextMuted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (selected) HocoColors.AccentMist.copy(alpha = 0.16f)
                                else HocoColors.GlassFill
                            )
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.labelMedium,
                    color = HocoColors.TextSecondary
                )
            }
        }
    }
}

@Composable
internal fun JoinContent(
    mode: RoomNetworkMode,
    displayName: String,
    ssid: String,
    passphrase: String,
    roomCode: String,
    hostIp: String,
    discoveredRooms: List<DiscoveredRoom>,
    isScanningRooms: Boolean,
    discoveryError: String?,
    permissionHint: String?,
    onModeChange: (RoomNetworkMode) -> Unit,
    onDisplayNameChange: (String) -> Unit,
    onSsidChange: (String) -> Unit,
    onPassphraseChange: (String) -> Unit,
    onRoomCodeChange: (String) -> Unit,
    onHostIpChange: (String) -> Unit,
    onStartDiscovery: () -> Unit,
    onStopDiscovery: () -> Unit,
    onJoinPublicRoom: (DiscoveredRoom) -> Unit,
    onBack: () -> Unit,
    onConnectHotspot: () -> Unit,
    onConnectSharedWifi: () -> Unit
) {
    val isRoomCode = mode != RoomNetworkMode.PRIVATE_HOTSPOT
    var showAdvancedIp by rememberSaveable { mutableStateOf(hostIp.isNotEmpty()) }
    var selectedPrivateRoomName by rememberSaveable { mutableStateOf<String?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val canJoinHotspot = HotspotController.validateSsid(ssid) != null &&
        HotspotController.validatePassphrase(passphrase) != null
    val canJoinWifi = HocoCrypto.normalizeRoomCode(roomCode) != null

    DisposableEffect(isRoomCode, lifecycleOwner) {
        if (!isRoomCode) {
            onStopDiscovery()
            return@DisposableEffect onDispose {}
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> onStartDiscovery()
                Lifecycle.Event.ON_PAUSE -> onStopDiscovery()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            onStartDiscovery()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            onStopDiscovery()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        BackHeader(
            title = "Join a Room",
            subtitle = "Match the details shown on the host's phone.",
            onBack = onBack
        )

        Spacer(modifier = Modifier.height(18.dp))
        SectionLabel("Join method")
        Spacer(modifier = Modifier.height(8.dp))
        SegmentedSwitch(
            options = listOf(
                SegmentedOption("Room Code", icon = HocoIcons.WifiJoin, accent = HocoColors.AccentMist),
                SegmentedOption("Direct Hotspot", icon = HocoIcons.WifiHost, accent = HocoColors.AccentMist)
            ),
            selectedIndex = if (isRoomCode) 0 else 1,
            onSelect = { index ->
                onModeChange(if (index == 0) RoomNetworkMode.SHARED_WIFI else RoomNetworkMode.PRIVATE_HOTSPOT)
            }
        )

        if (isRoomCode) {
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                SectionLabel("Nearby rooms")
                if (isScanningRooms) {
                    Text(
                        text = "Scanning…",
                        style = MaterialTheme.typography.labelMedium,
                        color = HocoColors.AccentMist
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            if (discoveryError != null) {
                MatteGlassCard(
                    cornerRadius = 10.dp,
                    fillColor = HocoColors.AccentAmber.copy(alpha = 0.12f),
                    borderTint = HocoColors.AccentAmber.copy(alpha = 0.38f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = discoveryError,
                        style = MaterialTheme.typography.labelMedium,
                        color = HocoColors.TextPrimary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                    )
                }
            } else if (discoveredRooms.isEmpty()) {
                MatteGlassCard(
                    cornerRadius = 10.dp,
                    fillColor = HocoColors.GlassFillSubtle,
                    borderTint = HocoColors.GlassBorderSubtle,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isScanningRooms) {
                            "Looking for rooms on your Wi-Fi…"
                        } else {
                            "Nearby scan paused — enter the room code below."
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = HocoColors.TextMuted,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    discoveredRooms.forEach { room ->
                        val isSelected = selectedPrivateRoomName == room.roomName && !room.isPublic
                        DiscoveredRoomCard(
                            room = room,
                            selected = isSelected,
                            onClick = {
                                if (room.isPublic) {
                                    onJoinPublicRoom(room)
                                } else if (isSelected) {
                                    selectedPrivateRoomName = null
                                    onHostIpChange("")
                                } else {
                                    selectedPrivateRoomName = room.roomName
                                    onHostIpChange(room.hostIp)
                                }
                            }
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        MatteGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (isRoomCode) {
                        "For rooms started on Wi-Fi or Phone Hotspot."
                    } else {
                        "For rooms started with Direct Hotspot."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = HocoColors.TextSecondary
                )

                OutlinedTextField(
                    value = displayName,
                    onValueChange = onDisplayNameChange,
                    label = { Text("Display name") },
                    singleLine = true,
                    colors = glassFieldColors(),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                if (isRoomCode) {
                    if (selectedPrivateRoomName != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp)
                        ) {
                            Text(
                                text = "Enter the room code for $selectedPrivateRoomName",
                                style = MaterialTheme.typography.labelMedium,
                                color = HocoColors.AccentMist,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Clear",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = HocoColors.TextSecondary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable {
                                        selectedPrivateRoomName = null
                                        onHostIpChange("")
                                    }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    OutlinedTextField(
                        value = roomCode,
                        onValueChange = onRoomCodeChange,
                        label = { Text("Room code") },
                        placeholder = { Text("abcde-23456", color = HocoColors.TextMuted) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            keyboardType = KeyboardType.Ascii,
                            autoCorrectEnabled = false
                        ),
                        colors = glassFieldColors(),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showAdvancedIp = !showAdvancedIp }
                            .padding(horizontal = 4.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = if (showAdvancedIp) HocoIcons.ChevronDown else HocoIcons.ChevronRight,
                            contentDescription = null,
                            tint = HocoColors.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Advanced · Manual host IP",
                            style = MaterialTheme.typography.labelLarge,
                            color = HocoColors.TextSecondary
                        )
                    }

                    AnimatedVisibility(visible = showAdvancedIp) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = hostIp,
                                onValueChange = onHostIpChange,
                                label = { Text("Host IP (optional)") },
                                placeholder = { Text("e.g. 192.168.1.42", color = HocoColors.TextMuted) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    autoCorrectEnabled = false
                                ),
                                colors = glassFieldColors(),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "Only needed if your Wi-Fi blocks auto-discovery.",
                                style = MaterialTheme.typography.labelMedium,
                                color = HocoColors.TextMuted,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = ssid,
                        onValueChange = onSsidChange,
                        label = { Text("Hotspot name") },
                        placeholder = { Text("${HotspotController.P2P_PREFIX}room", color = HocoColors.TextMuted) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false
                        ),
                        colors = glassFieldColors(),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = onPassphraseChange,
                        label = { Text("Password") },
                        placeholder = { Text("8–63 characters", color = HocoColors.TextMuted) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            autoCorrectEnabled = false
                        ),
                        colors = glassFieldColors(),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (permissionHint != null) {
                    Text(
                        text = permissionHint,
                        style = MaterialTheme.typography.labelMedium,
                        color = HocoColors.AccentAmber
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = if (isRoomCode) onConnectSharedWifi else onConnectHotspot,
                    enabled = if (isRoomCode) canJoinWifi else canJoinHotspot,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HocoColors.AccentMist,
                        contentColor = HocoColors.DarkInk,
                        disabledContainerColor = HocoColors.GlassFillStrong,
                        disabledContentColor = HocoColors.TextMuted
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                ) {
                    Text(
                        text = if (isRoomCode) "Join Room" else "Connect to Hotspot",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }
        }
    }
}

@Composable
private fun DiscoveredRoomCard(
    room: DiscoveredRoom,
    selected: Boolean,
    onClick: () -> Unit
) {
    val badgeColor = if (room.isPublic) HocoColors.AccentEmerald else HocoColors.AccentMist
    MatteGlassCard(
        cornerRadius = 10.dp,
        fillColor = if (selected) HocoColors.AccentMist.copy(alpha = 0.12f) else HocoColors.GlassFillSubtle,
        borderTint = if (selected) HocoColors.AccentMist.copy(alpha = 0.58f) else HocoColors.GlassBorderSubtle,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = room.roomName,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = HocoColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Hosted by ${room.hostName}",
                    style = MaterialTheme.typography.labelMedium,
                    color = HocoColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(badgeColor.copy(alpha = 0.16f))
                    .padding(horizontal = 9.dp, vertical = 4.dp)
            ) {
                if (!room.isPublic) {
                    Icon(
                        imageVector = HocoIcons.Lock,
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(11.dp)
                    )
                }
                Text(
                    text = if (room.isPublic) "Public" else "Private",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = badgeColor
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = HocoIcons.ChevronRight,
                contentDescription = null,
                tint = HocoColors.TextMuted,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
internal fun SavedMessagesContent(
    savedRooms: Map<String, List<ChatMessage>>,
    selectedRoom: String?,
    onSelectRoom: (String) -> Unit,
    onClearRoom: (String) -> Unit,
    onBack: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (selectedRoom == null) {
            BackHeader(
                title = "Saved Messages",
                subtitle = "Stored locally on this phone only. Nothing leaves your device.",
                onBack = onBack
            )
            Spacer(modifier = Modifier.height(18.dp))

            if (savedRooms.isEmpty()) {
                MatteGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp)
                    ) {
                        Icon(
                            imageVector = HocoIcons.Chat,
                            contentDescription = null,
                            tint = HocoColors.TextMuted,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = "No saved conversations yet.\nJoin a room and send a message to keep it here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = HocoColors.TextMuted,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(savedRooms.entries.toList(), key = { it.key }) { (roomKey, msgs) ->
                        val last = msgs.lastOrNull()
                        MatteGlassCard(
                            cornerRadius = 10.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectRoom(roomKey) }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp)
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = roomKey,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = HocoColors.TextPrimary
                                        )
                                        Text(
                                            text = "${msgs.size} message${if (msgs.size == 1) "" else "s"}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = HocoColors.AccentMist
                                        )
                                    }
                                    if (last != null) {
                                        Text(
                                            text = "${if (last.isLocal) "You" else last.senderName}: ${last.text}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = HocoColors.TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = HocoIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = HocoColors.TextMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        } else {
            val msgs = savedRooms[selectedRoom].orEmpty()
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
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
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = selectedRoom,
                        style = MaterialTheme.typography.titleMedium,
                        color = HocoColors.TextPrimary
                    )
                }
                TextButton(onClick = { onClearRoom(selectedRoom) }) {
                    Text("Clear", color = HocoColors.AccentCoral)
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            MatteGlassCard(
                cornerRadius = 12.dp,
                fillColor = HocoColors.GlassFillSubtle,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp)
                ) {
                    items(msgs, key = { it.id }) { msg ->
                        MessageBubble(msg)
                    }
                }
            }
        }
    }
}
