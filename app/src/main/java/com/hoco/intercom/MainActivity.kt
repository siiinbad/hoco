package com.hoco.intercom

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hoco.intercom.model.ConnectionPhase
import com.hoco.intercom.service.IntercomSessionController
import com.hoco.intercom.ui.HocoScreen
import com.hoco.intercom.ui.theme.HocoTheme

class MainActivity : ComponentActivity() {

    private var pendingAction: (() -> Unit)? = null
    private var pendingNeedsWifiPerm = false
    private var permissionHint by mutableStateOf<String?>(null)
    private var volumeKeyHeld = false
    private var notificationPromptShown = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val micGranted = results[Manifest.permission.RECORD_AUDIO]
            ?: hasPermission(Manifest.permission.RECORD_AUDIO)
        val wifiPermission = wifiRuntimePermission()
        val wifiGranted = !pendingNeedsWifiPerm ||
            (results[wifiPermission] ?: hasPermission(wifiPermission))

        if (micGranted && wifiGranted) {
            permissionHint = null
            val action = pendingAction
            pendingAction = null
            pendingNeedsWifiPerm = false
            action?.invoke()
        } else {
            pendingAction = null
            pendingNeedsWifiPerm = false
            permissionHint = when {
                !micGranted && !wifiGranted ->
                    "Allow Microphone and Nearby Wi-Fi access so hoco can connect and carry your voice."
                !micGranted ->
                    "Allow Microphone access so others can hear you when you hold the talk button."
                else ->
                    "Allow Nearby Wi-Fi access so hoco can create a Direct Hotspot."
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Protect room passwords/PINs from screenshots, screen recording, and tapjacking overlays.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.decorView.filterTouchesWhenObscured = true
        enableEdgeToEdge()
        IntercomSessionController.ensureInitialized(this)
        val initialDisplayName = IntercomSessionController.getDisplayName(this)

        setContent {
            HocoTheme {
                val state by IntercomSessionController.state.collectAsStateWithLifecycle()
                HocoScreen(
                    state = state,
                    initialDisplayName = initialDisplayName,
                    permissionHint = permissionHint,
                    onDisplayNameChanged = { name -> IntercomSessionController.setDisplayName(this, name) },
                    onStartSharedWifiHost = { displayName, roomName, roomAccess ->
                        runWithMicPermission {
                            IntercomSessionController.startSharedWifiHost(this, displayName, roomName, roomAccess)
                        }
                    },
                    onStartPrivateHotspotHost = { displayName, roomName, passphrase, roomAccess ->
                        runWithPermissions(needWifiPerm = true) {
                            IntercomSessionController.startHost(this, displayName, roomName, passphrase, roomAccess)
                        }
                    },
                    onStartManualHost = { displayName, roomAccess ->
                        runWithMicPermission {
                            IntercomSessionController.startManualHost(this, displayName, roomAccess)
                        }
                    },
                    onJoinSharedWifi = { displayName, roomCode, hostIp ->
                        runWithMicPermission {
                            IntercomSessionController.joinSharedWifi(this, displayName, roomCode, hostIp)
                        }
                    },
                    onJoinHotspot = { displayName, ssid, pass ->
                        runWithPermissions(needWifiPerm = true) {
                            IntercomSessionController.joinHotspot(this, displayName, ssid, pass)
                        }
                    },
                    onJoinDirectHotspot = { displayName, ssid, pass, hostIp ->
                        runWithMicPermission {
                            IntercomSessionController.joinDirectHotspot(this, displayName, ssid, pass, hostIp)
                        }
                    },
                    onStartRoomDiscovery = {
                        IntercomSessionController.startRoomDiscovery(this)
                    },
                    onStopRoomDiscovery = {
                        IntercomSessionController.stopRoomDiscovery()
                    },
                    onApproveJoinRequest = { key ->
                        IntercomSessionController.approveJoinRequest(key)
                    },
                    onDeclineJoinRequest = { key ->
                        IntercomSessionController.declineJoinRequest(key)
                    },
                    onRetrySession = {
                        IntercomSessionController.retryLastSession(this)
                    },
                    onSendMessage = { text -> IntercomSessionController.sendChatMessage(text) },
                    onClearRoomMessages = { roomKey ->
                        IntercomSessionController.clearRoomMessages(this, roomKey)
                    },
                    onPttChanged = { pressed -> IntercomSessionController.setPttPressed(pressed) },
                    onToggleNoiseSuppression = { enabled ->
                        IntercomSessionController.setNoiseSuppression(enabled)
                    },
                    onToggleVolumeKeyPtt = { enabled ->
                        IntercomSessionController.setVolumeKeyPttEnabled(this, enabled)
                    },
                    onLeaveSession = { IntercomSessionController.leaveSession(this) }
                )
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val current = IntercomSessionController.state.value
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN &&
            current.volumeKeyPttEnabled &&
            current.phase == ConnectionPhase.CONNECTED
        ) {
            if (!volumeKeyHeld) {
                volumeKeyHeld = true
                IntercomSessionController.setPttPressed(true)
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && volumeKeyHeld) {
            volumeKeyHeld = false
            IntercomSessionController.setPttPressed(false)
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onPause() {
        volumeKeyHeld = false
        IntercomSessionController.setPttPressed(false)
        super.onPause()
    }

    private fun runWithMicPermission(action: () -> Unit) =
        runWithPermissions(needWifiPerm = false, action = action)

    private fun runWithPermissions(needWifiPerm: Boolean, action: () -> Unit) {
        val needed = buildList {
            if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
                add(Manifest.permission.RECORD_AUDIO)
            }
            if (needWifiPerm) {
                for (wifiPerm in wifiRuntimePermissions()) {
                    if (!hasPermission(wifiPerm)) {
                        add(wifiPerm)
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !notificationPromptShown &&
                !hasPermission(Manifest.permission.POST_NOTIFICATIONS)
            ) {
                notificationPromptShown = true
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (needed.isEmpty()) {
            permissionHint = null
            action()
        } else {
            pendingNeedsWifiPerm = needWifiPerm
            pendingAction = action
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun wifiRuntimePermission(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
    }

    private fun wifiRuntimePermissions(): List<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            listOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        }
    }

    private fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }
}
