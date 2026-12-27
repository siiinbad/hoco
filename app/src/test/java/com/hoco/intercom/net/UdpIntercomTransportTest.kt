package com.hoco.intercom.net

import com.hoco.intercom.model.PendingJoinRequest
import com.hoco.intercom.model.RoomParticipant
import com.hoco.intercom.protocol.HocoPacket
import com.hoco.intercom.protocol.PacketType
import com.hoco.intercom.security.HocoCrypto
import com.hoco.intercom.security.SessionCipher
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UdpIntercomTransportTest {

    private val loopback: InetAddress = InetAddress.getByName("127.0.0.1")
    private val roomSecret = "test-room-secret"
    private val roomSalt = "test-room-ssid"

    private fun freeUdpPort(): Int {
        DatagramSocket(0, loopback).use { return it.localPort }
    }

    private fun waitFor(latch: CountDownLatch, timeoutMs: Long = 2_500): Boolean =
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)

    @Test
    fun handshakePttAudioFecChatAndByeWorkOverLoopback() {
        val hostPort = freeUdpPort()
        val clientPort = freeUdpPort()

        val hostConnected = CountDownLatch(1)
        val clientConnected = CountDownLatch(1)
        val hostPttStart = CountDownLatch(1)
        val hostPttStop = CountDownLatch(1)
        val hostAudio = CountDownLatch(4)
        val hostFec = CountDownLatch(1)
        val hostChat = CountDownLatch(1)
        val hostPeerLeft = CountDownLatch(1)
        val receivedAudioLen = AtomicInteger(-1)
        val receivedChat = AtomicReference<String?>(null)
        val error = AtomicReference<String?>(null)

        val host = UdpIntercomTransport(
            isHost = true,
            network = null,
            initialPeerAddress = null,
            roomSecret = roomSecret,
            roomSalt = roomSalt,
            localPeerId = 1,
            localDisplayName = "Host",
            roomName = "TestRoom",
            pbkdf2Iterations = 1_000,
            localPort = hostPort,
            remotePort = clientPort,
            helloIntervalMs = 40,
            heartbeatIntervalMs = 60,
            disconnectTimeoutMs = 500,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { hostConnected.countDown() },
            onConnectionLost = {},
            onPeerLeft = { hostPeerLeft.countDown() },
            onPeerTalkingChanged = { _, talking ->
                if (talking) hostPttStart.countDown() else hostPttStop.countDown()
            },
            onAudioPacket = { _, _, _, _, len ->
                receivedAudioLen.set(len)
                hostAudio.countDown()
            },
            onAudioFecPacket = { _, _, count, _, _, len ->
                if (count == 4 && len == HocoPacket.PCM_BYTES_PER_FRAME) hostFec.countDown()
            },
            onFatalError = { error.set(it) },
            onChatMessage = { _, _, sender, text ->
                receivedChat.set("$sender:$text")
                hostChat.countDown()
            }
        )

        val client = UdpIntercomTransport(
            isHost = false,
            network = null,
            initialPeerAddress = loopback,
            roomSecret = roomSecret,
            roomSalt = roomSalt,
            localPeerId = 2,
            localDisplayName = "Partner",
            pbkdf2Iterations = 1_000,
            localPort = clientPort,
            remotePort = hostPort,
            helloIntervalMs = 40,
            heartbeatIntervalMs = 60,
            disconnectTimeoutMs = 500,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { clientConnected.countDown() },
            onConnectionLost = {},
            onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> },
            onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = { error.set(it) }
        )

        try {
            host.start()
            client.start()

            assertTrue("Host should connect (error=${error.get()})", waitFor(hostConnected))
            assertTrue("Client should connect", waitFor(clientConnected))

            client.sendPttState(true)
            assertTrue("Host should receive PTT_START", waitFor(hostPttStart))

            val pcm = ByteArray(HocoPacket.PCM_BYTES_PER_FRAME) { (it % 127).toByte() }
            repeat(4) { client.sendAudioFrame(pcm) }
            assertTrue("Host should receive 4 AUDIO frames", waitFor(hostAudio))
            assertTrue("Host should receive 1-for-4 AUDIO_FEC parity frame", waitFor(hostFec))
            assertEquals(HocoPacket.PCM_BYTES_PER_FRAME, receivedAudioLen.get())

            client.sendChatMessage(555L, "hello room")
            assertTrue("Host should receive encrypted CHAT", waitFor(hostChat))
            assertEquals("Partner:hello room", receivedChat.get())

            client.sendPttState(false)
            assertTrue("Host should receive PTT_STOP", waitFor(hostPttStop))

            client.stop()
            assertTrue("Host should receive BYE", waitFor(hostPeerLeft))
            assertEquals(null, error.get())
        } finally {
            client.stop()
            host.stop()
        }
    }

    @Test
    fun multiUserRelayForwardsAudioFecPttRosterAndChatBetweenThreePeers() {
        val hostPort = freeUdpPort()
        val clientAPort = freeUdpPort()
        val clientBPort = freeUdpPort()

        val clientARoster = AtomicReference<List<RoomParticipant>>(emptyList())
        val clientBRoster = AtomicReference<List<RoomParticipant>>(emptyList())
        val threeInRoom = CountDownLatch(2)
        val bGotAudioFromA = CountDownLatch(1)
        val bGotFecFromA = CountDownLatch(1)
        val bGotPttFromA = CountDownLatch(1)
        val bGotChatFromA = CountDownLatch(1)
        val hostGotChatFromA = CountDownLatch(1)
        val aStillConnectedRoster = CountDownLatch(1)
        val bChatText = AtomicReference<String?>(null)
        val bAudioOrigin = AtomicInteger(-1)
        val error = AtomicReference<String?>(null)

        val host = UdpIntercomTransport(
            isHost = true,
            network = null,
            initialPeerAddress = null,
            roomSecret = roomSecret,
            roomSalt = roomSalt,
            localPeerId = 1,
            localDisplayName = "Host",
            roomName = "Crew",
            pbkdf2Iterations = 1_000,
            localPort = hostPort,
            remotePort = clientAPort,
            helloIntervalMs = 40,
            heartbeatIntervalMs = 60,
            disconnectTimeoutMs = 600,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = {},
            onConnectionLost = {},
            onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> },
            onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = { error.set(it) },
            onChatMessage = { _, senderId, senderName, text ->
                if (senderId == 10 && senderName == "Alice" && text == "all good") {
                    hostGotChatFromA.countDown()
                }
            }
        )

        val clientA = UdpIntercomTransport(
            isHost = false,
            network = null,
            initialPeerAddress = loopback,
            roomSecret = roomSecret,
            roomSalt = roomSalt,
            localPeerId = 10,
            localDisplayName = "Alice",
            pbkdf2Iterations = 1_000,
            localPort = clientAPort,
            remotePort = hostPort,
            helloIntervalMs = 40,
            heartbeatIntervalMs = 60,
            disconnectTimeoutMs = 600,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = {},
            onConnectionLost = {},
            onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> },
            onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = { error.set(it) },
            onPeersChanged = { list ->
                clientARoster.set(list)
                if (list.size == 3) threeInRoom.countDown()
                if (list.size == 2 && list.any { it.name == "Alice" } && list.none { it.name == "Bob" } && bGotChatFromA.count == 0L) {
                    aStillConnectedRoster.countDown()
                }
            }
        )

        val clientB = UdpIntercomTransport(
            isHost = false,
            network = null,
            initialPeerAddress = loopback,
            roomSecret = roomSecret,
            roomSalt = roomSalt,
            localPeerId = 20,
            localDisplayName = "Bob",
            pbkdf2Iterations = 1_000,
            localPort = clientBPort,
            remotePort = hostPort,
            helloIntervalMs = 40,
            heartbeatIntervalMs = 60,
            disconnectTimeoutMs = 600,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = {},
            onConnectionLost = {},
            onPeerLeft = {},
            onPeerTalkingChanged = { peerId, talking ->
                if (peerId == 10 && talking) bGotPttFromA.countDown()
            },
            onAudioPacket = { peerId, _, _, _, _ ->
                bAudioOrigin.set(peerId)
                bGotAudioFromA.countDown()
            },
            onAudioFecPacket = { peerId, _, _, _, _, _ ->
                if (peerId == 10) bGotFecFromA.countDown()
            },
            onFatalError = { error.set(it) },
            onPeersChanged = { list ->
                clientBRoster.set(list)
                if (list.size == 3) threeInRoom.countDown()
            },
            onChatMessage = { _, senderId, senderName, text ->
                bChatText.set("$senderId:$senderName:$text")
                bGotChatFromA.countDown()
            }
        )

        try {
            host.start()
            clientA.start()
            clientB.start()

            assertTrue("Both clients should see 3 participants in room", waitFor(threeInRoom))

            clientA.sendPttState(true)
            assertTrue("Bob should see Alice PTT_START via host relay", waitFor(bGotPttFromA))

            val pcm = ByteArray(HocoPacket.PCM_BYTES_PER_FRAME) { (it and 0x7F).toByte() }
            repeat(4) { clientA.sendAudioFrame(pcm) }
            assertTrue("Bob should receive relayed audio from Alice", waitFor(bGotAudioFromA))
            assertEquals(10, bAudioOrigin.get())
            assertTrue("Bob should receive relayed FEC from Alice", waitFor(bGotFecFromA))

            clientA.sendChatMessage(999L, "all good")
            assertTrue("Host should receive Alice chat", waitFor(hostGotChatFromA))
            assertTrue("Bob should receive relayed Alice chat", waitFor(bGotChatFromA))
            assertEquals("10:Alice:all good", bChatText.get())

            clientB.stop()
            assertTrue("Alice should remain connected with updated 2-person roster", waitFor(aStillConnectedRoster))
            assertEquals(null, error.get())
        } finally {
            clientA.stop()
            clientB.stop()
            host.stop()
        }
    }

    @Test
    fun peerLockAndEncryptionRejectWrongKeyTamperedAndReplayedPackets() {
        val hostPort = freeUdpPort()
        val clientPort = freeUdpPort()

        val hostConnected = CountDownLatch(1)
        val pttEvents = AtomicInteger(0)
        val hostPeerLeft = CountDownLatch(1)

        val host = UdpIntercomTransport(
            isHost = true,
            network = null,
            initialPeerAddress = null,
            roomSecret = roomSecret,
            roomSalt = roomSalt,
            pbkdf2Iterations = 1_000,
            localPort = hostPort,
            remotePort = clientPort,
            helloIntervalMs = 40,
            heartbeatIntervalMs = 60,
            disconnectTimeoutMs = 500,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { hostConnected.countDown() },
            onConnectionLost = {},
            onPeerLeft = { hostPeerLeft.countDown() },
            onPeerTalkingChanged = { _, talking -> if (talking) pttEvents.incrementAndGet() },
            onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = {}
        )

        val goodCipher = SessionCipher(HocoCrypto.deriveRoomKey(roomSecret, roomSalt, iterations = 1_000))
        val badCipher = SessionCipher(HocoCrypto.deriveRoomKey("wrong-secret-xyz", roomSalt, iterations = 1_000))
        val scratch = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)
        val legitSalt = HocoCrypto.generateSessionSalt()
        val rogueSalt = HocoCrypto.generateSessionSalt()

        DatagramSocket(0, loopback).use { rogue ->
            DatagramSocket(clientPort, loopback).use { legitClient ->
                try {
                    host.start()
                    Thread.sleep(80)

                    val helloPay = HocoPacket.encodeHelloPayload("Bad", scratch)
                    val badHello = ByteArray(HocoPacket.MAX_PACKET_SIZE)
                    val badHelloLen = HocoPacket.encodeEncrypted(
                        badCipher, PacketType.HELLO, HocoPacket.DIRECTION_CLIENT_TO_HOST,
                        rogueSalt, 1L, senderId = 99, payload = scratch, payloadLength = helloPay, outBuffer = badHello
                    )
                    rogue.send(DatagramPacket(badHello, badHelloLen, loopback, hostPort))
                    assertFalse("Wrong-key HELLO must not connect", waitFor(hostConnected, 200))

                    val goodHelloPay = HocoPacket.encodeHelloPayload("Good", scratch)
                    val goodHello = ByteArray(HocoPacket.MAX_PACKET_SIZE)
                    val goodHelloLen = HocoPacket.encodeEncrypted(
                        goodCipher, PacketType.HELLO, HocoPacket.DIRECTION_CLIENT_TO_HOST,
                        legitSalt, 1L, senderId = 2, payload = scratch, payloadLength = goodHelloPay, outBuffer = goodHello
                    )
                    legitClient.send(DatagramPacket(goodHello, goodHelloLen, loopback, hostPort))
                    assertTrue("Valid HELLO should connect", waitFor(hostConnected))

                    val pttPay = HocoPacket.encodePeerIdPayload(2, scratch)
                    val pttBuf = ByteArray(HocoPacket.MAX_PACKET_SIZE)
                    val pttLen = HocoPacket.encodeEncrypted(
                        goodCipher, PacketType.PTT_START, HocoPacket.DIRECTION_CLIENT_TO_HOST,
                        legitSalt, 2L, senderId = 2, payload = scratch, payloadLength = pttPay, outBuffer = pttBuf
                    )
                    legitClient.send(DatagramPacket(pttBuf, pttLen, loopback, hostPort))
                    Thread.sleep(100)
                    assertEquals(1, pttEvents.get())

                    legitClient.send(DatagramPacket(pttBuf, pttLen, loopback, hostPort))
                    Thread.sleep(100)
                    assertEquals("Replayed PTT_START must be rejected", 1, pttEvents.get())

                    val byePay = HocoPacket.encodePeerIdPayload(2, scratch)
                    val byeBuf = ByteArray(HocoPacket.MAX_PACKET_SIZE)
                    val byeLen = HocoPacket.encodeEncrypted(
                        goodCipher, PacketType.BYE, HocoPacket.DIRECTION_CLIENT_TO_HOST,
                        legitSalt, 3L, senderId = 2, payload = scratch, payloadLength = byePay, outBuffer = byeBuf
                    )
                    byeBuf[byeLen - 1] = (byeBuf[byeLen - 1].toInt() xor 0xFF).toByte()
                    legitClient.send(DatagramPacket(byeBuf, byeLen, loopback, hostPort))
                    assertFalse("Tampered BYE must not disconnect", waitFor(hostPeerLeft, 150))
                } finally {
                    host.stop()
                }
            }
        }
    }

    @Test
    fun disconnectTimeoutFiresWhenPeerStopsHeartbeating() {
        val hostPort = freeUdpPort()
        val rawClient = DatagramSocket(0, loopback)
        val cipher = SessionCipher(HocoCrypto.deriveRoomKey(roomSecret, roomSalt, iterations = 1_000))
        val scratch = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)

        val hostConnected = CountDownLatch(1)
        val hostLost = CountDownLatch(1)

        val host = UdpIntercomTransport(
            isHost = true,
            network = null,
            initialPeerAddress = null,
            roomSecret = roomSecret,
            roomSalt = roomSalt,
            pbkdf2Iterations = 1_000,
            localPort = hostPort,
            remotePort = rawClient.localPort,
            helloIntervalMs = 30,
            heartbeatIntervalMs = 50,
            disconnectTimeoutMs = 180,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { hostConnected.countDown() },
            onConnectionLost = { hostLost.countDown() },
            onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> },
            onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = {}
        )

        try {
            host.start()
            Thread.sleep(80)
            val pay = HocoPacket.encodeHelloPayload("Ghost", scratch)
            val buf = ByteArray(HocoPacket.MAX_PACKET_SIZE)
            val len = HocoPacket.encodeEncrypted(
                cipher, PacketType.HELLO, HocoPacket.DIRECTION_CLIENT_TO_HOST,
                HocoCrypto.generateSessionSalt(), 1L, senderId = 5, payload = scratch, payloadLength = pay, outBuffer = buf
            )
            rawClient.send(DatagramPacket(buf, len, loopback, hostPort))

            assertTrue("Host should connect on valid HELLO", waitFor(hostConnected))
            assertTrue("Host should fire onConnectionLost after timeout", waitFor(hostLost, 1_500))
        } finally {
            rawClient.close()
            host.stop()
        }
    }

    @Test
    fun rapidRestartOnSamePortSucceedsWithoutBindError() {
        val hostPort = freeUdpPort()
        val clientPort = freeUdpPort()
        val host2Connected = CountDownLatch(1)
        val clientConnected = CountDownLatch(1)
        val error = AtomicReference<String?>(null)

        val host1 = UdpIntercomTransport(
            isHost = true, network = null, initialPeerAddress = null,
            roomSecret = roomSecret, roomSalt = roomSalt, pbkdf2Iterations = 1_000,
            localPort = hostPort, remotePort = clientPort,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = {}, onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> }, onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = { error.set("host1: $it") }
        )
        host1.start()
        host1.stop()

        val host2 = UdpIntercomTransport(
            isHost = true, network = null, initialPeerAddress = null,
            roomSecret = roomSecret, roomSalt = roomSalt, pbkdf2Iterations = 1_000,
            previousTransport = host1, localPort = hostPort, remotePort = clientPort,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 400,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { host2Connected.countDown() }, onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> }, onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = { error.set("host2: $it") }
        )
        val client = UdpIntercomTransport(
            isHost = false, network = null, initialPeerAddress = loopback,
            roomSecret = roomSecret, roomSalt = roomSalt, pbkdf2Iterations = 1_000,
            localPort = clientPort, remotePort = hostPort,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 400,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { clientConnected.countDown() }, onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> }, onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = { error.set("client: $it") }
        )

        try {
            host2.start()
            client.start()
            assertTrue("Restarted host should connect (error=${error.get()})", waitFor(host2Connected))
            assertTrue("Client should connect to restarted host", waitFor(clientConnected))
            assertEquals(null, error.get())
        } finally {
            client.stop()
            host2.stop()
        }
    }

    @Test
    fun clientCanLeaveAndRejoinSameHostWhileOldSaltReplayIsBlocked() {
        val hostPort = freeUdpPort()
        val client1Port = freeUdpPort()
        val client2Port = freeUdpPort()

        val firstConnect = CountDownLatch(1)
        val firstLeft = CountDownLatch(1)
        val secondConnect = CountDownLatch(1)
        val client2Connected = CountDownLatch(1)
        val audioReceived = CountDownLatch(1)
        val connectedCount = AtomicInteger(0)

        val host = UdpIntercomTransport(
            isHost = true, network = null, initialPeerAddress = null,
            roomSecret = roomSecret, roomSalt = roomSalt, pbkdf2Iterations = 1_000,
            localPort = hostPort, remotePort = client1Port,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 500,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { if (connectedCount.incrementAndGet() == 1) firstConnect.countDown() else secondConnect.countDown() },
            onConnectionLost = {}, onPeerLeft = { firstLeft.countDown() },
            onPeerTalkingChanged = { _, _ -> }, onAudioPacket = { _, _, _, _, _ -> audioReceived.countDown() },
            onFatalError = {}
        )

        val cipher = SessionCipher(HocoCrypto.deriveRoomKey(roomSecret, roomSalt, iterations = 1_000))
        val scratch = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)
        val oldSalt = 0x0A0B0C
        val helloPay = HocoPacket.encodeHelloPayload("Old", scratch)
        val oldHello = ByteArray(HocoPacket.MAX_PACKET_SIZE)
        val oldHelloLen = HocoPacket.encodeEncrypted(
            cipher, PacketType.HELLO, HocoPacket.DIRECTION_CLIENT_TO_HOST,
            oldSalt, 1L, senderId = 7, payload = scratch, payloadLength = helloPay, outBuffer = oldHello
        )
        val byePay = HocoPacket.encodePeerIdPayload(7, scratch)
        val oldBye = ByteArray(HocoPacket.MAX_PACKET_SIZE)
        val oldByeLen = HocoPacket.encodeEncrypted(
            cipher, PacketType.BYE, HocoPacket.DIRECTION_CLIENT_TO_HOST,
            oldSalt, 2L, senderId = 7, payload = scratch, payloadLength = byePay, outBuffer = oldBye
        )

        val client2 = UdpIntercomTransport(
            isHost = false, network = null, initialPeerAddress = loopback,
            roomSecret = roomSecret, roomSalt = roomSalt, pbkdf2Iterations = 1_000,
            localPort = client2Port, remotePort = hostPort,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 500,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { client2Connected.countDown() }, onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> }, onAudioPacket = { _, _, _, _, _ -> }, onFatalError = {}
        )

        try {
            host.start()
            Thread.sleep(80)

            DatagramSocket(client1Port, loopback).use { c1 ->
                c1.send(DatagramPacket(oldHello, oldHelloLen, loopback, hostPort))
                assertTrue("First session should connect", waitFor(firstConnect))
                c1.send(DatagramPacket(oldBye, oldByeLen, loopback, hostPort))
                assertTrue("Host should observe BYE", waitFor(firstLeft))

                c1.send(DatagramPacket(oldHello, oldHelloLen, loopback, hostPort))
                assertFalse("Retired salt replay must not reconnect", waitFor(secondConnect, 200))
            }

            client2.start()
            assertTrue("Fresh client should rejoin same host", waitFor(secondConnect))
            assertTrue("Client 2 should receive HELLO_ACK", waitFor(client2Connected))
            client2.sendAudioFrame(ByteArray(HocoPacket.PCM_BYTES_PER_FRAME))
            assertTrue("Audio from rejoined client should arrive", waitFor(audioReceived))
        } finally {
            client2.stop()
            host.stop()
        }
    }

    @Test
    fun hostAcceptsAlternateRoomCodeAndPrimaryRejoin() {
        val hostPort = freeUdpPort()
        val codeClientPort = freeUdpPort()
        val primaryClientPort = freeUdpPort()
        val altCode = "482915"
        val altSalt = "manual-room"

        val firstConnect = CountDownLatch(1)
        val firstLeft = CountDownLatch(1)
        val secondConnect = CountDownLatch(1)
        val codeClientConnected = CountDownLatch(1)
        val primaryClientConnected = CountDownLatch(1)
        val pttStart = CountDownLatch(1)
        val audioReceived = CountDownLatch(2)
        val connectedCount = AtomicInteger(0)
        val error = AtomicReference<String?>(null)

        val host = UdpIntercomTransport(
            isHost = true, network = null, initialPeerAddress = null,
            roomSecret = roomSecret, roomSalt = roomSalt,
            alternateRoomSecret = altCode, alternateRoomSalt = altSalt,
            pbkdf2Iterations = 1_000, localPort = hostPort, remotePort = codeClientPort,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 500,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { if (connectedCount.incrementAndGet() == 1) firstConnect.countDown() else secondConnect.countDown() },
            onConnectionLost = {}, onPeerLeft = { firstLeft.countDown() },
            onPeerTalkingChanged = { _, talking -> if (talking) pttStart.countDown() },
            onAudioPacket = { _, _, _, _, _ -> audioReceived.countDown() },
            onFatalError = { error.set(it) }
        )

        val codeClient = UdpIntercomTransport(
            isHost = false, network = null, initialPeerAddress = loopback,
            roomSecret = altCode, roomSalt = altSalt, pbkdf2Iterations = 1_000,
            localPort = codeClientPort, remotePort = hostPort,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 500,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { codeClientConnected.countDown() }, onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> }, onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = { error.set(it) }
        )

        val primaryClient = UdpIntercomTransport(
            isHost = false, network = null, initialPeerAddress = loopback,
            roomSecret = roomSecret, roomSalt = roomSalt, pbkdf2Iterations = 1_000,
            localPort = primaryClientPort, remotePort = hostPort,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 500,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { primaryClientConnected.countDown() }, onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> }, onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = { error.set(it) }
        )

        try {
            host.start()
            codeClient.start()

            assertTrue("Host should accept alternate room code (error=${error.get()})", waitFor(firstConnect))
            assertTrue("Code client should receive HELLO_ACK", waitFor(codeClientConnected))

            codeClient.sendPttState(true)
            assertTrue("Host should receive PTT_START over room code", waitFor(pttStart))

            codeClient.sendAudioFrame(ByteArray(HocoPacket.PCM_BYTES_PER_FRAME))
            codeClient.stop()
            assertTrue("Host should observe BYE from code client", waitFor(firstLeft))

            primaryClient.start()
            assertTrue("Host should accept primary key on rejoin", waitFor(secondConnect))
            assertTrue("Primary client should receive HELLO_ACK", waitFor(primaryClientConnected))
            primaryClient.sendAudioFrame(ByteArray(HocoPacket.PCM_BYTES_PER_FRAME))
            assertTrue("Host should receive audio from both sessions", waitFor(audioReceived))
            assertEquals(null, error.get())
        } finally {
            codeClient.stop()
            primaryClient.stop()
            host.stop()
        }
    }

    @Test
    fun clientTimesOutHandshakeWhenPeerNeverReplies() {
        val unusedHostPort = freeUdpPort()
        val clientPort = freeUdpPort()
        val timedOut = CountDownLatch(1)
        val connected = CountDownLatch(1)

        val client = UdpIntercomTransport(
            isHost = false, network = null, initialPeerAddress = loopback,
            roomSecret = roomSecret, roomSalt = roomSalt, pbkdf2Iterations = 1_000,
            localPort = clientPort, remotePort = unusedHostPort,
            helloIntervalMs = 30, heartbeatIntervalMs = 50, disconnectTimeoutMs = 400,
            handshakeTimeoutMs = 150, clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { connected.countDown() }, onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> }, onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = {}, onHandshakeTimeout = { timedOut.countDown() }
        )

        try {
            client.start()
            assertTrue("Client should fire onHandshakeTimeout when host never replies", waitFor(timedOut, 1_500))
            assertFalse("Client should not report connected", waitFor(connected, 50))
        } finally {
            client.stop()
            client.awaitSocketClosed(1_000)
        }
    }

    @Test
    fun rogueEndpointWithValidKeyCannotPoisonClientReplayWindowWhileConnected() {
        val hostPort = freeUdpPort()
        val clientPort = freeUdpPort()
        val clientConnected = CountDownLatch(1)
        val pttFromHost = CountDownLatch(1)

        val client = UdpIntercomTransport(
            isHost = false, network = null, initialPeerAddress = loopback,
            roomSecret = roomSecret, roomSalt = roomSalt, pbkdf2Iterations = 1_000,
            localPort = clientPort, remotePort = hostPort,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 600,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { clientConnected.countDown() }, onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, talking -> if (talking) pttFromHost.countDown() },
            onAudioPacket = { _, _, _, _, _ -> }, onFatalError = {}
        )

        val cipher = SessionCipher(HocoCrypto.deriveRoomKey(roomSecret, roomSalt, iterations = 1_000))
        val scratch = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)
        val hostSalt = HocoCrypto.generateSessionSalt()

        DatagramSocket(0, loopback).use { rogue ->
            DatagramSocket(hostPort, loopback).use { legitHost ->
                try {
                    client.start()
                    Thread.sleep(80)

                    val ackPay = HocoPacket.encodeHelloAckPayload(1, "Room", "Host", scratch)
                    val ackBuf = ByteArray(HocoPacket.MAX_PACKET_SIZE)
                    val ackLen = HocoPacket.encodeEncrypted(
                        cipher, PacketType.HELLO_ACK, HocoPacket.DIRECTION_HOST_TO_CLIENT,
                        hostSalt, 1L, senderId = 1, payload = scratch, payloadLength = ackPay, outBuffer = ackBuf
                    )
                    legitHost.send(DatagramPacket(ackBuf, ackLen, loopback, clientPort))
                    assertTrue("Client should connect to legit host", waitFor(clientConnected))

                    // Rogue on different port with SAME key & hostSalt sends high counter 1000.
                    val rogueBuf = ByteArray(HocoPacket.MAX_PACKET_SIZE)
                    val rogueLen = HocoPacket.encodeEncrypted(
                        cipher, PacketType.HEARTBEAT, HocoPacket.DIRECTION_HOST_TO_CLIENT,
                        hostSalt, 1000L, senderId = 1, payload = null, payloadLength = 0, outBuffer = rogueBuf
                    )
                    rogue.send(DatagramPacket(rogueBuf, rogueLen, loopback, clientPort))
                    Thread.sleep(80)

                    // Legit host counter 2 must STILL pass.
                    val pttPay = HocoPacket.encodePeerIdPayload(1, scratch)
                    val pttBuf = ByteArray(HocoPacket.MAX_PACKET_SIZE)
                    val pttLen = HocoPacket.encodeEncrypted(
                        cipher, PacketType.PTT_START, HocoPacket.DIRECTION_HOST_TO_CLIENT,
                        hostSalt, 2L, senderId = 1, payload = scratch, payloadLength = pttPay, outBuffer = pttBuf
                    )
                    legitHost.send(DatagramPacket(pttBuf, pttLen, loopback, clientPort))
                    assertTrue("Legit host counter 2 must not be poisoned by rogue", waitFor(pttFromHost))
                } finally {
                    client.stop()
                }
            }
        }
    }

    @Test
    fun clientAutoReconnectsAfterDisconnectTimeoutByRotatingSalt() {
        val hostPort = freeUdpPort()
        val clientPort = freeUdpPort()
        val proxyPort = freeUdpPort()

        val firstConnect = CountDownLatch(2)
        val hostLost = CountDownLatch(1)
        val clientLost = CountDownLatch(1)
        val secondHostConnect = CountDownLatch(1)
        val secondClientConnect = CountDownLatch(1)
        val hostConnectCount = AtomicInteger(0)
        val clientConnectCount = AtomicInteger(0)
        val forwardEnabled = java.util.concurrent.atomic.AtomicBoolean(true)
        val proxyRunning = java.util.concurrent.atomic.AtomicBoolean(true)

        // Minimal loopback UDP relay we can pause to simulate a range outage past disconnectTimeoutMs.
        val proxySocket = DatagramSocket(proxyPort, loopback).apply { soTimeout = 30 }
        val proxyThread = Thread {
            val buf = ByteArray(HocoPacket.MAX_PACKET_SIZE)
            val pkt = DatagramPacket(buf, buf.size)
            while (proxyRunning.get()) {
                try {
                    pkt.length = buf.size
                    proxySocket.receive(pkt)
                    if (!forwardEnabled.get()) continue
                    val targetPort = if (pkt.port == clientPort) hostPort else clientPort
                    proxySocket.send(DatagramPacket(pkt.data, pkt.length, loopback, targetPort))
                } catch (_: Throwable) {
                }
            }
        }.apply { isDaemon = true; start() }

        val host = UdpIntercomTransport(
            isHost = true, network = null, initialPeerAddress = null,
            roomSecret = roomSecret, roomSalt = roomSalt, pbkdf2Iterations = 1_000,
            localPort = hostPort, remotePort = proxyPort,
            helloIntervalMs = 35, heartbeatIntervalMs = 50, disconnectTimeoutMs = 200,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = {
                if (hostConnectCount.incrementAndGet() == 1) firstConnect.countDown()
                else secondHostConnect.countDown()
            },
            onConnectionLost = { hostLost.countDown() },
            onPeerLeft = {}, onPeerTalkingChanged = { _, _ -> },
            onAudioPacket = { _, _, _, _, _ -> }, onFatalError = {}
        )

        val client = UdpIntercomTransport(
            isHost = false, network = null, initialPeerAddress = loopback,
            roomSecret = roomSecret, roomSalt = roomSalt, pbkdf2Iterations = 1_000,
            localPort = clientPort, remotePort = proxyPort,
            helloIntervalMs = 35, heartbeatIntervalMs = 50, disconnectTimeoutMs = 200,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = {
                if (clientConnectCount.incrementAndGet() == 1) firstConnect.countDown()
                else secondClientConnect.countDown()
            },
            onConnectionLost = { clientLost.countDown() },
            onPeerLeft = {}, onPeerTalkingChanged = { _, _ -> },
            onAudioPacket = { _, _, _, _, _ -> }, onFatalError = {}
        )

        try {
            host.start()
            client.start()
            assertTrue("Initial connection should succeed", waitFor(firstConnect))

            // Cut link past disconnectTimeoutMs so both sides time out.
            forwardEnabled.set(false)
            assertTrue("Host should detect timeout", waitFor(hostLost, 2_000))
            assertTrue("Client should detect timeout", waitFor(clientLost, 2_000))

            // Restore link: client must rotate its salt and automatically reconnect to the same host.
            forwardEnabled.set(true)
            assertTrue("Host should accept auto-reconnected client", waitFor(secondHostConnect, 2_500))
            assertTrue("Client should automatically reconnect", waitFor(secondClientConnect, 2_500))
        } finally {
            proxyRunning.set(false)
            proxySocket.close()
            client.stop()
            host.stop()
            proxyThread.join(300)
        }
    }

    @Test
    fun chatDeliveryFailedFiresWhenHostDropsChatAcks() {
        val hostPort = freeUdpPort()
        val clientPort = freeUdpPort()
        val clientConnected = CountDownLatch(1)
        val deliveryFailed = CountDownLatch(1)
        val failedMsgId = AtomicReference<Long?>(null)

        val client = UdpIntercomTransport(
            isHost = false, network = null, initialPeerAddress = loopback,
            roomSecret = roomSecret, roomSalt = roomSalt, pbkdf2Iterations = 1_000,
            localPort = clientPort, remotePort = hostPort,
            helloIntervalMs = 30, heartbeatIntervalMs = 50, disconnectTimeoutMs = 600,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { clientConnected.countDown() },
            onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> }, onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = {},
            onChatDeliveryFailed = { id ->
                failedMsgId.set(id)
                deliveryFailed.countDown()
            }
        )

        val cipher = SessionCipher(HocoCrypto.deriveRoomKey(roomSecret, roomSalt, iterations = 1_000))
        val scratch = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)
        val hostSalt = HocoCrypto.generateSessionSalt()

        DatagramSocket(hostPort, loopback).use { fakeHost ->
            try {
                client.start()
                Thread.sleep(80)
                val ackPay = HocoPacket.encodeHelloAckPayload(1, "Room", "Host", scratch)
                val ackBuf = ByteArray(HocoPacket.MAX_PACKET_SIZE)
                val ackLen = HocoPacket.encodeEncrypted(
                    cipher, PacketType.HELLO_ACK, HocoPacket.DIRECTION_HOST_TO_CLIENT,
                    hostSalt, 1L, senderId = 1, payload = scratch, payloadLength = ackPay, outBuffer = ackBuf
                )
                fakeHost.send(DatagramPacket(ackBuf, ackLen, loopback, clientPort))
                assertTrue("Client should connect", waitFor(clientConnected))

                // Send chat; fakeHost never replies with CHAT_ACK and eventually times out.
                client.sendChatMessage(4242L, "hello?")
                assertTrue("Client should report chat delivery failure", waitFor(deliveryFailed, 3_000))
                assertEquals(4242L, failedMsgId.get())
            } finally {
                client.stop()
            }
        }
    }

    @Test
    fun privateRoomBlocksUnapprovedMediaAndAdmitsOnHostApproval() {
        val hostPort = freeUdpPort()
        val clientPort = freeUdpPort()

        val pendingSeen = CountDownLatch(1)
        val pendingCleared = CountDownLatch(1)
        val pendingRef = AtomicReference<PendingJoinRequest?>(null)
        val clientAwaiting = CountDownLatch(1)
        val hostConnected = CountDownLatch(1)
        val clientConnected = CountDownLatch(1)
        val unapprovedAudioCount = AtomicInteger(0)
        val hostAudioAfterApprove = CountDownLatch(1)
        val hostChatAfterApprove = CountDownLatch(1)
        val unapprovedChatCount = AtomicInteger(0)
        val approvedFlag = java.util.concurrent.atomic.AtomicBoolean(false)

        val host = UdpIntercomTransport(
            isHost = true, network = null, initialPeerAddress = null,
            roomSecret = roomSecret, roomSalt = roomSalt,
            localPeerId = 1, localDisplayName = "Host", roomName = "PrivateRoom",
            pbkdf2Iterations = 1_000,
            localPort = hostPort, remotePort = clientPort,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 1_000,
            requireJoinApproval = true,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { hostConnected.countDown() },
            onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> },
            onAudioPacket = { _, _, _, _, _ ->
                if (approvedFlag.get()) hostAudioAfterApprove.countDown() else unapprovedAudioCount.incrementAndGet()
            },
            onChatMessage = { _, _, _, _ ->
                if (approvedFlag.get()) hostChatAfterApprove.countDown() else unapprovedChatCount.incrementAndGet()
            },
            onFatalError = {},
            onPendingJoinRequestsChanged = { list ->
                val first = list.firstOrNull()
                if (first != null) {
                    pendingRef.set(first)
                    pendingSeen.countDown()
                } else if (pendingRef.get() != null) {
                    pendingCleared.countDown()
                }
            }
        )

        val client = UdpIntercomTransport(
            isHost = false, network = null, initialPeerAddress = loopback,
            roomSecret = roomSecret, roomSalt = roomSalt,
            localPeerId = 77, localDisplayName = "Maya",
            pbkdf2Iterations = 1_000,
            localPort = clientPort, remotePort = hostPort,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 1_000,
            approvalTimeoutMs = 5_000,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { clientConnected.countDown() },
            onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> },
            onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = {},
            onAwaitingApproval = { clientAwaiting.countDown() }
        )

        try {
            host.start()
            client.start()

            assertTrue("Host should see pending join request", waitFor(pendingSeen))
            assertTrue("Client should enter awaiting approval", waitFor(clientAwaiting))
            assertEquals("Maya", pendingRef.get()?.displayName)
            assertEquals(1L, hostConnected.count)
            assertEquals(1L, clientConnected.count)

            // Attempt injecting audio & chat directly while unapproved using the room key.
            val rawCipher = SessionCipher(HocoCrypto.deriveRoomKey(roomSecret, roomSalt, iterations = 1_000))
            val scratch = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)
            val pktBuf = ByteArray(HocoPacket.MAX_PACKET_SIZE)
            val pcm = ByteArray(HocoPacket.PCM_BYTES_PER_FRAME) { 7 }
            val injectedSalt = HocoCrypto.generateSessionSalt()
            DatagramSocket(0, loopback).use { rogue ->
                val aLen = HocoPacket.encodeAudioPayload(77, 1, pcm, 0, pcm.size, scratch)
                val encA = HocoPacket.encodeEncrypted(
                    rawCipher, PacketType.AUDIO, HocoPacket.DIRECTION_CLIENT_TO_HOST,
                    injectedSalt, 1L, senderId = 77, payload = scratch, payloadLength = aLen, outBuffer = pktBuf
                )
                rogue.send(DatagramPacket(pktBuf, encA, loopback, hostPort))

                val cLen = HocoPacket.encodeChatPayload(999L, 77, "Maya", "sneaky", scratch)
                val encC = HocoPacket.encodeEncrypted(
                    rawCipher, PacketType.CHAT, HocoPacket.DIRECTION_CLIENT_TO_HOST,
                    injectedSalt, 2L, senderId = 77, payload = scratch, payloadLength = cLen, outBuffer = pktBuf
                )
                rogue.send(DatagramPacket(pktBuf, encC, loopback, hostPort))
            }
            Thread.sleep(150)
            assertEquals("Unapproved audio must be dropped", 0, unapprovedAudioCount.get())
            assertEquals("Unapproved chat must be dropped", 0, unapprovedChatCount.get())

            // Approve client and verify audio + chat flow normally.
            approvedFlag.set(true)
            host.approveJoinRequest(pendingRef.get()!!.endpointKey)
            assertTrue("Pending list should clear after approval", waitFor(pendingCleared))
            assertTrue("Host should connect after approval", waitFor(hostConnected))
            assertTrue("Client should connect after approval", waitFor(clientConnected))

            client.sendAudioFrame(pcm)
            client.sendChatMessage(1001L, "hi host")
            assertTrue("Approved audio should arrive", waitFor(hostAudioAfterApprove))
            assertTrue("Approved chat should arrive", waitFor(hostChatAfterApprove))
        } finally {
            client.stop()
            host.stop()
        }
    }

    @Test
    fun privateRoomDeclineNotifiesClientAndClearsPendingList() {
        val hostPort = freeUdpPort()
        val clientPort = freeUdpPort()

        val pendingSeen = CountDownLatch(1)
        val pendingCleared = CountDownLatch(1)
        val pendingRef = AtomicReference<PendingJoinRequest?>(null)
        val clientAwaiting = CountDownLatch(1)
        val clientDeclined = CountDownLatch(1)
        val clientConnected = CountDownLatch(1)

        val host = UdpIntercomTransport(
            isHost = true, network = null, initialPeerAddress = null,
            roomSecret = roomSecret, roomSalt = roomSalt,
            localPeerId = 1, localDisplayName = "Host", roomName = "PrivateRoom",
            pbkdf2Iterations = 1_000,
            localPort = hostPort, remotePort = clientPort,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 1_000,
            requireJoinApproval = true,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = {}, onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> }, onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = {},
            onPendingJoinRequestsChanged = { list ->
                val first = list.firstOrNull()
                if (first != null) {
                    pendingRef.set(first)
                    pendingSeen.countDown()
                } else if (pendingRef.get() != null) {
                    pendingCleared.countDown()
                }
            }
        )

        val client = UdpIntercomTransport(
            isHost = false, network = null, initialPeerAddress = loopback,
            roomSecret = roomSecret, roomSalt = roomSalt,
            localPeerId = 88, localDisplayName = "Stranger",
            pbkdf2Iterations = 1_000,
            localPort = clientPort, remotePort = hostPort,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 1_000,
            approvalTimeoutMs = 5_000,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = { clientConnected.countDown() },
            onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> }, onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = {},
            onAwaitingApproval = { clientAwaiting.countDown() },
            onJoinDeclined = { clientDeclined.countDown() }
        )

        try {
            host.start()
            client.start()

            assertTrue("Host should see pending request", waitFor(pendingSeen))
            assertTrue("Client should await approval", waitFor(clientAwaiting))

            host.declineJoinRequest(pendingRef.get()!!.endpointKey)
            assertTrue("Pending list should clear after decline", waitFor(pendingCleared))
            assertTrue("Client should receive decline", waitFor(clientDeclined))
            assertEquals("Declined client must not connect", 1L, clientConnected.count)
        } finally {
            client.stop()
            host.stop()
        }
    }

    @Test
    fun hostStopNotifiesPendingJoinerImmediately() {
        val hostPort = freeUdpPort()
        val clientPort = freeUdpPort()

        val pendingSeen = CountDownLatch(1)
        val clientAwaiting = CountDownLatch(1)
        val clientLeft = CountDownLatch(1)

        val host = UdpIntercomTransport(
            isHost = true, network = null, initialPeerAddress = null,
            roomSecret = roomSecret, roomSalt = roomSalt,
            localPeerId = 1, localDisplayName = "Host", roomName = "PrivateRoom",
            pbkdf2Iterations = 1_000,
            localPort = hostPort, remotePort = clientPort,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 1_500,
            requireJoinApproval = true,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = {}, onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> }, onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = {},
            onPendingJoinRequestsChanged = { list ->
                if (list.isNotEmpty()) pendingSeen.countDown()
            }
        )

        val client = UdpIntercomTransport(
            isHost = false, network = null, initialPeerAddress = loopback,
            roomSecret = roomSecret, roomSalt = roomSalt,
            localPeerId = 91, localDisplayName = "WaitingUser",
            pbkdf2Iterations = 1_000,
            localPort = clientPort, remotePort = hostPort,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 1_500,
            approvalTimeoutMs = 10_000,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = {}, onConnectionLost = {},
            onPeerLeft = { clientLeft.countDown() },
            onPeerTalkingChanged = { _, _ -> }, onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = {},
            onAwaitingApproval = { clientAwaiting.countDown() }
        )

        try {
            host.start()
            client.start()
            assertTrue("Host should see pending request", waitFor(pendingSeen))
            assertTrue("Client should await approval", waitFor(clientAwaiting))

            host.stop()
            assertTrue("Pending joiner should be notified immediately on host stop", waitFor(clientLeft, 1_500))
        } finally {
            client.stop()
            host.stop()
        }
    }

    @Test
    fun approvalTimeoutFiresDedicatedCallbackNotHandshakeTimeout() {
        val hostPort = freeUdpPort()
        val clientPort = freeUdpPort()

        val clientAwaiting = CountDownLatch(1)
        val approvalTimeout = CountDownLatch(1)
        val handshakeTimeout = CountDownLatch(1)

        val host = UdpIntercomTransport(
            isHost = true, network = null, initialPeerAddress = null,
            roomSecret = roomSecret, roomSalt = roomSalt,
            localPeerId = 1, localDisplayName = "Host", roomName = "PrivateRoom",
            pbkdf2Iterations = 1_000,
            localPort = hostPort, remotePort = clientPort,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 1_500,
            requireJoinApproval = true,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = {}, onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> }, onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = {}
        )

        val client = UdpIntercomTransport(
            isHost = false, network = null, initialPeerAddress = loopback,
            roomSecret = roomSecret, roomSalt = roomSalt,
            localPeerId = 92, localDisplayName = "PatientUser",
            pbkdf2Iterations = 1_000,
            localPort = clientPort, remotePort = hostPort,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 1_500,
            handshakeTimeoutMs = 3_000,
            approvalTimeoutMs = 250,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = {}, onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> }, onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = {},
            onAwaitingApproval = { clientAwaiting.countDown() },
            onApprovalTimeout = { approvalTimeout.countDown() },
            onHandshakeTimeout = { handshakeTimeout.countDown() }
        )

        try {
            host.start()
            client.start()
            assertTrue("Client should enter awaiting approval", waitFor(clientAwaiting))
            assertTrue("onApprovalTimeout should fire", waitFor(approvalTimeout, 2_000))
            assertEquals("onHandshakeTimeout must not fire for approval timeout", 1L, handshakeTimeout.count)
        } finally {
            client.stop()
            host.stop()
        }
    }

    @Test
    fun declinedPeerRetryDuringGracePeriodGetsDeclinedAgain() {
        val hostPort = freeUdpPort()
        val clientPort = freeUdpPort()

        val pendingSeen = CountDownLatch(1)
        val pendingRef = AtomicReference<PendingJoinRequest?>(null)
        val pendingCountAfterDecline = AtomicInteger(0)
        val declinedAt = AtomicInteger(0)

        val host = UdpIntercomTransport(
            isHost = true, network = null, initialPeerAddress = null,
            roomSecret = roomSecret, roomSalt = roomSalt,
            localPeerId = 1, localDisplayName = "Host", roomName = "PrivateRoom",
            pbkdf2Iterations = 1_000,
            localPort = hostPort, remotePort = clientPort,
            helloIntervalMs = 40, heartbeatIntervalMs = 60, disconnectTimeoutMs = 1_500,
            requireJoinApproval = true,
            clockMs = { System.nanoTime() / 1_000_000L },
            onConnected = {}, onConnectionLost = {}, onPeerLeft = {},
            onPeerTalkingChanged = { _, _ -> }, onAudioPacket = { _, _, _, _, _ -> },
            onFatalError = {},
            onPendingJoinRequestsChanged = { list ->
                if (declinedAt.get() == 1 && list.isNotEmpty()) {
                    pendingCountAfterDecline.incrementAndGet()
                }
                val first = list.firstOrNull()
                if (first != null && declinedAt.get() == 0) {
                    pendingRef.set(first)
                    pendingSeen.countDown()
                }
            }
        )

        val cipher = SessionCipher(HocoCrypto.deriveRoomKey(roomSecret, roomSalt, iterations = 1_000))
        val scratch = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)
        val pktBuf = ByteArray(HocoPacket.MAX_PACKET_SIZE)
        val peerSalt = HocoCrypto.generateSessionSalt()
        val window = com.hoco.intercom.security.ReplayWindow()

        DatagramSocket(clientPort, loopback).use { rawClient ->
            rawClient.soTimeout = 1_500
            try {
                host.start()
                val helloLen = HocoPacket.encodeHelloPayload("RetryUser", scratch)
                var enc = HocoPacket.encodeEncrypted(
                    cipher, PacketType.HELLO, HocoPacket.DIRECTION_CLIENT_TO_HOST,
                    peerSalt, 1L, senderId = 99, payload = scratch, payloadLength = helloLen, outBuffer = pktBuf
                )
                // Retry HELLO while host's async start() derives the key and binds the UDP socket.
                var seq = 1L
                val deadline = System.currentTimeMillis() + 2_500L
                while (!pendingSeen.await(40, TimeUnit.MILLISECONDS) && System.currentTimeMillis() < deadline) {
                    rawClient.send(DatagramPacket(pktBuf, enc, loopback, hostPort))
                    seq++
                    enc = HocoPacket.encodeEncrypted(
                        cipher, PacketType.HELLO, HocoPacket.DIRECTION_CLIENT_TO_HOST,
                        peerSalt, seq, senderId = 99, payload = scratch, payloadLength = helloLen, outBuffer = pktBuf
                    )
                }
                assertTrue("Host should see pending request", pendingSeen.count == 0L)

                // Read JOIN_PENDING first (drain any extra pending replies from startup retries).
                val rx = DatagramPacket(ByteArray(HocoPacket.MAX_PACKET_SIZE), HocoPacket.MAX_PACKET_SIZE)
                rawClient.receive(rx)

                declinedAt.set(1)
                host.declineJoinRequest(pendingRef.get()!!.endpointKey)

                // Drain JOIN_PENDING leftovers and the 2 JOIN_DECLINED burst packets.
                val plain = ByteArray(HocoPacket.MAX_PLAINTEXT_SIZE)
                var gotDeclinedBurst = 0
                rawClient.soTimeout = 400
                repeat(8) {
                    try {
                        rawClient.receive(rx)
                        val dec = HocoPacket.decodeAndDecrypt(
                            cipher, HocoPacket.DIRECTION_HOST_TO_CLIENT, null, { false },
                            window, rx.data, rx.length, plain
                        )
                        if (dec?.type == PacketType.JOIN_DECLINED) gotDeclinedBurst++
                    } catch (_: java.net.SocketTimeoutException) {
                    }
                }
                assertTrue("Host should send JOIN_DECLINED burst", gotDeclinedBurst >= 1)

                // Now send a retry HELLO with the same salt & higher counter (simulates lost burst).
                seq++
                enc = HocoPacket.encodeEncrypted(
                    cipher, PacketType.HELLO, HocoPacket.DIRECTION_CLIENT_TO_HOST,
                    peerSalt, seq, senderId = 99, payload = scratch, payloadLength = helloLen, outBuffer = pktBuf
                )
                rawClient.send(DatagramPacket(pktBuf, enc, loopback, hostPort))

                rawClient.soTimeout = 1_500
                rawClient.receive(rx)
                val retryReply = HocoPacket.decodeAndDecrypt(
                    cipher, HocoPacket.DIRECTION_HOST_TO_CLIENT, null, { false },
                    window, rx.data, rx.length, plain
                )
                assertEquals("Host must re-send JOIN_DECLINED on retry", PacketType.JOIN_DECLINED, retryReply?.type)
                assertEquals("Retry must not re-add peer to pending list", 0, pendingCountAfterDecline.get())
            } finally {
                host.stop()
            }
        }
    }
}
