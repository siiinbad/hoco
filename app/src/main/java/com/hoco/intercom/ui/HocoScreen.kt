package com.hoco.intercom.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hoco.intercom.R
import com.hoco.intercom.data.LocalStore
import com.hoco.intercom.model.AudioRoute
import com.hoco.intercom.model.ChatMessage
import com.hoco.intercom.model.ConnectionPhase
import com.hoco.intercom.model.HotspotCredentials
import com.hoco.intercom.model.IntercomUiState
import com.hoco.intercom.model.RoomNetworkMode
import com.hoco.intercom.model.RoomParticipant
import com.hoco.intercom.model.SessionRole
import com.hoco.intercom.net.HotspotController
import com.hoco.intercom.security.HocoCrypto
import com.hoco.intercom.ui.components.HocoIcons
import com.hoco.intercom.ui.components.MatteGlassBackdrop
import com.hoco.intercom.ui.components.MatteGlassCard
import com.hoco.intercom.ui.components.MatteGlassPill
import com.hoco.intercom.ui.theme.HocoColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class HomeSubscreen {
    NONE,
    HOST_SETUP,
    JOIN,
    SAVED_MESSAGES
}

@Composable
fun HocoScreen(
    state: IntercomUiState,
    initialDisplayName: String,
    permissionHint: String?,
    onDisplayNameChanged: (String) -> Unit,
    onStartSharedWifiHost: (displayName: String, roomName: String, passphrase: String) -> Unit,
    onStartPrivateHotspotHost: (displayName: String, roomName: String, passphrase: String) -> Unit,
    onStartManualHost: (displayName: String) -> Unit,
    onJoinSharedWifi: (displayName: String, roomPin: String, hostIp: String) -> Unit,
    onJoinHotspot: (displayName: String, ssid: String, passphrase: String) -> Unit,
    onSendMessage: (String) -> Unit,
    onClearRoomMessages: (String) -> Unit,
    onPttChanged: (Boolean) -> Unit,
    onToggleNoiseSuppression: (Boolean) -> Unit,
    onLeaveSession: () -> Unit
) {
    var subscreen by rememberSaveable { mutableStateOf(HomeSubscreen.NONE) }
    var displayName by rememberSaveable { mutableStateOf(initialDisplayName) }
    var hostMode by rememberSaveable { mutableStateOf(RoomNetworkMode.SHARED_WIFI) }
    var hostName by rememberSaveable { mutableStateOf("room-${HocoCrypto.generateRoomPin().take(4)}") }
    var hostPassword by rememberSaveable { mutableStateOf(HocoCrypto.generatePassphrase()) }
    var joinMode by rememberSaveable { mutableStateOf(RoomNetworkMode.SHARED_WIFI) }
    var joinSsid by rememberSaveable { mutableStateOf("") }
    var joinPassphrase by rememberSaveable { mutableStateOf("") }
    var joinPin by rememberSaveable { mutableStateOf("") }
    var joinHostIp by rememberSaveable { mutableStateOf("") }
    var selectedSavedRoom by rememberSaveable { mutableStateOf<String?>(null) }

    BackHandler(enabled = subscreen != HomeSubscreen.NONE && state.phase == ConnectionPhase.IDLE) {
        if (subscreen == HomeSubscreen.SAVED_MESSAGES && selectedSavedRoom != null) {
            selectedSavedRoom = null
        } else {
            subscreen = HomeSubscreen.NONE
        }
    }

    val ambientTint = when (state.phase) {
        ConnectionPhase.CONNECTED -> if (state.isLocalTalking || state.isPeerTalking) {
            HocoColors.AccentEmerald
        } else {
            Color(0xFF2AA89B)
        }
        ConnectionPhase.WAITING_FOR_PEER, ConnectionPhase.CONNECTING, ConnectionPhase.STARTING ->
            HocoColors.AccentAmber
        ConnectionPhase.DISCONNECTED, ConnectionPhase.ERROR -> HocoColors.AccentCoral
        ConnectionPhase.IDLE -> HocoColors.AccentMist
    }

    val updateDisplayName: (String) -> Unit = { input ->
        val clean = input.replace("\n", "").replace("\r", "").take(LocalStore.MAX_DISPLAY_NAME_CHARS)
        displayName = clean
        if (clean.isNotBlank()) onDisplayNameChanged(clean)
    }

    MatteGlassBackdrop(ambientTint = ambientTint) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 22.dp, vertical = 18.dp)
        ) {
            when {
                state.phase != ConnectionPhase.IDLE -> {
                    SessionContent(
                        state = state,
                        joinPin = joinPin,
                        joinHostIp = joinHostIp,
                        onJoinPinChange = { joinPin = it.filter(Char::isDigit).take(6) },
                        onJoinHostIpChange = { joinHostIp = it.filter { c -> c.isDigit() || c == '.' }.take(15) },
                        onPttChanged = onPttChanged,
                        onToggleNoiseSuppression = onToggleNoiseSuppression,
                        onSendMessage = onSendMessage,
                        onStartManualHost = { onStartManualHost(displayName) },
                        onRetryHost = {
                            if (hostMode == RoomNetworkMode.SHARED_WIFI) {
                                onStartSharedWifiHost(displayName, hostName, hostPassword)
                            } else {
                                onStartPrivateHotspotHost(displayName, hostName, hostPassword)
                            }
                        },
                        onJoinSharedWifi = { onJoinSharedWifi(displayName, joinPin, joinHostIp) },
                        onRetryJoin = {
                            if (joinMode == RoomNetworkMode.SHARED_WIFI) {
                                onJoinSharedWifi(displayName, joinPin, joinHostIp)
                            } else {
                                onJoinHotspot(displayName, joinSsid, joinPassphrase)
                            }
                        },
                        onLeaveSession = {
                            subscreen = HomeSubscreen.NONE
                            onLeaveSession()
                        }
                    )
                }
                subscreen == HomeSubscreen.HOST_SETUP -> {
                    HostSetupContent(
                        mode = hostMode,
                        displayName = displayName,
                        roomName = hostName,
                        passphrase = hostPassword,
                        permissionHint = permissionHint,
                        onModeChange = { hostMode = it },
                        onDisplayNameChange = updateDisplayName,
                        onRoomNameChange = { input ->
                            hostName = if (hostMode == RoomNetworkMode.PRIVATE_HOTSPOT) {
                                sanitizeCustomRoomName(input)
                            } else {
                                sanitizeSharedRoomName(input)
                            }
                        },
                        onPassphraseChange = { hostPassword = it.filter { c -> c != '\r' && c != '\n' }.take(63) },
                        onBack = { subscreen = HomeSubscreen.NONE },
                        onStart = {
                            if (hostMode == RoomNetworkMode.SHARED_WIFI) {
                                onStartSharedWifiHost(displayName, hostName, hostPassword)
                            } else {
                                onStartPrivateHotspotHost(displayName, hostName, hostPassword)
                            }
                        },
                        onStartManualHost = { onStartManualHost(displayName) }
                    )
                }
                subscreen == HomeSubscreen.JOIN -> {
                    JoinContent(
                        mode = joinMode,
                        displayName = displayName,
                        ssid = joinSsid,
                        passphrase = joinPassphrase,
                        roomPin = joinPin,
                        hostIp = joinHostIp,
                        permissionHint = permissionHint,
                        onModeChange = { joinMode = it },
                        onDisplayNameChange = updateDisplayName,
                        onSsidChange = { joinSsid = it.take(32) },
                        onPassphraseChange = { joinPassphrase = it.take(63) },
                        onRoomPinChange = { joinPin = it.filter(Char::isDigit).take(6) },
                        onHostIpChange = { joinHostIp = it.filter { c -> c.isDigit() || c == '.' }.take(15) },
                        onBack = { subscreen = HomeSubscreen.NONE },
                        onConnectHotspot = { onJoinHotspot(displayName, joinSsid, joinPassphrase) },
                        onConnectSharedWifi = { onJoinSharedWifi(displayName, joinPin, joinHostIp) }
                    )
                }
                subscreen == HomeSubscreen.SAVED_MESSAGES -> {
                    SavedMessagesContent(
                        savedRooms = state.savedRooms,
                        selectedRoom = selectedSavedRoom,
                        onSelectRoom = { selectedSavedRoom = it },
                        onClearRoom = { key ->
                            onClearRoomMessages(key)
                            selectedSavedRoom = null
                        },
                        onBack = {
                            if (selectedSavedRoom != null) {
                                selectedSavedRoom = null
                            } else {
                                subscreen = HomeSubscreen.NONE
                            }
                        }
                    )
                }
                else -> {
                    val savedCount = state.savedRooms.values.sumOf { it.size }
                    HomeContent(
                        audioRoute = state.audioRoute,
                        savedRoomCount = state.savedRooms.size,
                        savedMessageCount = savedCount,
                        permissionHint = permissionHint,
                        onStartHost = { subscreen = HomeSubscreen.HOST_SETUP },
                        onOpenJoin = { subscreen = HomeSubscreen.JOIN },
                        onOpenSavedMessages = {
                            selectedSavedRoom = null
                            subscreen = HomeSubscreen.SAVED_MESSAGES
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeContent(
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
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF0B0F17))
                            .border(
                                width = 1.dp,
                                color = HocoColors.AccentMist.copy(alpha = 0.36f),
                                shape = RoundedCornerShape(14.dp)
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
                AudioRoutePill(audioRoute = audioRoute, compact = true)
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Lossless 48 kHz group talk & local chat.\nWorks on Wi-Fi or hotspot — zero data used.",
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
                    cornerRadius = 18.dp,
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
                subtitle = "Host multiple people on Wi-Fi or a private hotspot",
                icon = HocoIcons.WifiHost,
                accentColor = HocoColors.AccentEmerald,
                onClick = onStartHost
            )

            ActionGlassCard(
                title = "Join a Room",
                subtitle = "Connect with a 6-digit code or hotspot password",
                icon = HocoIcons.WifiJoin,
                accentColor = HocoColors.AccentMist,
                onClick = onOpenJoin
            )

            ActionGlassCard(
                title = "Saved Messages",
                subtitle = if (savedMessageCount > 0) {
                    "$savedMessageCount message${if (savedMessageCount == 1) "" else "s"} across $savedRoomCount room${if (savedRoomCount == 1) "" else "s"} on this phone"
                } else {
                    "Local chat history saved only on this phone"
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
                    text = "Wired earphones give the clearest lossless sound",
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
        cornerRadius = 24.dp,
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
                    .clip(RoundedCornerShape(16.dp))
                    .background(accentColor.copy(alpha = 0.16f))
                    .border(
                        width = 1.dp,
                        color = accentColor.copy(alpha = 0.34f),
                        shape = RoundedCornerShape(16.dp)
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
        }
    }
}

@Composable
private fun ModeToggleRow(
    mode: RoomNetworkMode,
    onModeChange: (RoomNetworkMode) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        ModePill(
            label = "Same Wi-Fi",
            selected = mode == RoomNetworkMode.SHARED_WIFI,
            accent = HocoColors.AccentEmerald,
            modifier = Modifier.weight(1f),
            onClick = { onModeChange(RoomNetworkMode.SHARED_WIFI) }
        )
        ModePill(
            label = "Private Hotspot",
            selected = mode == RoomNetworkMode.PRIVATE_HOTSPOT,
            accent = HocoColors.AccentMist,
            modifier = Modifier.weight(1f),
            onClick = { onModeChange(RoomNetworkMode.PRIVATE_HOTSPOT) }
        )
    }
}

@Composable
private fun ModePill(
    label: String,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    MatteGlassPill(
        modifier = modifier.clickable(onClick = onClick),
        fillColor = if (selected) accent.copy(alpha = 0.22f) else HocoColors.GlassFillSubtle,
        borderTint = if (selected) accent.copy(alpha = 0.65f) else HocoColors.GlassBorder
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) HocoColors.TextPrimary else HocoColors.TextSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp)
        )
    }
}

