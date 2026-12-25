package com.hoco.intercom.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hoco.intercom.model.AudioRoute
import com.hoco.intercom.model.ChatMessage
import com.hoco.intercom.model.ConnectionPhase
import com.hoco.intercom.model.HotspotCredentials
import com.hoco.intercom.model.IntercomUiState
import com.hoco.intercom.model.RoomParticipant
import com.hoco.intercom.model.SessionRole
import com.hoco.intercom.protocol.HocoPacket
import com.hoco.intercom.security.HocoCrypto
import com.hoco.intercom.ui.components.HocoIcons
import com.hoco.intercom.ui.components.MatteGlassCard
import com.hoco.intercom.ui.components.MatteGlassPill
import com.hoco.intercom.ui.theme.HocoColors

@Composable
internal fun SessionContent(
    state: IntercomUiState,
    joinCode: String,
    joinHostIp: String,
    onJoinCodeChange: (String) -> Unit,
    onJoinHostIpChange: (String) -> Unit,
    onPttChanged: (Boolean) -> Unit,
    onToggleNoiseSuppression: (Boolean) -> Unit,
    onToggleVolumeKeyPtt: (Boolean) -> Unit,
    onSendMessage: (String) -> Unit,
    onStartManualHost: () -> Unit,
    onRetrySession: () -> Unit,
    onJoinSharedWifi: () -> Unit,
    onJoinDirectHotspot: (ssid: String, passphrase: String, hostIp: String) -> Unit,
    onLeaveSession: () -> Unit
) {
    var activeTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Talk, 1 = Chat
    var seenMsgCount by rememberSaveable { mutableIntStateOf(state.messages.size) }
    var lastSeenRoomKey by rememberSaveable { mutableStateOf(state.roomKey) }
    var draftMessage by rememberSaveable { mutableStateOf("") }
    var showCredsWhileConnected by rememberSaveable { mutableStateOf(false) }

    // Back returns Chat -> Talk; on error/disconnected screens Back leaves cleanly.
    BackHandler(enabled = activeTab == 1 || state.phase == ConnectionPhase.ERROR || state.phase == ConnectionPhase.DISCONNECTED) {
        if (activeTab == 1) {
            activeTab = 0
        } else {
            onLeaveSession()
        }
    }

    // Reset unread baseline when roomKey resolves on join so old saved history doesn't appear unread.
    LaunchedEffect(state.roomKey, activeTab, state.messages.size) {
        if (state.roomKey != lastSeenRoomKey) {
            lastSeenRoomKey = state.roomKey
            seenMsgCount = state.messages.size
        } else if (activeTab == 1) {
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
        ConnectionPhase.DISCONNECTED -> state.statusMessage.ifEmpty { "Disconnected" }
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

        // Audio route + Noise filter + Opt-in Volume-Down PTT toggle
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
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
            VolumePttChip(
                enabled = state.volumeKeyPttEnabled,
                onToggle = { onToggleVolumeKeyPtt(!state.volumeKeyPttEnabled) }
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
                            joinCode = joinCode,
                            joinHostIp = joinHostIp,
                            onJoinCodeChange = onJoinCodeChange,
                            onJoinHostIpChange = onJoinHostIpChange,
                            onStartManualHost = onStartManualHost,
                            onRetrySession = onRetrySession,
                            onJoinSharedWifi = onJoinSharedWifi,
                            onJoinDirectHotspot = onJoinDirectHotspot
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
                        state.phase == ConnectionPhase.CONNECTED -> if (state.volumeKeyPttEnabled) {
                            "Hold to talk  •  or Volume Down"
                        } else {
                            "Hold to talk"
                        }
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
                canSend = state.phase == ConnectionPhase.CONNECTED,
                draft = draftMessage,
                onDraftChange = { draftMessage = trimToUtf8Bytes(it, HocoPacket.MAX_CHAT_BYTES) },
                onSend = {
                    val text = draftMessage.trim()
                    if (text.isNotEmpty() && state.phase == ConnectionPhase.CONNECTED) {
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
private fun VolumePttChip(
    enabled: Boolean,
    onToggle: () -> Unit
) {
    val tint = if (enabled) HocoColors.AccentAmber else HocoColors.TextSecondary
    MatteGlassPill(
        fillColor = if (enabled) HocoColors.AccentAmber.copy(alpha = 0.16f) else HocoColors.GlassFillSubtle,
        borderTint = if (enabled) tint.copy(alpha = 0.48f) else HocoColors.GlassBorderSubtle,
        modifier = Modifier.clickable(onClick = onToggle)
    ) {
        Text(
            text = if (enabled) "Vol PTT" else "Vol norm",
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) HocoColors.TextPrimary else HocoColors.TextSecondary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp)
        )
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
    canSend: Boolean,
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

        val sendReady = canSend && draft.isNotBlank()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = onDraftChange,
                enabled = canSend,
                placeholder = {
                    Text(
                        if (canSend) "Message everyone…" else "Connect to send messages…",
                        color = HocoColors.TextMuted
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Send
                ),
                keyboardActions = KeyboardActions(onSend = { if (sendReady) onSend() }),
                colors = glassFieldColors(),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.weight(1f)
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (sendReady) HocoColors.AccentMist else HocoColors.GlassFillStrong)
                    .clickable(enabled = sendReady, onClick = onSend)
            ) {
                Icon(
                    imageVector = HocoIcons.Send,
                    contentDescription = "Send",
                    tint = if (sendReady) HocoColors.DarkInk else HocoColors.TextMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun ErrorRecoveryCard(
    state: IntercomUiState,
    joinCode: String,
    joinHostIp: String,
    onJoinCodeChange: (String) -> Unit,
    onJoinHostIpChange: (String) -> Unit,
    onStartManualHost: () -> Unit,
    onRetrySession: () -> Unit,
    onJoinSharedWifi: () -> Unit,
    onJoinDirectHotspot: (ssid: String, passphrase: String, hostIp: String) -> Unit
) {
    val creds = state.credentials
    val isPrivateHotspotJoin = state.role == SessionRole.JOIN &&
        creds != null &&
        !creds.isSharedWifi &&
        !creds.isManualHotspot &&
        creds.passphrase.isNotEmpty()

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
            if (state.role == SessionRole.HOST) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.canFallbackToManualHotspot) {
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
                    }
                    Button(
                        onClick = onRetrySession,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.canFallbackToManualHotspot) HocoColors.GlassFillStrong else HocoColors.AccentMist,
                            contentColor = if (state.canFallbackToManualHotspot) HocoColors.TextPrimary else HocoColors.DarkInk
                        )
                    ) {
                        Text("Retry")
                    }
                }
            } else if (state.role == SessionRole.JOIN) {
                if (!isPrivateHotspotJoin) {
                    OutlinedTextField(
                        value = joinCode,
                        onValueChange = onJoinCodeChange,
                        label = { Text("10-character room code") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            keyboardType = KeyboardType.Ascii,
                            autoCorrectEnabled = false
                        ),
                        colors = glassFieldColors(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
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
                    if (isPrivateHotspotJoin) {
                        Button(
                            onClick = { onJoinDirectHotspot(creds.ssid, creds.passphrase, joinHostIp) },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = HocoColors.AccentMist,
                                contentColor = HocoColors.DarkInk
                            )
                        ) {
                            Text("Connect directly")
                        }
                    } else {
                        Button(
                            onClick = onJoinSharedWifi,
                            enabled = HocoCrypto.normalizeRoomCode(joinCode) != null,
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
                    }
                    TextButton(onClick = onRetrySession) {
                        Text("Retry", color = HocoColors.TextPrimary)
                    }
                }
            }
        }
    }
}

@Composable
private fun CredentialsCard(creds: HotspotCredentials) {
    val context = LocalContext.current
    var copied by rememberSaveable(creds.roomCode, creds.passphrase, creds.ssid) { mutableStateOf(false) }
    val formattedCode = HocoCrypto.formatRoomCode(creds.roomCode)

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
                            append("\nRoom code: ").append(formattedCode)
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
                    text = "Anyone on this Wi-Fi can join with this room code. Use Host IP only if auto-find is blocked.",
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
                        copySensitive(context, "hoco room code", formattedCode)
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
                        text = "Private hotspot details",
                        style = MaterialTheme.typography.labelLarge,
                        color = HocoColors.TextSecondary
                    )
                    CopyButton(copied = copied) {
                        val clip = buildString {
                            append("Name: ").append(creds.ssid)
                            append("\nPassword: ").append(creds.passphrase)
                            if (creds.hostIp.isNotEmpty()) {
                                append("\nHost IP: ").append(creds.hostIp)
                            }
                        }
                        copySensitive(context, "hoco room", clip)
                        copied = true
                    }
                }
                CredentialRow(label = "Name", value = creds.ssid)
                CredentialRow(label = "Password", value = creds.passphrase)
                if (creds.hostIp.isNotEmpty()) {
                    CredentialRow(label = "Host IP", value = creds.hostIp)
                }
                Text(
                    text = "Join in hoco under Private Hotspot, or join this Wi-Fi in phone Settings and tap Connect directly.",
                    style = MaterialTheme.typography.labelMedium,
                    color = HocoColors.TextMuted
                )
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
