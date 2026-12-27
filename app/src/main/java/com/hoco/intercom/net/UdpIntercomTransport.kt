package com.hoco.intercom.net

import android.net.Network
import android.os.SystemClock
import com.hoco.intercom.model.PendingJoinRequest
import com.hoco.intercom.model.RoomParticipant
import com.hoco.intercom.protocol.HocoPacket
import com.hoco.intercom.protocol.PacketType
import com.hoco.intercom.protocol.RosterEntry
import com.hoco.intercom.protocol.XorFecEncoder
import com.hoco.intercom.security.HocoCrypto
import com.hoco.intercom.security.ReplayWindow
import com.hoco.intercom.security.SessionCipher
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Multi-user encrypted UDP transport (wire protocol v3):
 * - Host acts as a hub-and-spoke relay for up to [MAX_PEERS] remote peers.
 * - Each peer has its own authenticated session salt, cipher (primary or room code), and replay window.
 * - Clients support LAN broadcast discovery via [discoveryTargets] when on Shared Wi-Fi.
 * - Chat messages use reliable retransmission with [PacketType.CHAT_ACK] and deduplication.
 */
class UdpIntercomTransport(
    private val isHost: Boolean,
    private val network: Network?,
    private val initialPeerAddress: InetAddress?,
    private val roomSecret: String,
    private val roomSalt: String,
    private val alternateRoomSecret: String? = null,
    private val alternateRoomSalt: String? = null,
    private val bindAddress: InetAddress? = null,
    private val localPeerId: Int = if (isHost) HOST_DEFAULT_PEER_ID else HocoCrypto.generatePeerId(),
    private val localDisplayName: String = if (isHost) "Host" else "Member",
    private val roomName: String = "",
    private val discoveryTargets: List<InetAddress> = emptyList(),
    private val pbkdf2Iterations: Int = HocoCrypto.DEFAULT_PBKDF2_ITERATIONS,
    private val previousTransport: UdpIntercomTransport? = null,
    private val localPort: Int = HocoPacket.DEFAULT_PORT,
    private val remotePort: Int = HocoPacket.DEFAULT_PORT,
    private val helloIntervalMs: Long = HELLO_INTERVAL_MS,
    private val heartbeatIntervalMs: Long = HEARTBEAT_INTERVAL_MS,
    private val disconnectTimeoutMs: Long = DISCONNECT_TIMEOUT_MS,
    private val handshakeTimeoutMs: Long = HANDSHAKE_TIMEOUT_MS,
    private val requireJoinApproval: Boolean = false,
    private val approvalTimeoutMs: Long = APPROVAL_TIMEOUT_MS,
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val onConnected: () -> Unit,
    private val onConnectionLost: () -> Unit,
    private val onPeerLeft: () -> Unit,
    private val onPeerTalkingChanged: (peerId: Int, talking: Boolean) -> Unit,
    private val onAudioPacket: (peerId: Int, seq: Int, buffer: ByteArray, offset: Int, length: Int) -> Unit,
    private val onAudioFecPacket: (peerId: Int, baseSeq: Int, count: Int, buffer: ByteArray, offset: Int, length: Int) -> Unit = { _, _, _, _, _, _ -> },
    private val onFatalError: (String) -> Unit,
    private val onHandshakeTimeout: () -> Unit = {},
    private val onApprovalTimeout: () -> Unit = {},
    private val onPeersChanged: (List<RoomParticipant>) -> Unit = {},
    private val onRoomInfoReceived: (roomName: String) -> Unit = {},
    private val onChatMessage: (msgId: Long, senderId: Int, senderName: String, text: String) -> Unit = { _, _, _, _ -> },
    private val onChatDeliveryFailed: (msgId: Long) -> Unit = {},
    private val onPendingJoinRequestsChanged: (List<PendingJoinRequest>) -> Unit = {},
    private val onAwaitingApproval: () -> Unit = {},
    private val onJoinDeclined: () -> Unit = {}
) {
    private class PeerEndpoint(
        val address: InetSocketAddress,
        val cipher: SessionCipher,
        val sessionSalt: Int,
        @Volatile var peerId: Int,
        @Volatile var displayName: String,
        val replayWindow: ReplayWindow,
        @Volatile var lastReceivedAtMs: Long,
        @Volatile var isTalking: Boolean = false
    )

    private class PendingChat(
        val target: InetSocketAddress,
        val cipher: SessionCipher,
        val msgId: Long,
        val payload: ByteArray,
        var attempts: Int = 0,
        var lastSentAtMs: Long = 0L
    )

    private class DeclinedEntry(
        val cipher: SessionCipher,
        val sessionSalt: Int,
        val peerId: Int,
        val replayWindow: ReplayWindow,
        val expiresAtMs: Long
    )

    private val running = AtomicBoolean(false)
    private val connected = AtomicBoolean(false)
    private val hasEverConnected = AtomicBoolean(false)
    private val handshakeTimedOut = AtomicBoolean(false)
    private val awaitingApproval = AtomicBoolean(false)
    private val declinedNotified = AtomicBoolean(false)
    private val closedLatch = CountDownLatch(1)
    private val audioSeq = AtomicInteger(0)
    @Volatile
    private var txSessionSalt = HocoCrypto.generateSessionSalt()
    private val txCounter = AtomicLong(1L)
    private val lastReceivedAtMs = AtomicLong(0L)
    @Volatile
    private var handshakeStartedAtMs: Long = 0L
    @Volatile
    private var approvalStartedAtMs: Long = 0L
    @Volatile
    private var localTalking = false

    private val myDirection: Byte =
        if (isHost) HocoPacket.DIRECTION_HOST_TO_CLIENT else HocoPacket.DIRECTION_CLIENT_TO_HOST
    private val peerDirection: Byte =
        if (isHost) HocoPacket.DIRECTION_CLIENT_TO_HOST else HocoPacket.DIRECTION_HOST_TO_CLIENT

    // Host-side peer table & private-room approval queue.
    private val peers = ConcurrentHashMap<InetSocketAddress, PeerEndpoint>()
    private val pendingPeers = ConcurrentHashMap<InetSocketAddress, PeerEndpoint>()
    private val recentlyDeclined = ConcurrentHashMap<InetSocketAddress, DeclinedEntry>()
    private val approvedPeerIds = ConcurrentHashMap.newKeySet<Int>()
    private val retiredPeerSalts = HashSet<Int>()

    // Client-side state.
    private val clientReplayWindow = ReplayWindow()
    @Volatile
    private var clientPeerSessionSalt: Int? = null
    @Volatile
    private var hostEndpoint: InetSocketAddress? =
        initialPeerAddress?.let { InetSocketAddress(it, remotePort) }
    @Volatile
    private var clientRoster: List<RoomParticipant> = emptyList()

    // Reliable chat retransmission & dedup.
    private val pendingChats = ConcurrentHashMap<String, PendingChat>()
    private val seenChatIds = LinkedHashSet<Long>()

    @Volatile
    private var primaryCipher: SessionCipher? = null
    @Volatile
    private var alternateCipher: SessionCipher? = null
    @Volatile
    private var socket: DatagramSocket? = null

    private var rxThread: Thread? = null
    private var keepAliveThread: Thread? = null

    private val controlExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "hoco-udp-ctl").apply { isDaemon = true }
    }
    private val relayExecutor: ThreadPoolExecutor? = if (isHost) {
        ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(32),
            { r -> Thread(r, "hoco-udp-relay").apply { isDaemon = true } },
            ThreadPoolExecutor.DiscardOldestPolicy()
        )
    } else {
        null
    }
    private val sendLock = Any()
    private val sendPayloadScratch = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)
    private val sendPacketBuffer = ByteArray(HocoPacket.MAX_PACKET_SIZE)
    private val fecEncoder = XorFecEncoder(groupSize = FEC_GROUP_SIZE, frameBytes = HocoPacket.PCM_BYTES_PER_FRAME)
    private val fecParityScratch = ByteArray(HocoPacket.PCM_BYTES_PER_FRAME)

    private val resolvedDiscoveryTargets: List<InetAddress> = when {
        discoveryTargets.isNotEmpty() -> discoveryTargets.distinct()
        initialPeerAddress != null -> listOf(initialPeerAddress)
        else -> emptyList()
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        controlExecutor.execute {
            if (!running.get()) {
                closedLatch.countDown()
                return@execute
            }

            val derivedPrimary: SessionCipher
            val derivedAlternate: SessionCipher?
            try {
                derivedPrimary = SessionCipher(
                    HocoCrypto.deriveRoomKey(roomSecret, roomSalt, pbkdf2Iterations)
                )
                derivedAlternate = if (!alternateRoomSecret.isNullOrEmpty() && alternateRoomSalt != null) {
                    SessionCipher(
                        HocoCrypto.deriveRoomKey(alternateRoomSecret, alternateRoomSalt, pbkdf2Iterations)
                    )
                } else {
                    null
                }
            } catch (t: Throwable) {
                running.set(false)
                closedLatch.countDown()
                onFatalError("Couldn't set up encrypted voice link: ${t.message ?: "error"}")
                return@execute
            }

            previousTransport?.awaitSocketClosed(500L)
            if (!running.get()) {
                closedLatch.countDown()
                return@execute
            }

            val bindPort = this@UdpIntercomTransport.localPort
            val sock = try {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    soTimeout = 200
                    // DSCP EF (0xB8) requests Wi-Fi WMM Voice (AC_VO) priority + large buffers prevent drops.
                    ignoreErrors { trafficClass = DSCP_EF_VOICE }
                    ignoreErrors {
                        sendBufferSize = SOCKET_BUFFER_BYTES
                        receiveBufferSize = SOCKET_BUFFER_BYTES
                    }
                    if (isHost || resolvedDiscoveryTargets.isNotEmpty()) {
                        ignoreErrors { broadcast = true }
                    }
                    // Crucial on no-internet hotspots and Shared Wi-Fi: bind UDP strictly to Wi-Fi.
                    if (network != null) {
                        ignoreErrors { network.bindSocket(this) }
                    }
                    val bindSockAddr = if (bindAddress != null) {
                        InetSocketAddress(bindAddress, bindPort)
                    } else {
                        InetSocketAddress(bindPort)
                    }
                    bind(bindSockAddr)
                }
            } catch (t: Throwable) {
                running.set(false)
                closedLatch.countDown()
                onFatalError("Couldn't open voice connection on port $bindPort: ${t.message ?: "error"}")
                return@execute
            }

            if (!running.get()) {
                ignoreErrors { sock.close() }
                closedLatch.countDown()
                return@execute
            }

            primaryCipher = derivedPrimary
            alternateCipher = derivedAlternate
            peers.clear()
            pendingPeers.clear()
            recentlyDeclined.clear()
            approvedPeerIds.clear()
            pendingChats.clear()
            synchronized(retiredPeerSalts) { retiredPeerSalts.clear() }
            synchronized(seenChatIds) { seenChatIds.clear() }
            clientReplayWindow.reset()
            clientPeerSessionSalt = null
            socket = sock
            lastReceivedAtMs.set(0L)
            hasEverConnected.set(false)
            handshakeTimedOut.set(false)
            awaitingApproval.set(false)
            declinedNotified.set(false)
            handshakeStartedAtMs = clockMs()
            approvalStartedAtMs = 0L

            if (isHost) {
                notifyHostRosterChanged()
            }

            rxThread = Thread(::runReceiveLoop, "hoco-udp-rx").apply {
                isDaemon = true
                start()
            }
            keepAliveThread = Thread(::runKeepAliveLoop, "hoco-udp-ka").apply {
                isDaemon = true
                start()
            }
        }
    }

    fun awaitSocketClosed(timeoutMs: Long = 500L) {
        ignoreErrors { closedLatch.await(timeoutMs, TimeUnit.MILLISECONDS) }
    }

    fun sendAudioFrame(pcmBytes: ByteArray) {
        if (!running.get() || !connected.get()) return
        val seq = audioSeq.getAndIncrement()
        synchronized(sendLock) {
            if (isHost) {
                for (peer in peers.values) {
                    val payLen = HocoPacket.encodeAudioPayload(
                        originPeerId = localPeerId,
                        audioSeq = seq,
                        pcm = pcmBytes,
                        pcmLength = pcmBytes.size,
                        out = sendPayloadScratch
                    )
                    sendEncryptedLocked(peer.cipher, PacketType.AUDIO, sendPayloadScratch, payLen, peer.address)
                }
            } else {
                val target = hostEndpoint ?: return
                val c = primaryCipher ?: return
                val payLen = HocoPacket.encodeAudioPayload(
                    originPeerId = localPeerId,
                    audioSeq = seq,
                    pcm = pcmBytes,
                    pcmLength = pcmBytes.size,
                    out = sendPayloadScratch
                )
                sendEncryptedLocked(c, PacketType.AUDIO, sendPayloadScratch, payLen, target)
            }

            // Emit 1-for-4 XOR parity frame for lossless recovery of any single dropped packet.
            val fecBlock = fecEncoder.onFrame(seq, pcmBytes, fecParityScratch)
            if (fecBlock != null) {
                sendFecBlockLocked(fecBlock.baseSeq, fecBlock.count, fecParityScratch)
            }
        }
    }

    private fun sendFecBlockLocked(baseSeq: Int, count: Int, parityBytes: ByteArray) {
        if (isHost) {
            for (peer in peers.values) {
                val payLen = HocoPacket.encodeAudioFecPayload(
                    originPeerId = localPeerId,
                    baseSeq = baseSeq,
                    count = count,
                    parity = parityBytes,
                    out = sendPayloadScratch
                )
                sendEncryptedLocked(peer.cipher, PacketType.AUDIO_FEC, sendPayloadScratch, payLen, peer.address)
            }
        } else {
            val target = hostEndpoint ?: return
            val c = primaryCipher ?: return
            val payLen = HocoPacket.encodeAudioFecPayload(
                originPeerId = localPeerId,
                baseSeq = baseSeq,
                count = count,
                parity = parityBytes,
                out = sendPayloadScratch
            )
            sendEncryptedLocked(c, PacketType.AUDIO_FEC, sendPayloadScratch, payLen, target)
        }
    }

    fun sendPttState(talking: Boolean) {
        localTalking = talking
        if (!running.get()) return
        val type = if (talking) PacketType.PTT_START else PacketType.PTT_STOP
        ignoreErrors {
            controlExecutor.execute {
                if (!talking) {
                    synchronized(sendLock) {
                        val tailBlock = fecEncoder.flush(fecParityScratch)
                        if (tailBlock != null && connected.get()) {
                            sendFecBlockLocked(tailBlock.baseSeq, tailBlock.count, fecParityScratch)
                        }
                    }
                }
                if (isHost) {
                    for (peer in peers.values) {
                        sendPeerIdPacket(peer.cipher, type, localPeerId, peer.address)
                    }
                    notifyHostRosterChanged()
                } else {
                    val target = hostEndpoint ?: return@execute
                    val c = primaryCipher ?: return@execute
                    sendPeerIdPacket(c, type, localPeerId, target)
                }
            }
        }
    }

    fun sendChatMessage(msgId: Long, text: String) {
        if (!running.get() || text.isBlank()) return
        markChatSeen(msgId)
        val payloadBuf = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)
        val payLen = HocoPacket.encodeChatPayload(
            msgId = msgId,
            originPeerId = localPeerId,
            senderName = localDisplayName,
            text = text,
            out = payloadBuf
        )
        val payload = payloadBuf.copyOf(payLen)

        ignoreErrors {
            controlExecutor.execute {
                if (isHost) {
                    if (peers.isEmpty()) {
                        onChatDeliveryFailed(msgId)
                        return@execute
                    }
                    for (peer in peers.values) {
                        enqueueChat(peer.address, peer.cipher, msgId, payload)
                    }
                } else {
                    val target = hostEndpoint
                    val c = primaryCipher
                    if (!connected.get() || target == null || c == null) {
                        onChatDeliveryFailed(msgId)
                        return@execute
                    }
                    enqueueChat(target, c, msgId, payload)
                }
            }
        }
    }

    fun approveJoinRequest(endpointKey: String) {
        if (!isHost || !running.get()) return
        ignoreErrors {
            controlExecutor.execute {
                val entry = pendingPeers.entries.firstOrNull { endpointKey(it.key) == endpointKey } ?: return@execute
                val addr = entry.key
                val peer = entry.value
                if (!pendingPeers.remove(addr, peer)) return@execute
                if (peers.size >= MAX_PEERS) {
                    sendDeclinedBurst(peer.cipher, addr)
                    recentlyDeclined[addr] = DeclinedEntry(
                        cipher = peer.cipher,
                        sessionSalt = peer.sessionSalt,
                        peerId = peer.peerId,
                        replayWindow = peer.replayWindow,
                        expiresAtMs = clockMs() + DECLINE_GRACE_MS
                    )
                    notifyPendingRequestsChanged()
                    return@execute
                }
                approvedPeerIds.add(peer.peerId)
                peer.lastReceivedAtMs = clockMs()
                peers[addr] = peer
                sendHelloAck(peer)
                markConnected()
                broadcastRoster()
                notifyHostRosterChanged()
                notifyPendingRequestsChanged()
            }
        }
    }

    fun declineJoinRequest(endpointKey: String) {
        if (!isHost || !running.get()) return
        ignoreErrors {
            controlExecutor.execute {
                val entry = pendingPeers.entries.firstOrNull { endpointKey(it.key) == endpointKey } ?: return@execute
                val addr = entry.key
                val peer = entry.value
                if (!pendingPeers.remove(addr, peer)) return@execute
                sendDeclinedBurst(peer.cipher, addr)
                recentlyDeclined[addr] = DeclinedEntry(
                    cipher = peer.cipher,
                    sessionSalt = peer.sessionSalt,
                    peerId = peer.peerId,
                    replayWindow = peer.replayWindow,
                    expiresAtMs = clockMs() + DECLINE_GRACE_MS
                )
                notifyPendingRequestsChanged()
            }
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return

        ignoreErrors {
            controlExecutor.execute {
                val sockToClose = socket
                val rx = rxThread
                val ka = keepAliveThread
                rxThread = null
                keepAliveThread = null

                if (sockToClose != null && !sockToClose.isClosed) {
                    if (isHost) {
                        for (peer in peers.values) {
                            sendPeerIdPacket(peer.cipher, PacketType.BYE, localPeerId, peer.address, allowWhileStopped = true)
                        }
                        for (pending in pendingPeers.values) {
                            sendPeerIdPacket(pending.cipher, PacketType.BYE, localPeerId, pending.address, allowWhileStopped = true)
                        }
                    } else if (connected.get() || awaitingApproval.get()) {
                        val target = hostEndpoint
                        val c = primaryCipher
                        if (target != null && c != null) {
                            sendPeerIdPacket(c, PacketType.BYE, localPeerId, target, allowWhileStopped = true)
                        }
                    }
                }
                val hadPending = pendingPeers.isNotEmpty()
                peers.clear()
                pendingPeers.clear()
                recentlyDeclined.clear()
                approvedPeerIds.clear()
                pendingChats.clear()
                socket = null
                connected.set(false)
                awaitingApproval.set(false)
                if (isHost && hadPending) {
                    notifyPendingRequestsChanged()
                }
                ignoreErrors { sockToClose?.close() }
                closedLatch.countDown()
                rx?.interrupt()
                ka?.interrupt()
                ignoreErrors { rx?.join(300) }
                ignoreErrors { ka?.join(300) }
            }
        }
        relayExecutor?.shutdownNow()
        controlExecutor.shutdown()
    }

    private fun runReceiveLoop() {
        val rxBuf = ByteArray(HocoPacket.MAX_PACKET_SIZE)
        val plainBuf = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)
        val packet = DatagramPacket(rxBuf, rxBuf.size)
        val pCipher = primaryCipher ?: return
        val altCipher = alternateCipher

        while (running.get() && !Thread.currentThread().isInterrupted) {
            val sock = socket ?: break
            try {
                packet.length = rxBuf.size
                sock.receive(packet)
            } catch (_: SocketTimeoutException) {
                continue
            } catch (_: Throwable) {
                if (!running.get()) break
                continue
            }

            val senderAddr = InetSocketAddress(packet.address, packet.port)

            if (isHost) {
                handleHostPacket(senderAddr, packet.data, packet.length, plainBuf, pCipher, altCipher)
            } else {
                handleClientPacket(senderAddr, packet.data, packet.length, plainBuf, pCipher)
            }
        }
    }

    private fun handleHostPacket(
        senderAddr: InetSocketAddress,
        data: ByteArray,
        length: Int,
        plainBuf: ByteArray,
        pCipher: SessionCipher,
        altCipher: SessionCipher?
    ) {
        val existing = peers[senderAddr]
        if (existing != null) {
            val decoded = HocoPacket.decodeAndDecrypt(
                cipher = existing.cipher,
                expectedDirection = peerDirection,
                expectedSessionSalt = existing.sessionSalt,
                isSaltRetired = { salt -> synchronized(retiredPeerSalts) { salt in retiredPeerSalts } },
                replayWindow = existing.replayWindow,
                packetBuf = data,
                length = length,
                outPlaintext = plainBuf
            )
            if (decoded != null) {
                existing.lastReceivedAtMs = clockMs()
                dispatchHostDecoded(existing, decoded.type, decoded.senderId, plainBuf, decoded.payloadOffset, decoded.payloadLength)
                return
            }

            // Allow immediate authenticated rejoin from the same IP:port with a fresh non-retired salt.
            val rejoinWindow = ReplayWindow()
            var rejoinCipher: SessionCipher? = null
            val rejoinDecoded = HocoPacket.decodeAndDecrypt(
                cipher = pCipher,
                expectedDirection = peerDirection,
                expectedSessionSalt = null,
                isSaltRetired = { salt ->
                    salt == existing.sessionSalt || synchronized(retiredPeerSalts) { salt in retiredPeerSalts }
                },
                replayWindow = rejoinWindow,
                packetBuf = data,
                length = length,
                outPlaintext = plainBuf
            )?.also { rejoinCipher = pCipher }
                ?: altCipher?.let { ac ->
                    HocoPacket.decodeAndDecrypt(
                        cipher = ac,
                        expectedDirection = peerDirection,
                        expectedSessionSalt = null,
                        isSaltRetired = { salt ->
                            salt == existing.sessionSalt || synchronized(retiredPeerSalts) { salt in retiredPeerSalts }
                        },
                        replayWindow = rejoinWindow,
                        packetBuf = data,
                        length = length,
                        outPlaintext = plainBuf
                    )?.also { rejoinCipher = ac }
                }
            if (rejoinDecoded == null || rejoinDecoded.type != PacketType.HELLO) return

            retireSalt(existing.sessionSalt)
            pendingChats.keys.removeIf { it.startsWith("${existing.address}|") }
            if (existing.isTalking) {
                onPeerTalkingChanged(existing.peerId, false)
            }
            val rejoined = PeerEndpoint(
                address = senderAddr,
                cipher = rejoinCipher!!,
                sessionSalt = rejoinDecoded.sessionSalt,
                peerId = rejoinDecoded.senderId,
                displayName = HocoPacket.decodeHelloName(plainBuf, rejoinDecoded.payloadOffset, rejoinDecoded.payloadLength),
                replayWindow = rejoinWindow,
                lastReceivedAtMs = clockMs()
            )
            peers[senderAddr] = rejoined
            sendHelloAck(rejoined)
            markConnected()
            broadcastRoster()
            notifyHostRosterChanged()
            return
        }

        // Recently declined peer: re-send JOIN_DECLINED on retry during grace window (handles UDP drops).
        val declined = recentlyDeclined[senderAddr]
        if (declined != null) {
            val now = clockMs()
            if (now <= declined.expiresAtMs) {
                val retryDecoded = HocoPacket.decodeAndDecrypt(
                    cipher = declined.cipher,
                    expectedDirection = peerDirection,
                    expectedSessionSalt = declined.sessionSalt,
                    isSaltRetired = { salt -> synchronized(retiredPeerSalts) { salt in retiredPeerSalts } },
                    replayWindow = declined.replayWindow,
                    packetBuf = data,
                    length = length,
                    outPlaintext = plainBuf
                )
                if (retryDecoded != null &&
                    retryDecoded.type == PacketType.HELLO &&
                    retryDecoded.senderId == declined.peerId
                ) {
                    sendEmptyPacket(declined.cipher, PacketType.JOIN_DECLINED, senderAddr)
                    return
                }
                if (retryDecoded != null && retryDecoded.type == PacketType.BYE) {
                    if (recentlyDeclined.remove(senderAddr, declined)) {
                        retireSalt(declined.sessionSalt)
                    }
                    return
                }
            } else if (recentlyDeclined.remove(senderAddr, declined)) {
                retireSalt(declined.sessionSalt)
            }
        }

        // Pending (unapproved) joiner in a Private room: only accept HELLO retries or BYE.
        val pending = pendingPeers[senderAddr]
        if (pending != null) {
            val pendingDecoded = HocoPacket.decodeAndDecrypt(
                cipher = pending.cipher,
                expectedDirection = peerDirection,
                expectedSessionSalt = pending.sessionSalt,
                isSaltRetired = { salt -> synchronized(retiredPeerSalts) { salt in retiredPeerSalts } },
                replayWindow = pending.replayWindow,
                packetBuf = data,
                length = length,
                outPlaintext = plainBuf
            )
            if (pendingDecoded != null) {
                pending.lastReceivedAtMs = clockMs()
                when (pendingDecoded.type) {
                    PacketType.BYE -> {
                        if (pendingPeers.remove(senderAddr, pending)) {
                            retireSalt(pending.sessionSalt)
                            notifyPendingRequestsChanged()
                        }
                    }
                    PacketType.HELLO -> {
                        val updatedName = HocoPacket.decodeHelloName(plainBuf, pendingDecoded.payloadOffset, pendingDecoded.payloadLength)
                        val nameChanged = updatedName != pending.displayName
                        pending.displayName = updatedName
                        sendEmptyPacket(pending.cipher, PacketType.JOIN_PENDING, senderAddr)
                        if (nameChanged) notifyPendingRequestsChanged()
                    }
                    else -> {
                        // Unapproved peers cannot send audio, PTT, or chat.
                    }
                }
                return
            }

            // Allow fresh-salt HELLO retry from the same pending endpoint.
            val retryWindow = ReplayWindow()
            var retryCipher: SessionCipher? = null
            val retryDecoded = HocoPacket.decodeAndDecrypt(
                cipher = pCipher,
                expectedDirection = peerDirection,
                expectedSessionSalt = null,
                isSaltRetired = { salt ->
                    salt == pending.sessionSalt || synchronized(retiredPeerSalts) { salt in retiredPeerSalts }
                },
                replayWindow = retryWindow,
                packetBuf = data,
                length = length,
                outPlaintext = plainBuf
            )?.also { retryCipher = pCipher }
                ?: altCipher?.let { ac ->
                    HocoPacket.decodeAndDecrypt(
                        cipher = ac,
                        expectedDirection = peerDirection,
                        expectedSessionSalt = null,
                        isSaltRetired = { salt ->
                            salt == pending.sessionSalt || synchronized(retiredPeerSalts) { salt in retiredPeerSalts }
                        },
                        replayWindow = retryWindow,
                        packetBuf = data,
                        length = length,
                        outPlaintext = plainBuf
                    )?.also { retryCipher = ac }
                }
            if (retryDecoded == null || retryDecoded.type != PacketType.HELLO) return

            retireSalt(pending.sessionSalt)
            val refreshed = PeerEndpoint(
                address = senderAddr,
                cipher = retryCipher!!,
                sessionSalt = retryDecoded.sessionSalt,
                peerId = retryDecoded.senderId,
                displayName = HocoPacket.decodeHelloName(plainBuf, retryDecoded.payloadOffset, retryDecoded.payloadLength),
                replayWindow = retryWindow,
                lastReceivedAtMs = clockMs()
            )
            pendingPeers[senderAddr] = refreshed
            sendEmptyPacket(refreshed.cipher, PacketType.JOIN_PENDING, senderAddr)
            notifyPendingRequestsChanged()
            return
        }

        // New joiner.
        if (peers.size >= MAX_PEERS) return
        val tempWindow = ReplayWindow()
        var matchedCipher: SessionCipher? = null
        val decoded = HocoPacket.decodeAndDecrypt(
            cipher = pCipher,
            expectedDirection = peerDirection,
            expectedSessionSalt = null,
            isSaltRetired = { salt -> synchronized(retiredPeerSalts) { salt in retiredPeerSalts } },
            replayWindow = tempWindow,
            packetBuf = data,
            length = length,
            outPlaintext = plainBuf
        )?.also { matchedCipher = pCipher }
            ?: altCipher?.let { ac ->
                HocoPacket.decodeAndDecrypt(
                    cipher = ac,
                    expectedDirection = peerDirection,
                    expectedSessionSalt = null,
                    isSaltRetired = { salt -> synchronized(retiredPeerSalts) { salt in retiredPeerSalts } },
                    replayWindow = tempWindow,
                    packetBuf = data,
                    length = length,
                    outPlaintext = plainBuf
                )?.also { matchedCipher = ac }
            } ?: return

        // Require non-BYE valid packet to register a peer.
        if (decoded.type == PacketType.BYE) return

        if (requireJoinApproval && decoded.senderId !in approvedPeerIds) {
            if (decoded.type != PacketType.HELLO) return
            if (pendingPeers.size >= MAX_PENDING_PEERS) return
            val name = HocoPacket.decodeHelloName(plainBuf, decoded.payloadOffset, decoded.payloadLength)
            val pendingPeer = PeerEndpoint(
                address = senderAddr,
                cipher = matchedCipher!!,
                sessionSalt = decoded.sessionSalt,
                peerId = decoded.senderId,
                displayName = name,
                replayWindow = tempWindow,
                lastReceivedAtMs = clockMs()
            )
            pendingPeers[senderAddr] = pendingPeer
            sendEmptyPacket(pendingPeer.cipher, PacketType.JOIN_PENDING, senderAddr)
            notifyPendingRequestsChanged()
            return
        }

        val name = if (decoded.type == PacketType.HELLO) {
            HocoPacket.decodeHelloName(plainBuf, decoded.payloadOffset, decoded.payloadLength)
        } else {
            "Member"
        }

        approvedPeerIds.add(decoded.senderId)
        val newPeer = PeerEndpoint(
            address = senderAddr,
            cipher = matchedCipher!!,
            sessionSalt = decoded.sessionSalt,
            peerId = decoded.senderId,
            displayName = name,
            replayWindow = tempWindow,
            lastReceivedAtMs = clockMs()
        )
        peers[senderAddr] = newPeer
        sendHelloAck(newPeer)
        markConnected()
        broadcastRoster()
        notifyHostRosterChanged()

        if (decoded.type != PacketType.HELLO) {
            dispatchHostDecoded(newPeer, decoded.type, decoded.senderId, plainBuf, decoded.payloadOffset, decoded.payloadLength)
        }
    }

    private fun dispatchHostDecoded(
        sender: PeerEndpoint,
        type: PacketType,
        senderId: Int,
        plainBuf: ByteArray,
        offset: Int,
        length: Int
    ) {
        when (type) {
            PacketType.HELLO -> {
                val updatedName = HocoPacket.decodeHelloName(plainBuf, offset, length)
                val nameChanged = updatedName != sender.displayName
                sender.displayName = updatedName
                sendHelloAck(sender)
                sendRosterTo(sender)
                if (nameChanged) {
                    broadcastRoster()
                    notifyHostRosterChanged()
                }
            }
            PacketType.HEARTBEAT -> {
                // Timestamp already updated.
            }
            PacketType.AUDIO -> {
                val audioSeq = HocoPacket.decodeAudioSeq(plainBuf, offset)
                val pcmOff = offset + HocoPacket.AUDIO_HEADER_SIZE
                val pcmLen = length - HocoPacket.AUDIO_HEADER_SIZE
                if (pcmLen == HocoPacket.PCM_BYTES_PER_FRAME) {
                    // Deliver to host speaker immediately on rxThread.
                    onAudioPacket(sender.peerId, audioSeq, plainBuf, pcmOff, pcmLen)

                    // Relay off rxThread so multi-peer encryption never stalls incoming reads.
                    if (peers.size > 1) {
                        val relayCopy = plainBuf.copyOfRange(pcmOff, pcmOff + pcmLen)
                        val senderAddr = sender.address
                        val originId = sender.peerId
                        ignoreErrors {
                            relayExecutor?.execute {
                                if (!running.get()) return@execute
                                for (other in peers.values) {
                                    if (other.address == senderAddr) continue
                                    synchronized(sendLock) {
                                        val payLen = HocoPacket.encodeAudioPayload(
                                            originPeerId = originId,
                                            audioSeq = audioSeq,
                                            pcm = relayCopy,
                                            pcmOffset = 0,
                                            pcmLength = pcmLen,
                                            out = sendPayloadScratch
                                        )
                                        sendEncryptedLocked(other.cipher, PacketType.AUDIO, sendPayloadScratch, payLen, other.address)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            PacketType.AUDIO_FEC -> {
                val baseSeq = HocoPacket.decodeFecBaseSeq(plainBuf, offset)
                val count = HocoPacket.decodeFecCount(plainBuf, offset)
                val fecOff = offset + HocoPacket.AUDIO_FEC_HEADER_SIZE
                val fecLen = length - HocoPacket.AUDIO_FEC_HEADER_SIZE
                if (fecLen == HocoPacket.PCM_BYTES_PER_FRAME) {
                    onAudioFecPacket(sender.peerId, baseSeq, count, plainBuf, fecOff, fecLen)
                    if (peers.size > 1) {
                        val relayCopy = plainBuf.copyOfRange(fecOff, fecOff + fecLen)
                        val senderAddr = sender.address
                        val originId = sender.peerId
                        ignoreErrors {
                            relayExecutor?.execute {
                                if (!running.get()) return@execute
                                for (other in peers.values) {
                                    if (other.address == senderAddr) continue
                                    synchronized(sendLock) {
                                        val payLen = HocoPacket.encodeAudioFecPayload(
                                            originPeerId = originId,
                                            baseSeq = baseSeq,
                                            count = count,
                                            parity = relayCopy,
                                            parityOffset = 0,
                                            parityLength = fecLen,
                                            out = sendPayloadScratch
                                        )
                                        sendEncryptedLocked(other.cipher, PacketType.AUDIO_FEC, sendPayloadScratch, payLen, other.address)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            PacketType.PTT_START, PacketType.PTT_STOP -> {
                val talking = type == PacketType.PTT_START
                sender.isTalking = talking
                onPeerTalkingChanged(sender.peerId, talking)
                for (other in peers.values) {
                    if (other.address == sender.address) continue
                    sendPeerIdPacket(other.cipher, type, sender.peerId, other.address)
                }
                broadcastRoster()
                notifyHostRosterChanged()
            }
            PacketType.CHAT -> {
                val chat = HocoPacket.decodeChatPayload(plainBuf, offset, length) ?: return
                sendChatAck(sender.cipher, chat.msgId, sender.address)
                if (markChatSeen(chat.msgId)) {
                    onChatMessage(chat.msgId, sender.peerId, sender.displayName, chat.text)
                    val relayBuf = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)
                    val relayLen = HocoPacket.encodeChatPayload(
                        msgId = chat.msgId,
                        originPeerId = sender.peerId,
                        senderName = sender.displayName,
                        text = chat.text,
                        out = relayBuf
                    )
                    val relayPayload = relayBuf.copyOf(relayLen)
                    for (other in peers.values) {
                        if (other.address == sender.address) continue
                        enqueueChat(other.address, other.cipher, chat.msgId, relayPayload)
                    }
                }
            }
            PacketType.CHAT_ACK -> {
                val msgId = HocoPacket.decodeChatAck(plainBuf, offset, length) ?: return
                pendingChats.remove(chatKey(sender.address, msgId))
            }
            PacketType.BYE -> {
                removeHostPeer(sender, graceful = true)
            }
            PacketType.HELLO_ACK, PacketType.ROSTER, PacketType.JOIN_PENDING, PacketType.JOIN_DECLINED -> {
                // Host ignores client-sent host-only control messages.
            }
        }
    }

    private fun handleClientPacket(
        senderAddr: InetSocketAddress,
        data: ByteArray,
        length: Int,
        plainBuf: ByteArray,
        pCipher: SessionCipher
    ) {
        // Peer-lock before decrypt so a third endpoint cannot mutate the replay window.
        if (connected.get()) {
            val locked = hostEndpoint ?: return
            if (senderAddr != locked) return
        }

        val decoded = HocoPacket.decodeAndDecrypt(
            cipher = pCipher,
            expectedDirection = peerDirection,
            expectedSessionSalt = clientPeerSessionSalt,
            isSaltRetired = { salt -> synchronized(retiredPeerSalts) { salt in retiredPeerSalts } },
            replayWindow = clientReplayWindow,
            packetBuf = data,
            length = length,
            outPlaintext = plainBuf
        ) ?: return

        if (!connected.get()) {
            hostEndpoint = senderAddr
        }
        if (clientPeerSessionSalt == null) {
            clientPeerSessionSalt = decoded.sessionSalt
        }
        lastReceivedAtMs.set(clockMs())

        when (decoded.type) {
            PacketType.HELLO_ACK -> {
                val ack = HocoPacket.decodeHelloAck(plainBuf, decoded.payloadOffset, decoded.payloadLength)
                if (ack != null) {
                    if (ack.roomName.isNotEmpty()) {
                        onRoomInfoReceived(ack.roomName)
                    }
                    if (clientRoster.isEmpty()) {
                        val initialRoster = listOf(
                            RoomParticipant(ack.hostPeerId, ack.hostName, isHost = true),
                            RoomParticipant(localPeerId, localDisplayName, isSelf = true, isTalking = localTalking)
                        )
                        clientRoster = initialRoster
                        onPeersChanged(initialRoster)
                    }
                }
                markConnected()
            }
            PacketType.HEARTBEAT -> {
                if (!connected.get()) markConnected()
            }
            PacketType.AUDIO -> {
                if (!connected.get()) markConnected()
                val originId = HocoPacket.decodeAudioOrigin(plainBuf, decoded.payloadOffset)
                val audioSeq = HocoPacket.decodeAudioSeq(plainBuf, decoded.payloadOffset)
                val pcmOff = decoded.payloadOffset + HocoPacket.AUDIO_HEADER_SIZE
                val pcmLen = decoded.payloadLength - HocoPacket.AUDIO_HEADER_SIZE
                if (pcmLen == HocoPacket.PCM_BYTES_PER_FRAME && originId != localPeerId) {
                    onAudioPacket(originId, audioSeq, plainBuf, pcmOff, pcmLen)
                }
            }
            PacketType.AUDIO_FEC -> {
                if (!connected.get()) markConnected()
                val originId = HocoPacket.decodeFecOrigin(plainBuf, decoded.payloadOffset)
                val baseSeq = HocoPacket.decodeFecBaseSeq(plainBuf, decoded.payloadOffset)
                val count = HocoPacket.decodeFecCount(plainBuf, decoded.payloadOffset)
                val fecOff = decoded.payloadOffset + HocoPacket.AUDIO_FEC_HEADER_SIZE
                val fecLen = decoded.payloadLength - HocoPacket.AUDIO_FEC_HEADER_SIZE
                if (fecLen == HocoPacket.PCM_BYTES_PER_FRAME && originId != localPeerId) {
                    onAudioFecPacket(originId, baseSeq, count, plainBuf, fecOff, fecLen)
                }
            }
            PacketType.PTT_START, PacketType.PTT_STOP -> {
                val originId = HocoPacket.decodePeerIdPayload(plainBuf, decoded.payloadOffset, decoded.payloadLength) ?: return
                val talking = decoded.type == PacketType.PTT_START
                if (originId != localPeerId) {
                    onPeerTalkingChanged(originId, talking)
                    clientRoster = clientRoster.map {
                        if (it.peerId == originId) it.copy(isTalking = talking) else it
                    }
                    onPeersChanged(clientRoster)
                }
            }
            PacketType.ROSTER -> {
                val entries = HocoPacket.decodeRosterPayload(plainBuf, decoded.payloadOffset, decoded.payloadLength) ?: return
                val mapped = entries.mapIndexed { idx, e ->
                    RoomParticipant(
                        peerId = e.peerId,
                        name = e.name,
                        isSelf = e.peerId == localPeerId,
                        isHost = idx == 0,
                        isTalking = if (e.peerId == localPeerId) localTalking else e.isTalking
                    )
                }
                clientRoster = mapped
                onPeersChanged(mapped)
                if (!connected.get()) markConnected()
            }
            PacketType.CHAT -> {
                val chat = HocoPacket.decodeChatPayload(plainBuf, decoded.payloadOffset, decoded.payloadLength) ?: return
                val target = hostEndpoint ?: senderAddr
                sendChatAck(pCipher, chat.msgId, target)
                if (chat.originPeerId != localPeerId && markChatSeen(chat.msgId)) {
                    onChatMessage(chat.msgId, chat.originPeerId, chat.senderName, chat.text)
                }
            }
            PacketType.CHAT_ACK -> {
                val msgId = HocoPacket.decodeChatAck(plainBuf, decoded.payloadOffset, decoded.payloadLength) ?: return
                val target = hostEndpoint ?: senderAddr
                pendingChats.remove(chatKey(target, msgId))
            }
            PacketType.BYE -> {
                if (connected.compareAndSet(true, false)) {
                    retireSalt(clientPeerSessionSalt)
                    clientPeerSessionSalt = null
                    failPendingChats()
                    onPeerTalkingChanged(0, false)
                    onPeerLeft()
                } else if (awaitingApproval.compareAndSet(true, false)) {
                    declinedNotified.set(true)
                    retireSalt(clientPeerSessionSalt)
                    clientPeerSessionSalt = null
                    onPeerLeft()
                }
            }
            PacketType.JOIN_PENDING -> {
                if (!connected.get() && awaitingApproval.compareAndSet(false, true)) {
                    approvalStartedAtMs = clockMs()
                    onAwaitingApproval()
                }
            }
            PacketType.JOIN_DECLINED -> {
                if (declinedNotified.compareAndSet(false, true)) {
                    awaitingApproval.set(false)
                    onJoinDeclined()
                }
            }
            PacketType.HELLO -> {
                // Clients ignore HELLO broadcasts from other clients.
            }
        }
    }

    private fun runKeepAliveLoop() {
        while (running.get() && !Thread.currentThread().isInterrupted) {
            val now = clockMs()

            if (isHost) {
                for (peer in peers.values) {
                    sendEmptyPacket(peer.cipher, PacketType.HEARTBEAT, peer.address)
                    if (now - peer.lastReceivedAtMs > disconnectTimeoutMs) {
                        removeHostPeer(peer, graceful = false)
                    }
                }
                var pendingExpired = false
                for (pending in pendingPeers.values) {
                    if (now - pending.lastReceivedAtMs > disconnectTimeoutMs) {
                        if (pendingPeers.remove(pending.address, pending)) {
                            retireSalt(pending.sessionSalt)
                            pendingExpired = true
                        }
                    }
                }
                if (pendingExpired) {
                    notifyPendingRequestsChanged()
                }
                for (declined in recentlyDeclined.values) {
                    if (now > declined.expiresAtMs) {
                        val addr = recentlyDeclined.entries.firstOrNull { it.value === declined }?.key
                        if (addr != null && recentlyDeclined.remove(addr, declined)) {
                            retireSalt(declined.sessionSalt)
                        }
                    }
                }
            } else {
                if (declinedNotified.get()) break
                if (!connected.get()) {
                    if (awaitingApproval.get()) {
                        if (approvalTimeoutMs > 0L && now - approvalStartedAtMs > approvalTimeoutMs) {
                            if (handshakeTimedOut.compareAndSet(false, true)) {
                                onApprovalTimeout()
                            }
                            break
                        }
                        val target = hostEndpoint
                        val c = primaryCipher
                        if (target != null && c != null) {
                            sendHello(c, target)
                        }
                    } else if (resolvedDiscoveryTargets.isNotEmpty()) {
                        if (!hasEverConnected.get() &&
                            handshakeTimeoutMs > 0L &&
                            now - handshakeStartedAtMs > handshakeTimeoutMs
                        ) {
                            if (handshakeTimedOut.compareAndSet(false, true)) {
                                onHandshakeTimeout()
                            }
                            break
                        }
                        val c = primaryCipher
                        if (c != null) {
                            for (target in resolvedDiscoveryTargets) {
                                sendHello(c, InetSocketAddress(target, remotePort))
                            }
                        }
                    }
                } else {
                    val target = hostEndpoint
                    val c = primaryCipher
                    if (target != null && c != null) {
                        sendEmptyPacket(c, PacketType.HEARTBEAT, target)
                    }
                    val lastRx = lastReceivedAtMs.get()
                    if (lastRx > 0L && now - lastRx > disconnectTimeoutMs) {
                        if (connected.compareAndSet(true, false)) {
                            // Rotate our outbound salt so the host accepts fresh HELLO retries,
                            // and leave the host's salt un-retired so we can rejoin the same host.
                            synchronized(sendLock) {
                                rotateTxSaltLocked()
                            }
                            clientPeerSessionSalt = null
                            failPendingChats()
                            onPeerTalkingChanged(0, false)
                            onConnectionLost()
                        }
                    }
                }
            }

            retryPendingChats(now)

            try {
                val baseSleep = if (connected.get()) heartbeatIntervalMs else helloIntervalMs
                val sleepMs = if (pendingChats.isNotEmpty()) minOf(baseSleep, CHAT_RETRY_INTERVAL_MS) else baseSleep
                Thread.sleep(sleepMs)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private fun removeHostPeer(peer: PeerEndpoint, graceful: Boolean) {
        if (!peers.remove(peer.address, peer)) return
        retireSalt(peer.sessionSalt)
        pendingChats.keys.removeIf { it.startsWith("${peer.address}|") }
        onPeerTalkingChanged(peer.peerId, false)

        if (peers.isEmpty()) {
            if (connected.compareAndSet(true, false)) {
                notifyHostRosterChanged()
                if (graceful) onPeerLeft() else onConnectionLost()
            } else {
                notifyHostRosterChanged()
            }
        } else {
            broadcastRoster()
            notifyHostRosterChanged()
        }
    }

    private fun buildRosterEntries(): List<RosterEntry> {
        val list = ArrayList<RosterEntry>(peers.size + 1)
        list.add(RosterEntry(peerId = localPeerId, isTalking = localTalking, name = localDisplayName))
        for (peer in peers.values) {
            list.add(RosterEntry(peerId = peer.peerId, isTalking = peer.isTalking, name = peer.displayName))
        }
        return list
    }

    private fun notifyHostRosterChanged() {
        val participants = ArrayList<RoomParticipant>(peers.size + 1)
        participants.add(
            RoomParticipant(
                peerId = localPeerId,
                name = localDisplayName,
                isSelf = true,
                isHost = true,
                isTalking = localTalking
            )
        )
        for (peer in peers.values) {
            participants.add(
                RoomParticipant(
                    peerId = peer.peerId,
                    name = peer.displayName,
                    isSelf = false,
                    isHost = false,
                    isTalking = peer.isTalking
                )
            )
        }
        onPeersChanged(participants)
    }

    private fun broadcastRoster() {
        val entries = buildRosterEntries()
        for (peer in peers.values) {
            synchronized(sendLock) {
                val payLen = HocoPacket.encodeRosterPayload(entries, sendPayloadScratch)
                sendEncryptedLocked(peer.cipher, PacketType.ROSTER, sendPayloadScratch, payLen, peer.address)
            }
        }
    }

    private fun sendRosterTo(peer: PeerEndpoint) {
        val entries = buildRosterEntries()
        synchronized(sendLock) {
            val payLen = HocoPacket.encodeRosterPayload(entries, sendPayloadScratch)
            sendEncryptedLocked(peer.cipher, PacketType.ROSTER, sendPayloadScratch, payLen, peer.address)
        }
    }

    private fun sendHello(cipher: SessionCipher, target: InetSocketAddress) {
        if (!running.get()) return
        synchronized(sendLock) {
            val payLen = HocoPacket.encodeHelloPayload(localDisplayName, sendPayloadScratch)
            sendEncryptedLocked(cipher, PacketType.HELLO, sendPayloadScratch, payLen, target)
        }
    }

    private fun sendHelloAck(peer: PeerEndpoint) {
        if (!running.get()) return
        synchronized(sendLock) {
            val payLen = HocoPacket.encodeHelloAckPayload(localPeerId, roomName, localDisplayName, sendPayloadScratch)
            sendEncryptedLocked(peer.cipher, PacketType.HELLO_ACK, sendPayloadScratch, payLen, peer.address)
        }
    }

    private fun sendChatAck(cipher: SessionCipher, msgId: Long, target: InetSocketAddress) {
        if (!running.get()) return
        synchronized(sendLock) {
            val payLen = HocoPacket.encodeChatAckPayload(msgId, sendPayloadScratch)
            sendEncryptedLocked(cipher, PacketType.CHAT_ACK, sendPayloadScratch, payLen, target)
        }
    }

    private fun sendPeerIdPacket(
        cipher: SessionCipher,
        type: PacketType,
        peerId: Int,
        target: InetSocketAddress,
        allowWhileStopped: Boolean = false
    ) {
        if (!running.get() && !allowWhileStopped) return
        synchronized(sendLock) {
            val payLen = HocoPacket.encodePeerIdPayload(peerId, sendPayloadScratch)
            sendEncryptedLocked(cipher, type, sendPayloadScratch, payLen, target)
        }
    }

    private fun sendEmptyPacket(cipher: SessionCipher, type: PacketType, target: InetSocketAddress) {
        if (!running.get()) return
        synchronized(sendLock) {
            sendEncryptedLocked(cipher, type, null, 0, target)
        }
    }

    private fun enqueueChat(target: InetSocketAddress, cipher: SessionCipher, msgId: Long, payload: ByteArray) {
        val key = chatKey(target, msgId)
        val pending = PendingChat(target, cipher, msgId, payload, attempts = 1, lastSentAtMs = clockMs())
        pendingChats[key] = pending
        synchronized(sendLock) {
            sendEncryptedLocked(cipher, PacketType.CHAT, payload, payload.size, target)
        }
    }

    private fun retryPendingChats(now: Long) {
        if (pendingChats.isEmpty()) return
        val iter = pendingChats.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            val p = entry.value
            if (p.attempts >= MAX_CHAT_ATTEMPTS) {
                iter.remove()
                onChatDeliveryFailed(p.msgId)
                continue
            }
            if (now - p.lastSentAtMs >= CHAT_RETRY_INTERVAL_MS) {
                p.attempts++
                p.lastSentAtMs = now
                synchronized(sendLock) {
                    sendEncryptedLocked(p.cipher, PacketType.CHAT, p.payload, p.payload.size, p.target)
                }
            }
        }
    }

    private fun failPendingChats() {
        val failedIds = LinkedHashSet<Long>()
        val iter = pendingChats.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            failedIds.add(entry.value.msgId)
            iter.remove()
        }
        for (id in failedIds) {
            onChatDeliveryFailed(id)
        }
    }

    private fun rotateTxSaltLocked() {
        val prev = txSessionSalt
        var next = HocoCrypto.generateSessionSalt()
        while (next == prev) {
            next = HocoCrypto.generateSessionSalt()
        }
        txSessionSalt = next
        txCounter.set(1L)
    }

    private fun sendEncryptedLocked(
        cipher: SessionCipher,
        type: PacketType,
        payload: ByteArray?,
        payloadLength: Int,
        target: InetSocketAddress
    ) {
        val sock = socket ?: return
        val len = HocoPacket.encodeEncrypted(
            cipher = cipher,
            type = type,
            direction = myDirection,
            sessionSalt = txSessionSalt,
            counter = txCounter.getAndIncrement(),
            senderId = localPeerId,
            payload = payload,
            payloadLength = payloadLength,
            outBuffer = sendPacketBuffer
        )
        ignoreErrors {
            sock.send(DatagramPacket(sendPacketBuffer, len, target))
        }
    }

    private fun markChatSeen(msgId: Long): Boolean {
        synchronized(seenChatIds) {
            if (!seenChatIds.add(msgId)) return false
            if (seenChatIds.size > MAX_SEEN_CHAT_IDS) {
                seenChatIds.firstOrNull()?.let { seenChatIds.remove(it) }
            }
            return true
        }
    }

    private fun retireSalt(salt: Int?) {
        if (salt == null) return
        synchronized(retiredPeerSalts) {
            if (retiredPeerSalts.size >= MAX_RETIRED_SALTS) {
                retiredPeerSalts.clear()
            }
            retiredPeerSalts.add(salt)
        }
    }

    private fun markConnected() {
        awaitingApproval.set(false)
        hasEverConnected.set(true)
        if (connected.compareAndSet(false, true)) {
            onConnected()
        }
    }

    private fun sendDeclinedBurst(cipher: SessionCipher, target: InetSocketAddress) {
        sendEmptyPacket(cipher, PacketType.JOIN_DECLINED, target)
        sendEmptyPacket(cipher, PacketType.JOIN_DECLINED, target)
    }

    private fun notifyPendingRequestsChanged() {
        val list = pendingPeers.entries
            .map { (addr, peer) ->
                PendingJoinRequest(
                    peerId = peer.peerId,
                    displayName = peer.displayName,
                    endpointKey = endpointKey(addr)
                )
            }
            .sortedBy { it.displayName.lowercase() }
        onPendingJoinRequestsChanged(list)
    }

    private fun endpointKey(addr: InetSocketAddress): String =
        "${addr.address.hostAddress}:${addr.port}"

    private fun chatKey(target: InetSocketAddress, msgId: Long): String = "$target|$msgId"

    private inline fun ignoreErrors(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
            // Best-effort cleanup or UDP send.
        }
    }

    companion object {
        const val HELLO_INTERVAL_MS = 500L
        const val HEARTBEAT_INTERVAL_MS = 1_000L
        const val DISCONNECT_TIMEOUT_MS = 3_000L
        const val HANDSHAKE_TIMEOUT_MS = 12_000L
        const val APPROVAL_TIMEOUT_MS = 60_000L
        const val DECLINE_GRACE_MS = 5_000L
        const val MAX_PEERS = 8
        const val MAX_PENDING_PEERS = 12
        const val HOST_DEFAULT_PEER_ID = 1
        const val FEC_GROUP_SIZE = 4
        private const val DSCP_EF_VOICE = 0xB8
        private const val SOCKET_BUFFER_BYTES = 262_144
        private const val CHAT_RETRY_INTERVAL_MS = 400L
        private const val MAX_CHAT_ATTEMPTS = 8
        private const val MAX_SEEN_CHAT_IDS = 256
        private const val MAX_RETIRED_SALTS = 256
    }
}