@Composable
private fun BackHeader(title: String, subtitle: String, onBack: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(14.dp))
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
    Spacer(modifier = Modifier.height(18.dp))
    Text(
        text = title,
        style = MaterialTheme.typography.displaySmall,
        color = HocoColors.TextPrimary
    )
    Spacer(modifier = Modifier.height(6.dp))
    Text(
        text = subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = HocoColors.TextSecondary
    )
}

@Composable
private fun HostSetupContent(
    mode: RoomNetworkMode,
    displayName: String,
    roomName: String,
    passphrase: String,
    permissionHint: String?,
    onModeChange: (RoomNetworkMode) -> Unit,
    onDisplayNameChange: (String) -> Unit,
    onRoomNameChange: (String) -> Unit,
    onPassphraseChange: (String) -> Unit,
    onBack: () -> Unit,
    onStart: () -> Unit,
    onStartManualHost: () -> Unit
) {
    val isSharedWifi = mode == RoomNetworkMode.SHARED_WIFI
    val supportsCustomHotspot = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val nameValid = if (isSharedWifi) {
        HotspotController.validateSsid(roomName) != null
    } else {
        !supportsCustomHotspot || HotspotController.formatP2pNetworkName(roomName) != null
    }
    val passValid = if (isSharedWifi || supportsCustomHotspot) {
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
            subtitle = if (isSharedWifi) {
                "Everyone on the same Wi-Fi can join using the 6-digit code. Zero data used."
            } else {
                "Creates a direct Wi-Fi room when no router is nearby."
            },
            onBack = onBack
        )

        Spacer(modifier = Modifier.height(18.dp))
        ModeToggleRow(mode = mode, onModeChange = onModeChange)
        Spacer(modifier = Modifier.height(16.dp))

        MatteGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = displayName,
                    onValueChange = onDisplayNameChange,
                    label = { Text("Your name") },
                    singleLine = true,
                    colors = glassFieldColors(),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                if (isSharedWifi || supportsCustomHotspot) {
                    val maxLen = if (isSharedWifi) HotspotController.MAX_SSID_BYTES else HotspotController.MAX_CUSTOM_NAME_BYTES
                    OutlinedTextField(
                        value = roomName,
                        onValueChange = onRoomNameChange,
                        label = { Text("Room name (up to $maxLen chars)") },
                        prefix = if (!isSharedWifi) {
                            { Text(HotspotController.P2P_PREFIX, color = HocoColors.TextMuted) }
                        } else {
                            null
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false
                        ),
                        colors = glassFieldColors(),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (roomName.isNotEmpty() && !nameValid) {
                        Text(
                            text = "Enter a valid room name (up to $maxLen characters).",
                            style = MaterialTheme.typography.labelMedium,
                            color = HocoColors.AccentCoral
                        )
                    }

                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = onPassphraseChange,
                        label = { Text("Password (8–63 characters)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            autoCorrectEnabled = false
                        ),
                        colors = glassFieldColors(),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (passphrase.isNotEmpty() && !passValid) {
                        Text(
                            text = "Use 8–63 standard keyboard characters for the password.",
                            style = MaterialTheme.typography.labelMedium,
                            color = HocoColors.AccentCoral
                        )
                    }
                } else {
                    Text(
                        text = "On Android 9 and older, your phone assigns the hotspot name automatically. A 6-digit room code will still be shown.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = HocoColors.TextSecondary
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
                    onClick = onStart,
                    enabled = canStart,
                    shape = RoundedCornerShape(16.dp),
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
                        text = if (isSharedWifi) "Start Wi-Fi Room" else "Start Hotspot Room",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        TextButton(
            onClick = onStartManualHost,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Text(
                text = "Use phone's own hotspot instead",
                style = MaterialTheme.typography.labelLarge,
                color = HocoColors.TextSecondary
            )
        }
    }
}

@Composable
private fun JoinContent(
    mode: RoomNetworkMode,
    displayName: String,
    ssid: String,
    passphrase: String,
    roomPin: String,
    hostIp: String,
    permissionHint: String?,
    onModeChange: (RoomNetworkMode) -> Unit,
    onDisplayNameChange: (String) -> Unit,
    onSsidChange: (String) -> Unit,
    onPassphraseChange: (String) -> Unit,
    onRoomPinChange: (String) -> Unit,
    onHostIpChange: (String) -> Unit,
    onBack: () -> Unit,
    onConnectHotspot: () -> Unit,
    onConnectSharedWifi: () -> Unit
) {
    val isSharedWifi = mode == RoomNetworkMode.SHARED_WIFI
    val canJoinHotspot = HotspotController.validateSsid(ssid) != null &&
        HotspotController.validatePassphrase(passphrase) != null
    val canJoinWifi = roomPin.length == 6

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        BackHeader(
            title = "Join a Room",
            subtitle = if (isSharedWifi) {
                "Enter the 6-digit room code from the host on your Wi-Fi (or hotspot)."
            } else {
                "Type the private hotspot name and password shown on the host phone."
            },
            onBack = onBack
        )

        Spacer(modifier = Modifier.height(18.dp))
        ModeToggleRow(mode = mode, onModeChange = onModeChange)
        Spacer(modifier = Modifier.height(16.dp))

        MatteGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = displayName,
                    onValueChange = onDisplayNameChange,
                    label = { Text("Your name") },
                    singleLine = true,
                    colors = glassFieldColors(),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                if (isSharedWifi) {
                    OutlinedTextField(
                        value = roomPin,
                        onValueChange = onRoomPinChange,
                        label = { Text("6-digit room code") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            autoCorrectEnabled = false
                        ),
                        colors = glassFieldColors(),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = hostIp,
                        onValueChange = onHostIpChange,
                        label = { Text("Host IP (optional, if auto-find fails)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            autoCorrectEnabled = false
                        ),
                        colors = glassFieldColors(),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    OutlinedTextField(
                        value = ssid,
                        onValueChange = onSsidChange,
                        label = { Text("Room name (Wi-Fi name)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false
                        ),
                        colors = glassFieldColors(),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = onPassphraseChange,
                        label = { Text("Password (8–63 characters)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            autoCorrectEnabled = false
                        ),
                        colors = glassFieldColors(),
                        shape = RoundedCornerShape(16.dp),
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
                    onClick = if (isSharedWifi) onConnectSharedWifi else onConnectHotspot,
                    enabled = if (isSharedWifi) canJoinWifi else canJoinHotspot,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isSharedWifi) HocoColors.AccentEmerald else HocoColors.AccentMist,
                        contentColor = HocoColors.DarkInk,
                        disabledContainerColor = HocoColors.GlassFillStrong,
                        disabledContentColor = HocoColors.TextMuted
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                ) {
                    Text(
                        text = if (isSharedWifi) "Join Wi-Fi Room" else "Connect",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionContent(
    state: IntercomUiState,
    joinPin: String,
    joinHostIp: String,
    onJoinPinChange: (String) -> Unit,
    onJoinHostIpChange: (String) -> Unit,
    onPttChanged: (Boolean) -> Unit,
    onToggleNoiseSuppression: (Boolean) -> Unit,
    onSendMessage: (String) -> Unit,
    onStartManualHost: () -> Unit,
    onRetryHost: () -> Unit,
    onJoinSharedWifi: () -> Unit,
    onRetryJoin: () -> Unit,
    onLeaveSession: () -> Unit
) {
    var activeTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Talk, 1 = Chat
    var seenMsgCount by rememberSaveable { mutableIntStateOf(state.messages.size) }
    var draftMessage by rememberSaveable { mutableStateOf("") }
    var showCredsWhileConnected by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(activeTab, state.messages.size) {
        if (activeTab == 1) {
            seenMsgCount = state.messages.size
        }
    }
    val unreadCount = if (activeTab == 1) 0 else (state.messages.size - seenMsgCount).coerceAtLeast(0)

    val statusColor = when (state.phase) {
        ConnectionPhase.CONNECTED -> HocoColors.AccentEmerald
        ConnectionPhase.WAITING_FOR_PEER, ConnectionPhase.CONNECTING, ConnectionPhase.STARTING ->
            HocoColors.AccentAmber
        ConnectionPhase.DISCONNECTED, ConnectionPhase.ERROR -> HocoColors.AccentCoral
        ConnectionPhase.IDLE -> HocoColors.AccentMist
    }

    val memberCount = state.participants.size
    val statusLabel = when (state.phase) {
        ConnectionPhase.STARTING -> "Starting room…"
        ConnectionPhase.WAITING_FOR_PEER -> "Waiting for members"
        ConnectionPhase.CONNECTING -> "Connecting…"
        ConnectionPhase.CONNECTED -> if (memberCount >= 2) "Connected · $memberCount in room" else "Connected · Encrypted"
        ConnectionPhase.DISCONNECTED -> "Disconnected"
        ConnectionPhase.ERROR -> "Couldn't connect"
        ConnectionPhase.IDLE -> "Ready"
    }

    val talkingOthers = state.participants.filter { !it.isSelf && it.isTalking }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Top status + Leave
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            MatteGlassPill(
                fillColor = HocoColors.GlassFillStrong,
                borderTint = statusColor.copy(alpha = 0.45f)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    if (state.phase == ConnectionPhase.CONNECTED) {
                        Icon(
                            imageVector = HocoIcons.Lock,
                            contentDescription = "Encrypted",
                            tint = HocoColors.AccentEmerald,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                    }
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = HocoColors.TextPrimary
                    )
                }
            }

            MatteGlassPill(
                fillColor = HocoColors.GlassFill,
                borderTint = HocoColors.GlassBorder,
                modifier = Modifier.clickable(onClick = onLeaveSession)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                ) {
                    Icon(
                        imageVector = HocoIcons.Close,
                        contentDescription = "Leave room",
                        tint = HocoColors.TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Leave",
                        style = MaterialTheme.typography.labelLarge,
                        color = HocoColors.TextPrimary
                    )
                }
            }
        }

        // Audio route + Noise filter (Raw lossless bypass when off)
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            AudioRoutePill(
                audioRoute = state.audioRoute,
                compact = false,
                modifier = Modifier.weight(1f)
            )
            NoiseFilterChip(
                enabled = state.noiseSuppressionEnabled,
                onToggle = { onToggleNoiseSuppression(!state.noiseSuppressionEnabled) }
            )
        }

        // Live participant strip
        if (state.participants.isNotEmpty()) {
            ParticipantsStrip(participants = state.participants)
        }

        // Talk / Chat tab switcher
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            ModePill(
                label = "Talk",
                selected = activeTab == 0,
                accent = HocoColors.AccentEmerald,
                modifier = Modifier.weight(1f),
                onClick = { activeTab = 0 }
            )
            MatteGlassPill(
                modifier = Modifier
                    .weight(1f)
                    .clickable { activeTab = 1 },
                fillColor = if (activeTab == 1) HocoColors.AccentMist.copy(alpha = 0.22f) else HocoColors.GlassFillSubtle,
                borderTint = if (activeTab == 1) HocoColors.AccentMist.copy(alpha = 0.65f) else HocoColors.GlassBorder
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 11.dp)
                ) {
                    Text(
                        text = "Chat",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (activeTab == 1) HocoColors.TextPrimary else HocoColors.TextSecondary
                    )
                    if (unreadCount > 0) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(HocoColors.AccentMist)
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = unreadCount.toString(),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = HocoColors.DarkInk
                            )
                        }
                    }
                }
            }
        }

        if (activeTab == 0) {
            // TALK TAB
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val creds = state.credentials
                    if (state.role == SessionRole.HOST && creds != null) {
                        val shouldShowCard = state.phase != ConnectionPhase.CONNECTED || showCredsWhileConnected
                        if (state.phase == ConnectionPhase.CONNECTED) {
                            Text(
                                text = if (showCredsWhileConnected) "Hide room details" else "Show room details",
                                style = MaterialTheme.typography.labelMedium,
                                color = HocoColors.TextSecondary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { showCredsWhileConnected = !showCredsWhileConnected }
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                        AnimatedVisibility(visible = shouldShowCard) {
                            CredentialsCard(creds = creds)
                        }
                    }

                    if (state.errorMessage != null) {
                        ErrorRecoveryCard(
                            state = state,
                            joinPin = joinPin,
                            joinHostIp = joinHostIp,
                            onJoinPinChange = onJoinPinChange,
                            onJoinHostIpChange = onJoinHostIpChange,
                            onStartManualHost = onStartManualHost,
                            onRetryHost = onRetryHost,
                            onJoinSharedWifi = onJoinSharedWifi,
                            onRetryJoin = onRetryJoin
                        )
                    }

                    val lastMsg = state.messages.lastOrNull()
                    if (lastMsg != null) {
                        MatteGlassCard(
                            cornerRadius = 14.dp,
                            fillColor = HocoColors.GlassFillSubtle,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { activeTab = 1 }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                            ) {
                                Icon(
                                    imageVector = HocoIcons.Chat,
                                    contentDescription = null,
                                    tint = HocoColors.AccentMist,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "${if (lastMsg.isLocal) "You" else lastMsg.senderName}: ${lastMsg.text}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = HocoColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp)
                ) {
                    if (state.phase == ConnectionPhase.CONNECTED && state.audioRoute == AudioRoute.SPEAKER_OR_EARPIECE) {
                        Text(
                            text = "Tip: plug in earphones for best lossless clarity",
                            style = MaterialTheme.typography.labelMedium,
                            color = HocoColors.AccentAmber,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(bottom = 10.dp)
                        )
                    }

                    PushToTalkPad(
                        enabled = state.phase == ConnectionPhase.CONNECTED,
                        isLocalTalking = state.isLocalTalking,
                        isPeerTalking = state.isPeerTalking,
                        activeLevel = if (state.isLocalTalking) state.localLevel else state.peerLevel,
                        onPttChanged = onPttChanged
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    val talkStatus = when {
                        state.isLocalTalking -> "Release to listen"
                        talkingOthers.size == 1 -> "${talkingOthers.first().name} is speaking…"
                        talkingOthers.size > 1 -> "${talkingOthers.size} people speaking…"
                        state.isPeerTalking -> "Someone is speaking…"
                        state.phase == ConnectionPhase.CONNECTED -> "Hold to talk  •  or Volume Down"
                        else -> state.statusMessage
                    }
                    Text(
                        text = talkStatus,
                        style = MaterialTheme.typography.bodyMedium,
                        color = HocoColors.TextSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            // CHAT TAB
            ChatPanel(
                messages = state.messages,
                draft = draftMessage,
                onDraftChange = { draftMessage = it.take(400) },
                onSend = {
                    val text = draftMessage.trim()
                    if (text.isNotEmpty()) {
                        onSendMessage(text)
                        draftMessage = ""
                    }
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ParticipantsStrip(participants: List<RoomParticipant>) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
    ) {
        participants.forEach { member ->
            val dotColor = if (member.isTalking) HocoColors.AccentEmerald else HocoColors.TextMuted.copy(alpha = 0.55f)
            MatteGlassPill(
                fillColor = if (member.isTalking) HocoColors.AccentEmerald.copy(alpha = 0.16f) else HocoColors.GlassFillSubtle,
                borderTint = if (member.isTalking) HocoColors.AccentEmerald.copy(alpha = 0.5f) else HocoColors.GlassBorderSubtle
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = buildString {
                            append(member.name)
                            if (member.isSelf) append(" (you)")
                            else if (member.isHost) append(" · host")
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (member.isTalking) HocoColors.TextPrimary else HocoColors.TextSecondary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatPanel(
    messages: List<ChatMessage>,
    draft: String,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        MatteGlassCard(
            cornerRadius = 20.dp,
            fillColor = HocoColors.GlassFillSubtle,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (messages.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp)
                ) {
                    Text(
                        text = "No messages yet.\nEverything sent here is encrypted and saved locally on your phone.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = HocoColors.TextMuted,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp)
                ) {
                    items(messages, key = { it.id }) { msg ->
                        MessageBubble(msg)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = onDraftChange,
                placeholder = { Text("Message everyone…", color = HocoColors.TextMuted) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Send
                ),
                keyboardActions = KeyboardActions(onSend = { onSend() }),
                colors = glassFieldColors(),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.weight(1f)
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (draft.isNotBlank()) HocoColors.AccentMist else HocoColors.GlassFillStrong)
                    .clickable(enabled = draft.isNotBlank(), onClick = onSend)
            ) {
                Icon(
                    imageVector = HocoIcons.Send,
                    contentDescription = "Send",
                    tint = if (draft.isNotBlank()) HocoColors.DarkInk else HocoColors.TextMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun MessageBubble(msg: ChatMessage) {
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
                .clip(RoundedCornerShape(16.dp))
                .background(
                    if (msg.isLocal) HocoColors.AccentMist.copy(alpha = 0.22f)
                    else HocoColors.GlassFillStrong
                )
                .border(
                    width = 1.dp,
                    color = if (msg.isLocal) HocoColors.AccentMist.copy(alpha = 0.42f)
                    else HocoColors.GlassBorderSubtle,
                    shape = RoundedCornerShape(16.dp)
                )
                .padding(horizontal = 13.dp, vertical = 9.dp)
        ) {
            Text(
                text = msg.text,
                style = MaterialTheme.typography.bodyMedium,
                color = HocoColors.TextPrimary
            )
        }
    }
}

@Composable
private fun SavedMessagesContent(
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
                    Text(
                        text = "No saved conversations yet.\nJoin a room and send a message to keep it here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = HocoColors.TextMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp)
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(savedRooms.entries.toList(), key = { it.key }) { (roomKey, msgs) ->
                        val last = msgs.lastOrNull()
                        MatteGlassCard(
                            cornerRadius = 18.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectRoom(roomKey) }
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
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
                                        text = "${msgs.size} msg${if (msgs.size == 1) "" else "s"}",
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
                        .clip(RoundedCornerShape(14.dp))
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
                cornerRadius = 20.dp,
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

@Composable
private fun ErrorRecoveryCard(
    state: IntercomUiState,
    joinPin: String,
    joinHostIp: String,
    onJoinPinChange: (String) -> Unit,
    onJoinHostIpChange: (String) -> Unit,
    onStartManualHost: () -> Unit,
    onRetryHost: () -> Unit,
    onJoinSharedWifi: () -> Unit,
    onRetryJoin: () -> Unit
) {
    val creds = state.credentials
    MatteGlassCard(
        cornerRadius = 18.dp,
        fillColor = HocoColors.AccentCoral.copy(alpha = 0.14f),
        borderTint = HocoColors.AccentCoral.copy(alpha = 0.42f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = state.errorMessage.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = HocoColors.TextPrimary
            )
            if (state.canFallbackToManualHotspot) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onStartManualHost,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HocoColors.AccentMist,
                            contentColor = HocoColors.DarkInk
                        )
                    ) {
                        Text("Use phone's own hotspot")
                    }
                    TextButton(onClick = onRetryHost) {
                        Text("Retry", color = HocoColors.TextPrimary)
                    }
                }
            } else if (state.role == SessionRole.JOIN) {
                OutlinedTextField(
                    value = joinPin,
                    onValueChange = onJoinPinChange,
                    label = { Text("6-digit room code") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        autoCorrectEnabled = false
                    ),
                    colors = glassFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = joinHostIp,
                    onValueChange = onJoinHostIpChange,
                    label = { Text("Host IP (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        autoCorrectEnabled = false
                    ),
                    colors = glassFieldColors(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onJoinSharedWifi,
                        enabled = joinPin.length == 6,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HocoColors.AccentMist,
                            contentColor = HocoColors.DarkInk,
                            disabledContainerColor = HocoColors.GlassFillStrong,
                            disabledContentColor = HocoColors.TextMuted
                        )
                    ) {
                        Text("Connect directly")
                    }
                    if (creds != null && !creds.isManualHotspot) {
                        TextButton(onClick = onRetryJoin) {
                            Text("Retry", color = HocoColors.TextPrimary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CredentialsCard(creds: HotspotCredentials) {
    val context = LocalContext.current
    var copied by rememberSaveable { mutableStateOf(false) }
    val code = creds.roomCode.ifEmpty { creds.passphrase }
    val formattedCode = if (code.length == 6) {
        "${code.substring(0, 3)} ${code.substring(3, 6)}"
    } else {
        code
    }

    MatteGlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (creds.isSharedWifi) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Same Wi-Fi room · share code",
                        style = MaterialTheme.typography.labelLarge,
                        color = HocoColors.AccentEmerald
                    )
                    CopyButton(copied = copied) {
                        val clip = buildString {
                            append("Room: ").append(creds.ssid)
                            append("\nRoom code: ").append(code)
                            if (creds.hostIp.isNotEmpty()) {
                                append("\nHost IP: ").append(creds.hostIp)
                            }
                        }
                        copySensitive(context, "hoco room", clip)
                        copied = true
                    }
                }
                CredentialRow(label = "Room", value = creds.ssid)
                CredentialRow(label = "Room code", value = formattedCode)
                if (creds.hostIp.isNotEmpty()) {
                    CredentialRow(label = "Host IP", value = creds.hostIp)
                }
                Text(
                    text = "Anyone on this Wi-Fi can join with the 6-digit code. Use Host IP only if auto-find is blocked.",
                    style = MaterialTheme.typography.labelMedium,
                    color = HocoColors.TextMuted
                )
            } else if (creds.isManualHotspot) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Use your phone's hotspot",
                        style = MaterialTheme.typography.titleMedium,
                        color = HocoColors.TextPrimary
                    )
                    CopyButton(copied = copied, label = if (copied) "Copied" else "Copy code") {
                        copySensitive(context, "hoco room code", code)
                        copied = true
                    }
                }
                Text(
                    text = "1. Turn on Mobile Hotspot in phone Settings.\n2. Ask members to join it, pick \"Same Wi-Fi\" in Join, and enter this code:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = HocoColors.TextSecondary
                )
                CredentialRow(label = "Room code", value = formattedCode)
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Room details",
                        style = MaterialTheme.typography.labelLarge,
                        color = HocoColors.TextSecondary
                    )
                    CopyButton(copied = copied) {
                        val clip = buildString {
                            append("Name: ").append(creds.ssid)
                            append("\nPassword: ").append(creds.passphrase)
                            if (creds.roomCode.isNotEmpty()) {
                                append("\nRoom code: ").append(creds.roomCode)
                            }
                        }
                        copySensitive(context, "hoco room", clip)
                        copied = true
                    }
                }
                CredentialRow(label = "Name", value = creds.ssid)
                CredentialRow(label = "Password", value = creds.passphrase)
                if (creds.roomCode.isNotEmpty()) {
                    CredentialRow(label = "Room code", value = formattedCode)
                    Text(
                        text = "Or join this Wi-Fi in Settings and enter the 6-digit code.",
                        style = MaterialTheme.typography.labelMedium,
                        color = HocoColors.TextMuted
                    )
                }
            }
        }
    }
}

@Composable
private fun CopyButton(
    copied: Boolean,
    label: String = if (copied) "Copied" else "Copy",
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Icon(
            imageVector = HocoIcons.Copy,
            contentDescription = label,
            tint = HocoColors.AccentMist,
            modifier = Modifier.size(15.dp)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = HocoColors.AccentMist
        )
    }
}

@Composable
private fun CredentialRow(label: String, value: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(HocoColors.GlassFillSubtle)
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = HocoColors.TextMuted
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp
            ),
            color = HocoColors.TextPrimary,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}

@Composable
private fun AudioRoutePill(
    audioRoute: AudioRoute,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val (label, icon, tint) = when (audioRoute) {
        AudioRoute.WIRED_HEADSET -> Triple("Wired earphones", HocoIcons.Headphones, HocoColors.AccentEmerald)
        AudioRoute.BLUETOOTH -> Triple("Bluetooth", HocoIcons.Bluetooth, HocoColors.AccentAmber)
        AudioRoute.SPEAKER_OR_EARPIECE -> Triple(
            if (compact) "No earphones" else "Phone speaker",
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
                maxLines = 1
            )
        }
    }
}

@Composable
private fun NoiseFilterChip(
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
                text = if (enabled) "Voice filter on" else "Lossless raw",
                style = MaterialTheme.typography.labelMedium,
                color = HocoColors.TextPrimary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun PushToTalkPad(
    enabled: Boolean,
    isLocalTalking: Boolean,
    isPeerTalking: Boolean,
    activeLevel: Float,
    onPttChanged: (Boolean) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val haloSize by animateDpAsState(
        targetValue = 196.dp + (activeLevel.coerceIn(0f, 1f) * 34f).dp,
        animationSpec = spring(stiffness = 380f),
        label = "pttHalo"
    )
    val buttonScale by animateFloatAsState(
        targetValue = if (isLocalTalking) 0.94f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "pttScale"
    )
    val accent by animateColorAsState(
        targetValue = when {
            isLocalTalking -> HocoColors.AccentEmerald
            isPeerTalking -> HocoColors.AccentMist
            enabled -> HocoColors.TextPrimary
            else -> HocoColors.TextMuted
        },
        animationSpec = tween(durationMillis = 180),
        label = "pttAccent"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(236.dp)
    ) {
        if (isLocalTalking || isPeerTalking) {
            Box(
                modifier = Modifier
                    .size(haloSize)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.14f))
                    .border(1.dp, accent.copy(alpha = 0.34f), CircleShape)
            )
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(192.dp)
                .scale(buttonScale)
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        colors = when {
                            isLocalTalking -> listOf(
                                HocoColors.AccentEmerald.copy(alpha = 0.38f),
                                HocoColors.AccentEmerald.copy(alpha = 0.22f)
                            )
                            isPeerTalking -> listOf(
                                HocoColors.AccentMist.copy(alpha = 0.30f),
                                HocoColors.AccentMist.copy(alpha = 0.16f)
                            )
                            else -> listOf(
                                HocoColors.GlassFillStrong,
                                HocoColors.GlassFill
                            )
                        }
                    )
                )
                .border(
                    width = 1.5.dp,
                    brush = Brush.verticalGradient(
                        colors = listOf(accent.copy(alpha = if (enabled) 0.55f else 0.20f), HocoColors.GlassBorderSubtle)
                    ),
                    shape = CircleShape
                )
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onPttChanged(true)
                        try {
                            waitForUpOrCancellation()
                        } finally {
                            onPttChanged(false)
                        }
                    }
                }
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = HocoIcons.Mic,
                    contentDescription = "Hold to talk",
                    tint = accent,
                    modifier = Modifier.size(44.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = when {
                        isLocalTalking -> "Talking…"
                        isPeerTalking -> "Listening"
                        enabled -> "Hold to talk"
                        else -> "Waiting"
                    },
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 18.sp
                    ),
                    color = accent
                )
            }
        }
    }
}

@Composable
private fun glassFieldColors() = OutlinedTextFieldDefaults.colors(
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

private fun sanitizeCustomRoomName(input: String): String {
    val cleaned = input
        .replace("\r", "")
        .replace("\n", "")
        .replace("\u0000", "")
        .removePrefix(HotspotController.P2P_PREFIX)
    return trimToUtf8Bytes(cleaned, HotspotController.MAX_CUSTOM_NAME_BYTES)
}

private fun sanitizeSharedRoomName(input: String): String {
    val cleaned = input
        .replace("\r", "")
        .replace("\n", "")
        .replace("\u0000", "")
    return trimToUtf8Bytes(cleaned, HotspotController.MAX_SSID_BYTES)
}

private fun trimToUtf8Bytes(text: String, maxBytes: Int): String {
    var end = text.length
    while (end > 0 && text.substring(0, end).toByteArray(Charsets.UTF_8).size > maxBytes) {
        end--
    }
    return text.substring(0, end)
}

private fun formatClockTime(timestampMs: Long): String {
    return try {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestampMs))
    } catch (_: Throwable) {
        ""
    }
}

private fun copySensitive(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText(label, text)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    cm.setPrimaryClip(clip)
}
