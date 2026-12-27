package com.hoco.intercom.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.hoco.intercom.data.LocalStore
import com.hoco.intercom.model.ConnectionPhase
import com.hoco.intercom.model.IntercomUiState
import com.hoco.intercom.model.RoomAccess
import com.hoco.intercom.model.RoomNetworkMode
import com.hoco.intercom.security.HocoCrypto
import com.hoco.intercom.ui.components.MatteGlassBackdrop
import com.hoco.intercom.ui.theme.HocoColors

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
    onStartSharedWifiHost: (displayName: String, roomName: String, roomAccess: RoomAccess) -> Unit,
    onStartPrivateHotspotHost: (displayName: String, roomName: String, passphrase: String, roomAccess: RoomAccess) -> Unit,
    onStartManualHost: (displayName: String, roomAccess: RoomAccess) -> Unit,
    onJoinSharedWifi: (displayName: String, roomCode: String, hostIp: String) -> Unit,
    onJoinHotspot: (displayName: String, ssid: String, passphrase: String) -> Unit,
    onJoinDirectHotspot: (displayName: String, ssid: String, passphrase: String, hostIp: String) -> Unit,
    onStartRoomDiscovery: () -> Unit,
    onStopRoomDiscovery: () -> Unit,
    onApproveJoinRequest: (String) -> Unit,
    onDeclineJoinRequest: (String) -> Unit,
    onRetrySession: () -> Unit,
    onSendMessage: (String) -> Unit,
    onClearRoomMessages: (String) -> Unit,
    onPttChanged: (Boolean) -> Unit,
    onToggleNoiseSuppression: (Boolean) -> Unit,
    onToggleVolumeKeyPtt: (Boolean) -> Unit,
    onLeaveSession: () -> Unit
) {
    var subscreen by rememberSaveable { mutableStateOf(HomeSubscreen.NONE) }
    var displayName by rememberSaveable { mutableStateOf(initialDisplayName) }
    var hostMode by rememberSaveable { mutableStateOf(RoomNetworkMode.SHARED_WIFI) }
    var lastHotspotMode by rememberSaveable { mutableStateOf(RoomNetworkMode.PRIVATE_HOTSPOT) }
    var hostAccess by rememberSaveable { mutableStateOf(RoomAccess.PRIVATE) }
    var hostName by rememberSaveable { mutableStateOf("room-${HocoCrypto.generateRoomCode(4)}") }
    var hostPassword by rememberSaveable { mutableStateOf(HocoCrypto.generatePassphrase()) }
    var joinMode by rememberSaveable { mutableStateOf(RoomNetworkMode.SHARED_WIFI) }
    var joinSsid by rememberSaveable { mutableStateOf("") }
    var joinPassphrase by rememberSaveable { mutableStateOf("") }
    var joinCode by rememberSaveable { mutableStateOf("") }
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
        ConnectionPhase.WAITING_FOR_PEER,
        ConnectionPhase.CONNECTING,
        ConnectionPhase.AWAITING_APPROVAL,
        ConnectionPhase.STARTING ->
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
                        joinCode = joinCode,
                        joinHostIp = joinHostIp,
                        onJoinCodeChange = { joinCode = sanitizeRoomCodeInput(it) },
                        onJoinHostIpChange = { joinHostIp = it.filter { c -> c.isDigit() || c == '.' }.take(15) },
                        onPttChanged = onPttChanged,
                        onToggleNoiseSuppression = onToggleNoiseSuppression,
                        onToggleVolumeKeyPtt = onToggleVolumeKeyPtt,
                        onSendMessage = onSendMessage,
                        onStartManualHost = { onStartManualHost(displayName, hostAccess) },
                        onApproveJoinRequest = onApproveJoinRequest,
                        onDeclineJoinRequest = onDeclineJoinRequest,
                        onRetrySession = onRetrySession,
                        onJoinSharedWifi = { onJoinSharedWifi(displayName, joinCode, joinHostIp) },
                        onJoinDirectHotspot = { ssid, pass, ip ->
                            onJoinDirectHotspot(displayName, ssid, pass, ip)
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
                        lastHotspotMode = lastHotspotMode,
                        access = hostAccess,
                        displayName = displayName,
                        roomName = hostName,
                        passphrase = hostPassword,
                        permissionHint = permissionHint,
                        onModeChange = { newMode ->
                            if (newMode != RoomNetworkMode.SHARED_WIFI) {
                                lastHotspotMode = newMode
                            }
                            if (newMode == RoomNetworkMode.PRIVATE_HOTSPOT) {
                                hostName = sanitizeCustomRoomName(hostName)
                            }
                            hostMode = newMode
                        },
                        onAccessChange = { hostAccess = it },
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
                            when (hostMode) {
                                RoomNetworkMode.SHARED_WIFI -> onStartSharedWifiHost(displayName, hostName, hostAccess)
                                RoomNetworkMode.PRIVATE_HOTSPOT -> onStartPrivateHotspotHost(displayName, hostName, hostPassword, hostAccess)
                                RoomNetworkMode.PHONE_HOTSPOT -> onStartManualHost(displayName, hostAccess)
                            }
                        }
                    )
                }
                subscreen == HomeSubscreen.JOIN -> {
                    JoinContent(
                        mode = joinMode,
                        displayName = displayName,
                        ssid = joinSsid,
                        passphrase = joinPassphrase,
                        roomCode = joinCode,
                        hostIp = joinHostIp,
                        discoveredRooms = state.discoveredRooms,
                        isScanningRooms = state.isScanningRooms,
                        discoveryError = state.discoveryError,
                        permissionHint = permissionHint,
                        onModeChange = { joinMode = it },
                        onDisplayNameChange = updateDisplayName,
                        onSsidChange = { joinSsid = it.take(32) },
                        onPassphraseChange = { joinPassphrase = it.take(63) },
                        onRoomCodeChange = { joinCode = sanitizeRoomCodeInput(it) },
                        onHostIpChange = { joinHostIp = it.filter { c -> c.isDigit() || c == '.' }.take(15) },
                        onStartDiscovery = onStartRoomDiscovery,
                        onStopDiscovery = onStopRoomDiscovery,
                        onJoinPublicRoom = { room ->
                            joinCode = room.publicRoomCode
                            joinHostIp = room.hostIp
                            onJoinSharedWifi(displayName, room.publicRoomCode, room.hostIp)
                        },
                        onBack = { subscreen = HomeSubscreen.NONE },
                        onConnectHotspot = { onJoinHotspot(displayName, joinSsid, joinPassphrase) },
                        onConnectSharedWifi = { onJoinSharedWifi(displayName, joinCode, joinHostIp) }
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
