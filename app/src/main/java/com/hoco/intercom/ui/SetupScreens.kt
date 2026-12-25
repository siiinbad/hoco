package com.hoco.intercom.ui

import android.os.Build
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
                subtitle = "Connect with a room code or hotspot password",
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
internal fun HostSetupContent(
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
    val passValid = if (!isSharedWifi && supportsCustomHotspot) {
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
                "Generates a private 10-character room code for everyone on this Wi-Fi. Zero data used."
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

                    if (!isSharedWifi) {
                        OutlinedTextField(
                            value = passphrase,
                            onValueChange = onPassphraseChange,
                            label = { Text("Hotspot password (8–63 characters)") },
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
                    }
                } else {
                    Text(
                        text = "On Android 9 and older, your phone assigns the hotspot name and password automatically.",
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
internal fun JoinContent(
    mode: RoomNetworkMode,
    displayName: String,
    ssid: String,
    passphrase: String,
    roomCode: String,
    hostIp: String,
    permissionHint: String?,
    onModeChange: (RoomNetworkMode) -> Unit,
    onDisplayNameChange: (String) -> Unit,
    onSsidChange: (String) -> Unit,
    onPassphraseChange: (String) -> Unit,
    onRoomCodeChange: (String) -> Unit,
    onHostIpChange: (String) -> Unit,
    onBack: () -> Unit,
    onConnectHotspot: () -> Unit,
    onConnectSharedWifi: () -> Unit
) {
    val isSharedWifi = mode == RoomNetworkMode.SHARED_WIFI
    val canJoinHotspot = HotspotController.validateSsid(ssid) != null &&
        HotspotController.validatePassphrase(passphrase) != null
    val canJoinWifi = HocoCrypto.normalizeRoomCode(roomCode) != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        BackHeader(
            title = "Join a Room",
            subtitle = if (isSharedWifi) {
                "Enter the 10-character room code from the host on your Wi-Fi (or hotspot)."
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
                        value = roomCode,
                        onValueChange = onRoomCodeChange,
                        label = { Text("Room code (e.g. abcde-23456)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            keyboardType = KeyboardType.Ascii,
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
