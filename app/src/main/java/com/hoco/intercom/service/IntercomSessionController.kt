package com.hoco.intercom.service

import android.content.Context
import android.net.Network
import android.os.Build
import com.hoco.intercom.audio.AudioEngine
import com.hoco.intercom.data.LocalStore
import com.hoco.intercom.model.ChatMessage
import com.hoco.intercom.model.ConnectionPhase
import com.hoco.intercom.model.HotspotCredentials
import com.hoco.intercom.model.IntercomUiState
import com.hoco.intercom.model.RoomAccess
import com.hoco.intercom.model.SessionRole
import com.hoco.intercom.net.HotspotController
import com.hoco.intercom.net.LanRoomDiscovery
import com.hoco.intercom.net.UdpIntercomTransport
import com.hoco.intercom.security.HocoCrypto
import java.net.InetAddress
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-local session controller shared between [IntercomService] and [MainActivity].
 * Keeps audio, hotspot/LAN Wi-Fi, multi-user encrypted UDP, and local message history anchored.
 */
object IntercomSessionController {

    private const val MANUAL_ROOM_SALT = "manual-room"

    private val _state = MutableStateFlow(IntercomUiState())
    val state: StateFlow<IntercomUiState> = _state.asStateFlow()

    private val initialized = AtomicBoolean(false)
    private val sessionGen = AtomicLong(0L)
    private val msgIdRandom = SecureRandom()
    private val activeRemoteSpeakers = ConcurrentHashMap.newKeySet<Int>()

    private var appContext: Context? = null
    private var localStore: LocalStore? = null
    private var hotspotController: HotspotController? = null
    private var lanDiscovery: LanRoomDiscovery? = null
    private var audioEngine: AudioEngine? = null
    @Volatile
    private var transport: UdpIntercomTransport? = null
    private var lastStoppedTransport: UdpIntercomTransport? = null
    private var beepPlayedForCurrentDrop = false
    private var lastRetryAction: ((Context) -> Unit)? = null

    fun ensureInitialized(context: Context) {
        val ctx = context.applicationContext
        if (initialized.compareAndSet(false, true)) {
            appContext = ctx
            val store = LocalStore(ctx)
            localStore = store
            hotspotController = HotspotController(ctx)
            lanDiscovery = LanRoomDiscovery(ctx)
            audioEngine = AudioEngine(
                context = ctx,
                onEncodedFrame = { pcm -> transport?.sendAudioFrame(pcm) },
                onLocalLevel = { lvl -> _state.update { it.copy(localLevel = lvl) } },
                onPeerLevel = { lvl -> _state.update { it.copy(peerLevel = lvl) } },
                onRouteChanged = { route -> _state.update { it.copy(audioRoute = route) } },
                onAudioError = { msg -> handleAudioError(msg) }
            )
            _state.update {
                it.copy(
                    audioRoute = audioEngine!!.currentRoute(),
                    volumeKeyPttEnabled = store.getVolumeKeyPttEnabled()
                )
            }
            store.loadGroupedAsync { grouped ->
                _state.update { it.copy(savedRooms = grouped) }
            }
        }
    }

    fun getDisplayName(context: Context): String {
        ensureInitialized(context)
        return localStore?.getDisplayName() ?: "Phone"
    }

    fun setDisplayName(context: Context, name: String) {
        ensureInitialized(context)
        localStore?.setDisplayName(name)
    }

    fun setVolumeKeyPttEnabled(context: Context, enabled: Boolean) {
        ensureInitialized(context)
        localStore?.setVolumeKeyPttEnabled(enabled)
        _state.update { it.copy(volumeKeyPttEnabled = enabled) }
    }

    fun startRoomDiscovery(context: Context) {
        ensureInitialized(context)
        _state.update { it.copy(isScanningRooms = true, discoveryError = null) }
        lanDiscovery?.startDiscovery(
            onRoomsChanged = { rooms ->
                _state.update { it.copy(discoveredRooms = rooms) }
            },
            onDiscoveryStateChanged = { scanning, error ->
                _state.update { it.copy(isScanningRooms = scanning, discoveryError = error) }
            }
        )
    }

    fun stopRoomDiscovery() {
        lanDiscovery?.stopDiscovery()
        _state.update { it.copy(isScanningRooms = false, discoveredRooms = emptyList(), discoveryError = null) }
    }

    fun approveJoinRequest(endpointKey: String) {
        transport?.approveJoinRequest(endpointKey)
    }

    fun declineJoinRequest(endpointKey: String) {
        transport?.declineJoinRequest(endpointKey)
    }

    fun retryLastSession(context: Context) {
        ensureInitialized(context)
        lastRetryAction?.invoke(context)
    }

    fun clearRoomMessages(context: Context, roomKey: String) {
        ensureInitialized(context)
        localStore?.clearRoom(roomKey)
        val grouped = localStore?.groupedByRoom().orEmpty()
        _state.update { current ->
            current.copy(
                savedRooms = grouped,
                messages = if (current.roomKey == roomKey) emptyList() else current.messages
            )
        }
    }

    fun sendChatMessage(text: String) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return
        val current = _state.value
        if (!canSendChat(current.phase)) return
        val activeTransport = transport ?: return
        val roomKey = current.roomKey.ifEmpty { normalizeRoomKey(current.roomName.ifEmpty { "room" }) }
        val senderName = localStore?.getDisplayName() ?: "Me"
        val msgId = generateMessageId()
        val msg = ChatMessage(
            id = msgId,
            roomKey = roomKey,
            senderId = current.localPeerId,
            senderName = senderName,
            text = cleanText,
            timestampMs = System.currentTimeMillis(),
            isLocal = true
        )
        localStore?.append(msg)
        val grouped = localStore?.groupedByRoom().orEmpty()
        _state.update {
            it.copy(
                messages = it.messages + msg,
                savedRooms = grouped
            )
        }
        activeTransport.sendChatMessage(msgId, cleanText)
    }

    fun startSharedWifiHost(
        context: Context,
        displayName: String,
        roomName: String,
        roomAccess: RoomAccess = RoomAccess.PRIVATE
    ) {
        ensureInitialized(context)
        stopRoomDiscovery()
        sessionGen.incrementAndGet()
        lastRetryAction = { ctx -> startSharedWifiHost(ctx, displayName, roomName, roomAccess) }
        val cleanName = displayName.trim().ifEmpty { localStore?.getDisplayName() ?: "Host" }
        localStore?.setDisplayName(cleanName)

        val cleanRoom = HotspotController.validateSsid(roomName)
        if (cleanRoom == null) {
            setErrorState(SessionRole.HOST, "Invalid room name", "Enter a room name (up to ${HotspotController.MAX_SSID_BYTES} characters).")
            return
        }

        val lanInfo = hotspotController?.findCurrentWifiLanInfo()
        if (lanInfo == null) {
            stopSessionInternal(resetToIdle = false)
            IntercomService.requestStop(context)
            setErrorState(
                SessionRole.HOST,
                "Wi-Fi required",
                "Connect to a Wi-Fi network first (hoco never uses mobile data)."
            )
            return
        }

        stopSessionInternal(resetToIdle = false)
        hotspotController?.acquireMulticastLock()
        val roomCode = HocoCrypto.generateRoomCode()
        val peerId = UdpIntercomTransport.HOST_DEFAULT_PEER_ID
        val roomKey = normalizeRoomKey(cleanRoom)
        val history = localStore?.groupedByRoom()?.get(roomKey).orEmpty()
        val isPublic = roomAccess == RoomAccess.PUBLIC

        _state.update {
            it.copy(
                role = SessionRole.HOST,
                phase = ConnectionPhase.WAITING_FOR_PEER,
                roomName = cleanRoom,
                roomKey = roomKey,
                roomAccess = roomAccess,
                localPeerId = peerId,
                credentials = HotspotCredentials(
                    ssid = cleanRoom,
                    passphrase = "",
                    roomCode = roomCode,
                    hostIp = lanInfo.localIp,
                    isSharedWifi = true,
                    isManualHotspot = false,
                    isPublic = isPublic
                ),
                messages = history,
                pendingJoinRequests = emptyList(),
                statusMessage = if (isPublic) {
                    "Public room active — anyone on this Wi-Fi can join"
                } else {
                    "Share the room code · approve members as they join"
                },
                errorMessage = null,
                canFallbackToManualHotspot = false
            )
        }

        lanDiscovery?.startAdvertising(
            roomName = cleanRoom,
            hostName = cleanName,
            hostIp = lanInfo.localIp,
            isPublic = isPublic,
            publicRoomCode = if (isPublic) roomCode else ""
        )

        startTransportAndAudio(
            isHost = true,
            network = lanInfo.network,
            discoveryTargets = emptyList(),
            roomSecret = roomCode,
            roomSalt = MANUAL_ROOM_SALT,
            localPeerId = peerId,
            localDisplayName = cleanName,
            roomName = cleanRoom,
            requireJoinApproval = !isPublic
        )
    }

    fun startHost(
        context: Context,
        displayName: String,
        roomName: String,
        passphrase: String,
        roomAccess: RoomAccess = RoomAccess.PRIVATE
    ) {
        ensureInitialized(context)
        stopRoomDiscovery()
        sessionGen.incrementAndGet()
        lastRetryAction = { ctx -> startHost(ctx, displayName, roomName, passphrase, roomAccess) }
        val cleanName = displayName.trim().ifEmpty { localStore?.getDisplayName() ?: "Host" }
        localStore?.setDisplayName(cleanName)
        val isPublic = roomAccess == RoomAccess.PUBLIC

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (HotspotController.formatP2pNetworkName(roomName) == null) {
                setErrorState(SessionRole.HOST, "Invalid room name", "Enter a room name (up to ${HotspotController.MAX_CUSTOM_NAME_BYTES} characters).")
                return
            }
            if (HotspotController.validatePassphrase(passphrase) == null) {
                setErrorState(SessionRole.HOST, "Invalid password", "Password must be 8–63 standard keyboard characters.")
                return
            }
        }

        stopSessionInternal(resetToIdle = false)
        val peerId = UdpIntercomTransport.HOST_DEFAULT_PEER_ID

        _state.update {
            it.copy(
                role = SessionRole.HOST,
                phase = ConnectionPhase.STARTING,
                roomAccess = roomAccess,
                localPeerId = peerId,
                credentials = null,
                pendingJoinRequests = emptyList(),
                statusMessage = "Starting Direct Hotspot…",
                errorMessage = null,
                canFallbackToManualHotspot = false
            )
        }

        hotspotController?.startCustomHotspot(
            rawName = roomName,
            rawPassphrase = passphrase,
            onStarted = { creds ->
                val roomKey = normalizeRoomKey(creds.ssid)
                val history = localStore?.groupedByRoom()?.get(roomKey).orEmpty()
                val bindAddr = hotspotController?.findP2pGroupOwnerAddress()
                _state.update {
                    it.copy(
                        phase = ConnectionPhase.WAITING_FOR_PEER,
                        roomName = creds.ssid,
                        roomKey = roomKey,
                        credentials = creds.copy(isPublic = isPublic),
                        messages = history,
                        statusMessage = "Share the hotspot name and password",
                        errorMessage = null,
                        canFallbackToManualHotspot = false
                    )
                }
                startTransportAndAudio(
                    isHost = true,
                    network = null,
                    bindAddress = bindAddr,
                    discoveryTargets = emptyList(),
                    roomSecret = creds.passphrase,
                    roomSalt = creds.ssid,
                    localPeerId = peerId,
                    localDisplayName = cleanName,
                    roomName = creds.ssid,
                    requireJoinApproval = !isPublic
                )
            },
            onStopped = {
                if (_state.value.role == SessionRole.HOST && _state.value.phase != ConnectionPhase.IDLE) {
                    handleConnectionLost("Your phone turned off the hotspot.", terminal = true)
                }
            },
            onFailed = { reason ->
                _state.update {
                    it.copy(
                        phase = ConnectionPhase.ERROR,
                        statusMessage = "Couldn't start Direct Hotspot",
                        errorMessage = reason,
                        canFallbackToManualHotspot = true
                    )
                }
            }
        )
    }

    fun startManualHost(
        context: Context,
        displayName: String,
        roomAccess: RoomAccess = RoomAccess.PRIVATE
    ) {
        ensureInitialized(context)
        stopRoomDiscovery()
        sessionGen.incrementAndGet()
        lastRetryAction = { ctx -> startManualHost(ctx, displayName, roomAccess) }
        val cleanName = displayName.trim().ifEmpty { localStore?.getDisplayName() ?: "Host" }
        localStore?.setDisplayName(cleanName)
        stopSessionInternal(resetToIdle = false)

        val code = HocoCrypto.generateRoomCode()
        val peerId = UdpIntercomTransport.HOST_DEFAULT_PEER_ID
        val roomLabel = "Phone Hotspot"
        val roomKey = normalizeRoomKey(roomLabel)
        val history = localStore?.groupedByRoom()?.get(roomKey).orEmpty()
        val isPublic = roomAccess == RoomAccess.PUBLIC

        _state.update {
            it.copy(
                role = SessionRole.HOST,
                phase = ConnectionPhase.WAITING_FOR_PEER,
                roomName = roomLabel,
                roomKey = roomKey,
                roomAccess = roomAccess,
                localPeerId = peerId,
                credentials = HotspotCredentials(
                    ssid = "Phone Hotspot",
                    passphrase = "",
                    roomCode = code,
                    isManualHotspot = true,
                    isPublic = isPublic
                ),
                messages = history,
                pendingJoinRequests = emptyList(),
                statusMessage = "Waiting for members to connect…",
                errorMessage = null,
                canFallbackToManualHotspot = false
            )
        }
        // shortcut: Android NsdManager only advertises on Phone Hotspot if tethering is already on.
        val lanIp = hotspotController?.findCurrentWifiLanInfo()?.localIp.orEmpty()
        lanDiscovery?.startAdvertising(
            roomName = roomLabel,
            hostName = cleanName,
            hostIp = lanIp,
            isPublic = isPublic,
            publicRoomCode = if (isPublic) code else ""
        )
        startTransportAndAudio(
            isHost = true,
            network = null,
            discoveryTargets = emptyList(),
            roomSecret = code,
            roomSalt = MANUAL_ROOM_SALT,
            localPeerId = peerId,
            localDisplayName = cleanName,
            roomName = roomLabel,
            requireJoinApproval = !isPublic
        )
    }

    fun joinSharedWifi(
        context: Context,
        displayName: String,
        roomCodeInput: String,
        hostIpInput: String = ""
    ) {
        ensureInitialized(context)
        stopRoomDiscovery()
        sessionGen.incrementAndGet()
        lastRetryAction = { ctx -> joinSharedWifi(ctx, displayName, roomCodeInput, hostIpInput) }
        val cleanName = displayName.trim().ifEmpty { localStore?.getDisplayName() ?: "Member" }
        localStore?.setDisplayName(cleanName)

        val cleanCode = HocoCrypto.normalizeRoomCode(roomCodeInput)
        if (cleanCode == null) {
            setErrorState(
                SessionRole.JOIN,
                "Room code needed",
                "Enter the 10-character room code shown on the host phone."
            )
            return
        }

        val lanInfo = hotspotController?.findCurrentWifiLanInfo()
        if (lanInfo == null) {
            stopSessionInternal(resetToIdle = false)
            IntercomService.requestStop(context)
            setErrorState(
                SessionRole.JOIN,
                "Not connected to Wi-Fi",
                "Connect to the host's Wi-Fi or Phone Hotspot first. hoco never uses mobile data."
            )
            return
        }

        val trimmedIp = hostIpInput.trim()
        val targets: List<InetAddress> = if (trimmedIp.isNotEmpty()) {
            val parsed = parseIpv4Literal(trimmedIp)
            if (parsed == null) {
                setErrorState(SessionRole.JOIN, "Invalid Host IP", "Enter a valid IPv4 address like 192.168.1.42, or leave it blank.")
                return
            }
            listOf(parsed)
        } else {
            buildList {
                lanInfo.broadcastAddress?.let { add(it) }
                try {
                    add(InetAddress.getByAddress(byteArrayOf(-1, -1, -1, -1)))
                } catch (_: Throwable) {
                }
                lanInfo.gatewayAddress?.let { add(it) }
            }.distinct()
        }

        if (targets.isEmpty()) {
            setErrorState(SessionRole.JOIN, "Can't find Wi-Fi host", "Enter the Host IP shown on the host phone and try again.")
            return
        }

        stopSessionInternal(resetToIdle = false)
        val peerId = HocoCrypto.generatePeerId()
        val roomKey = normalizeRoomKey("wifi-$cleanCode")
        val history = localStore?.groupedByRoom()?.get(roomKey).orEmpty()

        _state.update {
            it.copy(
                role = SessionRole.JOIN,
                phase = ConnectionPhase.CONNECTING,
                roomName = "Wi-Fi Room",
                roomKey = roomKey,
                localPeerId = peerId,
                credentials = HotspotCredentials(
                    ssid = "Wi-Fi Room",
                    passphrase = "",
                    roomCode = cleanCode,
                    hostIp = trimmedIp,
                    isSharedWifi = true,
                    isManualHotspot = true
                ),
                messages = history,
                statusMessage = "Finding host on this Wi-Fi…",
                errorMessage = null,
                canFallbackToManualHotspot = false
            )
        }

        startTransportAndAudio(
            isHost = false,
            network = lanInfo.network,
            discoveryTargets = targets,
            roomSecret = cleanCode,
            roomSalt = MANUAL_ROOM_SALT,
            localPeerId = peerId,
            localDisplayName = cleanName,
            roomName = ""
        )
    }

    /**
     * Direct-over-current-Wi-Fi join for Private Hotspot rooms (e.g. Android 8-9 or after joining
     * the host's Wi-Fi Direct SSID manually in system Wi-Fi Settings).
     */
    fun joinDirectHotspot(
        context: Context,
        displayName: String,
        ssid: String,
        passphrase: String,
        hostIpInput: String = ""
    ) {
        ensureInitialized(context)
        stopRoomDiscovery()
        sessionGen.incrementAndGet()
        lastRetryAction = { ctx -> joinDirectHotspot(ctx, displayName, ssid, passphrase, hostIpInput) }
        val cleanName = displayName.trim().ifEmpty { localStore?.getDisplayName() ?: "Member" }
        localStore?.setDisplayName(cleanName)

        val cleanSsid = HotspotController.validateSsid(ssid)
        val cleanPass = HotspotController.validatePassphrase(passphrase)
        if (cleanSsid == null || cleanPass == null) {
            setErrorState(SessionRole.JOIN, "Invalid hotspot details", "Enter the hotspot name and 8–63 character password.")
            return
        }

        val lanInfo = hotspotController?.findCurrentWifiLanInfo()
        if (lanInfo == null) {
            stopSessionInternal(resetToIdle = false)
            IntercomService.requestStop(context)
            setErrorState(SessionRole.JOIN, "Not connected to Wi-Fi", "Join \"$cleanSsid\" in Wi-Fi Settings first, then try again.")
            return
        }

        val trimmedIp = hostIpInput.trim()
        val targets: List<InetAddress> = if (trimmedIp.isNotEmpty()) {
            val parsed = parseIpv4Literal(trimmedIp)
            if (parsed == null) {
                setErrorState(SessionRole.JOIN, "Invalid Host IP", "Enter a valid IPv4 address like 192.168.49.1, or leave it blank.")
                return
            }
            listOf(parsed)
        } else {
            buildList {
                lanInfo.gatewayAddress?.let { add(it) }
                lanInfo.broadcastAddress?.let { add(it) }
            }.distinct()
        }
        if (targets.isEmpty()) {
            setErrorState(SessionRole.JOIN, "Can't find host", "Enter the Host IP shown on the host phone and try again.")
            return
        }

        stopSessionInternal(resetToIdle = false)
        val peerId = HocoCrypto.generatePeerId()
        val roomKey = normalizeRoomKey(cleanSsid)
        val history = localStore?.groupedByRoom()?.get(roomKey).orEmpty()

        _state.update {
            it.copy(
                role = SessionRole.JOIN,
                phase = ConnectionPhase.CONNECTING,
                roomName = cleanSsid,
                roomKey = roomKey,
                localPeerId = peerId,
                credentials = HotspotCredentials(cleanSsid, cleanPass, hostIp = trimmedIp, isManualHotspot = false),
                messages = history,
                statusMessage = "Linking encrypted voice on $cleanSsid…",
                errorMessage = null,
                canFallbackToManualHotspot = false
            )
        }

        startTransportAndAudio(
            isHost = false,
            network = lanInfo.network,
            discoveryTargets = targets,
            roomSecret = cleanPass,
            roomSalt = cleanSsid,
            localPeerId = peerId,
            localDisplayName = cleanName,
            roomName = cleanSsid
        )
    }

    fun joinHotspot(context: Context, displayName: String, ssid: String, passphrase: String) {
        ensureInitialized(context)
        stopRoomDiscovery()
        sessionGen.incrementAndGet()
        lastRetryAction = { ctx -> joinHotspot(ctx, displayName, ssid, passphrase) }
        val cleanName = displayName.trim().ifEmpty { localStore?.getDisplayName() ?: "Member" }
        localStore?.setDisplayName(cleanName)

        val cleanSsid = HotspotController.validateSsid(ssid)
        if (cleanSsid == null) {
            setErrorState(SessionRole.JOIN, "Invalid hotspot name", "Enter a valid room name (up to ${HotspotController.MAX_SSID_BYTES} characters).")
            return
        }
        val cleanPass = HotspotController.validatePassphrase(passphrase)
        if (cleanPass == null) {
            setErrorState(SessionRole.JOIN, "Invalid password", "Password must be 8–63 standard keyboard characters.")
            return
        }

        stopSessionInternal(resetToIdle = false)
        val peerId = HocoCrypto.generatePeerId()
        val roomKey = normalizeRoomKey(cleanSsid)
        val history = localStore?.groupedByRoom()?.get(roomKey).orEmpty()

        _state.update {
            it.copy(
                role = SessionRole.JOIN,
                phase = ConnectionPhase.CONNECTING,
                roomName = cleanSsid,
                roomKey = roomKey,
                localPeerId = peerId,
                credentials = HotspotCredentials(cleanSsid, cleanPass, isManualHotspot = false),
                messages = history,
                statusMessage = "Connecting to $cleanSsid…",
                errorMessage = null,
                canFallbackToManualHotspot = false
            )
        }

        hotspotController?.connectToHotspot(
            ssid = cleanSsid,
            passphrase = cleanPass,
            onConnected = { network, gatewayIp ->
                _state.update {
                    it.copy(
                        phase = ConnectionPhase.CONNECTING,
                        statusMessage = "Joined Wi-Fi. Linking encrypted voice…",
                        errorMessage = null
                    )
                }
                startTransportAndAudio(
                    isHost = false,
                    network = network,
                    discoveryTargets = listOf(gatewayIp),
                    roomSecret = cleanPass,
                    roomSalt = cleanSsid,
                    localPeerId = peerId,
                    localDisplayName = cleanName,
                    roomName = cleanSsid
                )
            },
            onLost = {
                handleConnectionLost("Lost connection to the host hotspot.", terminal = true)
            },
            onFailed = { reason ->
                _state.update {
                    it.copy(
                        phase = ConnectionPhase.ERROR,
                        statusMessage = "Couldn't join room",
                        errorMessage = reason
                    )
                }
            }
        )
    }

    fun setPttPressed(pressed: Boolean) {
        val current = _state.value
        val canTalk = current.phase == ConnectionPhase.CONNECTED
        val effective = pressed && canTalk
        if (current.isLocalTalking == effective) return

        audioEngine?.setTalking(effective)
        transport?.sendPttState(effective)
        _state.update { state ->
            state.copy(
                isLocalTalking = effective,
                localLevel = if (effective) state.localLevel else 0f,
                participants = state.participants.map { p ->
                    if (p.isSelf) p.copy(isTalking = effective) else p
                }
            )
        }
    }

    fun setNoiseSuppression(enabled: Boolean) {
        audioEngine?.setNoiseSuppression(enabled)
        _state.update { it.copy(noiseSuppressionEnabled = enabled) }
    }

    fun leaveSession(context: Context) {
        ensureInitialized(context)
        sessionGen.incrementAndGet()
        stopSessionInternal(resetToIdle = true)
        IntercomService.requestStop(context)
    }

    internal fun shouldHandleServiceDestroy(destroyedGen: Long, currentGen: Long): Boolean =
        destroyedGen == 0L || destroyedGen == currentGen

    internal fun canSendChat(phase: ConnectionPhase): Boolean =
        phase == ConnectionPhase.CONNECTED

    fun handleServiceStartFailed(message: String) {
        stopSessionInternal(resetToIdle = false)
        _state.update {
            it.copy(
                phase = ConnectionPhase.ERROR,
                statusMessage = "Background service blocked",
                errorMessage = message
            )
        }
    }

    fun handleServiceDestroyed(destroyedGen: Long) {
        if (!shouldHandleServiceDestroy(destroyedGen, sessionGen.get())) return
        val preserveError = _state.value.phase == ConnectionPhase.ERROR
        stopSessionInternal(resetToIdle = !preserveError)
    }

    private fun startTransportAndAudio(
        isHost: Boolean,
        network: Network?,
        bindAddress: InetAddress? = null,
        discoveryTargets: List<InetAddress>,
        roomSecret: String,
        roomSalt: String,
        alternateSecret: String? = null,
        alternateSalt: String? = null,
        localPeerId: Int,
        localDisplayName: String,
        roomName: String,
        requireJoinApproval: Boolean = false
    ) {
        val ctx = appContext ?: return
        IntercomService.requestStart(ctx, sessionGen.get())

        beepPlayedForCurrentDrop = false
        activeRemoteSpeakers.clear()
        audioEngine?.setNoiseSuppression(_state.value.noiseSuppressionEnabled)
        audioEngine?.start()

        transport?.let {
            it.stop()
            lastStoppedTransport = it
        }
        val previous = lastStoppedTransport
        var self: UdpIntercomTransport? = null
        val newTransport = UdpIntercomTransport(
            isHost = isHost,
            network = network,
            initialPeerAddress = discoveryTargets.firstOrNull(),
            roomSecret = roomSecret,
            roomSalt = roomSalt,
            alternateRoomSecret = alternateSecret,
            alternateRoomSalt = alternateSalt,
            bindAddress = bindAddress,
            localPeerId = localPeerId,
            localDisplayName = localDisplayName,
            roomName = roomName,
            discoveryTargets = discoveryTargets,
            previousTransport = previous,
            requireJoinApproval = requireJoinApproval,
            onConnected = {
                if (transport !== self) return@UdpIntercomTransport
                beepPlayedForCurrentDrop = false
                _state.update {
                    it.copy(
                        phase = ConnectionPhase.CONNECTED,
                        statusMessage = "Connected. Hold the button to talk.",
                        errorMessage = null
                    )
                }
                val count = _state.value.participants.size.coerceAtLeast(2)
                updateNotification("Connected · $count in room")
            },
            onConnectionLost = {
                if (transport !== self) return@UdpIntercomTransport
                if (isHost) {
                    handleHostEmpty("Member dropped — waiting for others to join")
                } else {
                    // Keep UDP transport alive so rotated-salt auto-reconnect recovers brief drops.
                    handleConnectionLost("Host went out of range. Trying to reconnect…", terminal = false)
                }
            },
            onPeerLeft = {
                if (transport !== self) return@UdpIntercomTransport
                if (isHost) {
                    handleHostEmpty("Member left — waiting for others to join")
                } else {
                    handleConnectionLost("The host closed the room.", terminal = true)
                }
            },
            onPeerTalkingChanged = { peerId, talking ->
                if (transport !== self) return@UdpIntercomTransport
                if (!talking) {
                    if (peerId == 0) {
                        activeRemoteSpeakers.clear()
                        audioEngine?.resetAllPeerPlayback()
                    } else {
                        // Let the 80 ms jitter buffer drain naturally so the final syllable isn't clipped.
                        activeRemoteSpeakers.remove(peerId)
                    }
                } else {
                    activeRemoteSpeakers.add(peerId)
                }
                _state.update {
                    it.copy(
                        isPeerTalking = activeRemoteSpeakers.isNotEmpty(),
                        peerLevel = if (activeRemoteSpeakers.isNotEmpty()) it.peerLevel else 0f
                    )
                }
            },
            onAudioPacket = { peerId, seq, buf, off, len ->
                if (transport !== self) return@UdpIntercomTransport
                audioEngine?.pushRemoteFrame(peerId, seq, buf, off, len)
            },
            onAudioFecPacket = { peerId, baseSeq, count, buf, off, len ->
                if (transport !== self) return@UdpIntercomTransport
                audioEngine?.pushRemoteFecFrame(peerId, baseSeq, count, buf, off, len)
            },
            onPeersChanged = { list ->
                if (transport !== self) return@UdpIntercomTransport
                _state.update { it.copy(participants = list) }
                if (_state.value.phase == ConnectionPhase.CONNECTED) {
                    updateNotification("Connected · ${list.size.coerceAtLeast(1)} in room")
                }
            },
            onRoomInfoReceived = { remoteRoomName ->
                if (transport !== self) return@UdpIntercomTransport
                val newKey = normalizeRoomKey(remoteRoomName)
                val saved = localStore?.groupedByRoom()?.get(newKey).orEmpty()
                _state.update { current ->
                    val merged = (saved + current.messages)
                        .distinctBy { it.id }
                        .sortedBy { it.timestampMs }
                    current.copy(
                        roomName = remoteRoomName,
                        roomKey = newKey,
                        messages = merged
                    )
                }
            },
            onChatMessage = { msgId, senderId, senderName, text ->
                if (transport !== self) return@UdpIntercomTransport
                val key = _state.value.roomKey.ifEmpty { normalizeRoomKey(_state.value.roomName.ifEmpty { "room" }) }
                val msg = ChatMessage(
                    id = msgId,
                    roomKey = key,
                    senderId = senderId,
                    senderName = senderName,
                    text = text,
                    timestampMs = System.currentTimeMillis(),
                    isLocal = false
                )
                localStore?.append(msg)
                val grouped = localStore?.groupedByRoom().orEmpty()
                _state.update { current ->
                    if (current.messages.any { it.id == msgId }) {
                        current.copy(savedRooms = grouped)
                    } else {
                        current.copy(messages = current.messages + msg, savedRooms = grouped)
                    }
                }
            },
            onChatDeliveryFailed = { msgId ->
                if (transport !== self) return@UdpIntercomTransport
                _state.update { current ->
                    current.copy(
                        messages = current.messages.map { m ->
                            if (m.id == msgId) m.copy(deliveryFailed = true) else m
                        }
                    )
                }
            },
            onFatalError = { message ->
                if (transport !== self) return@UdpIntercomTransport
                stopSessionInternal(resetToIdle = false)
                _state.update {
                    it.copy(
                        phase = ConnectionPhase.ERROR,
                        statusMessage = "Voice link failed",
                        errorMessage = message
                    )
                }
                IntercomService.requestStop(ctx)
            },
            onHandshakeTimeout = {
                if (transport !== self) return@UdpIntercomTransport
                stopSessionInternal(resetToIdle = false)
                _state.update {
                    it.copy(
                        phase = ConnectionPhase.ERROR,
                        statusMessage = "Couldn't reach host",
                        errorMessage = "No response from the host. Check the room code, confirm you're on the same Wi-Fi or hotspot, or enter the Host IP under Advanced."
                    )
                }
                IntercomService.requestStop(ctx)
            },
            onApprovalTimeout = {
                if (transport !== self) return@UdpIntercomTransport
                stopSessionInternal(resetToIdle = false)
                _state.update {
                    it.copy(
                        phase = ConnectionPhase.ERROR,
                        statusMessage = "Approval timed out",
                        errorMessage = "The host didn't respond to your join request in time. Ask them to check their screen and try again."
                    )
                }
                IntercomService.requestStop(ctx)
            },
            onPendingJoinRequestsChanged = { requests ->
                if (transport !== self) return@UdpIntercomTransport
                _state.update { it.copy(pendingJoinRequests = requests) }
            },
            onAwaitingApproval = {
                if (transport !== self) return@UdpIntercomTransport
                _state.update {
                    it.copy(
                        phase = ConnectionPhase.AWAITING_APPROVAL,
                        statusMessage = "Waiting for host approval…",
                        errorMessage = null
                    )
                }
                updateNotification("Waiting for host approval")
            },
            onJoinDeclined = {
                if (transport !== self) return@UdpIntercomTransport
                stopSessionInternal(resetToIdle = false)
                _state.update {
                    it.copy(
                        phase = ConnectionPhase.ERROR,
                        statusMessage = "Request declined",
                        errorMessage = "The host declined your request to join this room."
                    )
                }
                IntercomService.requestStop(ctx)
            }
        )
        self = newTransport
        transport = newTransport
        newTransport.start()
    }

    private fun handleAudioError(message: String) {
        val ctx = appContext
        stopSessionInternal(resetToIdle = false)
        _state.update {
            it.copy(
                phase = ConnectionPhase.ERROR,
                statusMessage = "Audio error",
                errorMessage = message
            )
        }
        if (ctx != null) {
            IntercomService.requestStop(ctx)
        }
    }

    private fun handleHostEmpty(message: String) {
        activeRemoteSpeakers.clear()
        audioEngine?.setTalking(false)
        audioEngine?.resetAllPeerPlayback()
        audioEngine?.playDisconnectBeep()
        _state.update {
            it.copy(
                phase = ConnectionPhase.WAITING_FOR_PEER,
                isLocalTalking = false,
                isPeerTalking = false,
                localLevel = 0f,
                peerLevel = 0f,
                statusMessage = message,
                errorMessage = null
            )
        }
        updateNotification("Waiting for members")
    }

    private fun handleConnectionLost(message: String, terminal: Boolean) {
        activeRemoteSpeakers.clear()
        audioEngine?.setTalking(false)
        audioEngine?.resetAllPeerPlayback()
        if (!beepPlayedForCurrentDrop) {
            beepPlayedForCurrentDrop = true
            audioEngine?.playDisconnectBeep()
        }
        if (terminal) {
            stopSessionInternal(resetToIdle = false)
            appContext?.let { IntercomService.requestStop(it) }
        }
        _state.update {
            it.copy(
                phase = ConnectionPhase.DISCONNECTED,
                isLocalTalking = false,
                isPeerTalking = false,
                localLevel = 0f,
                peerLevel = 0f,
                statusMessage = if (terminal) "Connection lost" else "Reconnecting…",
                errorMessage = message
            )
        }
        if (!terminal) {
            updateNotification("Reconnecting…")
        }
    }

    private fun stopSessionInternal(resetToIdle: Boolean) {
        activeRemoteSpeakers.clear()
        setPttPressed(false)
        transport?.let {
            it.stop()
            lastStoppedTransport = it
        }
        transport = null
        audioEngine?.stop()
        lanDiscovery?.stopAdvertising()
        hotspotController?.stop()
        beepPlayedForCurrentDrop = false

        if (resetToIdle) {
            val route = audioEngine?.currentRoute() ?: _state.value.audioRoute
            val nsEnabled = _state.value.noiseSuppressionEnabled
            val volPtt = _state.value.volumeKeyPttEnabled
            val grouped = localStore?.groupedByRoom().orEmpty()
            _state.value = IntercomUiState(
                audioRoute = route,
                noiseSuppressionEnabled = nsEnabled,
                volumeKeyPttEnabled = volPtt,
                savedRooms = grouped
            )
        } else {
            _state.update { it.copy(pendingJoinRequests = emptyList()) }
        }
    }

    private fun setErrorState(role: SessionRole, status: String, message: String) {
        _state.update {
            it.copy(
                role = role,
                phase = ConnectionPhase.ERROR,
                statusMessage = status,
                errorMessage = message,
                canFallbackToManualHotspot = false
            )
        }
    }

    private fun updateNotification(text: String) {
        val ctx = appContext ?: return
        IntercomService.updateStatusNotification(ctx, text)
    }

    private fun generateMessageId(): Long {
        var id = msgIdRandom.nextLong() and Long.MAX_VALUE
        if (id == 0L) id = 1L
        return id
    }

    internal fun normalizeRoomKey(roomName: String): String {
        val clean = roomName.trim()
        return clean.ifEmpty { "room" }
    }

    internal fun parseIpv4Literal(input: String): InetAddress? {
        val parts = input.trim().split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for (i in 0 until 4) {
            val n = parts[i].toIntOrNull() ?: return null
            if (n !in 0..255) return null
            bytes[i] = n.toByte()
        }
        return try {
            InetAddress.getByAddress(bytes)
        } catch (_: Throwable) {
            null
        }
    }
}
