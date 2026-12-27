package com.hoco.intercom.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanRoomDiscoveryTest {

    @Test
    fun parseTxtAttributesExposesCodeOnlyForPublicRooms() {
        val publicAttrs = mapOf(
            LanRoomDiscovery.ATTR_ROOM_NAME to "van-crew".toByteArray(),
            LanRoomDiscovery.ATTR_HOST_NAME to "Alex".toByteArray(),
            LanRoomDiscovery.ATTR_IS_PUBLIC to "1".toByteArray(),
            LanRoomDiscovery.ATTR_PUBLIC_CODE to "k7m2p-9x4nq".toByteArray()
        )
        val pubRoom = LanRoomDiscovery.parseTxtAttributes("hoco-van-1234", "192.168.1.42", 48721, publicAttrs)
        assertNotNull(pubRoom)
        assertTrue(pubRoom!!.isPublic)
        assertEquals("van-crew", pubRoom.roomName)
        assertEquals("Alex", pubRoom.hostName)
        assertEquals("192.168.1.42", pubRoom.hostIp)
        assertEquals("k7m2p-9x4nq", pubRoom.publicRoomCode)

        // Even if a malicious/buggy TXT record includes "cd" on a Private room, it must be stripped.
        val privateAttrs = mapOf(
            LanRoomDiscovery.ATTR_ROOM_NAME to "family".toByteArray(),
            LanRoomDiscovery.ATTR_HOST_NAME to "Sam".toByteArray(),
            LanRoomDiscovery.ATTR_IS_PUBLIC to "0".toByteArray(),
            LanRoomDiscovery.ATTR_HOST_IP to "192.168.1.50".toByteArray(),
            LanRoomDiscovery.ATTR_PUBLIC_CODE to "should-hide".toByteArray()
        )
        val privRoom = LanRoomDiscovery.parseTxtAttributes("hoco-fam-5678", "", 48721, privateAttrs)
        assertNotNull(privRoom)
        assertFalse(privRoom!!.isPublic)
        assertEquals("192.168.1.50", privRoom.hostIp)
        assertEquals("", privRoom.publicRoomCode)
    }

    @Test
    fun parseTxtAttributesRejectsMissingRoomNameInvalidIpOrCodelessPublicRoom() {
        val noName = mapOf(
            LanRoomDiscovery.ATTR_HOST_NAME to "Alex".toByteArray(),
            LanRoomDiscovery.ATTR_IS_PUBLIC to "0".toByteArray()
        )
        assertNull(LanRoomDiscovery.parseTxtAttributes("svc", "192.168.1.10", 48721, noName))

        val badIp = mapOf(
            LanRoomDiscovery.ATTR_ROOM_NAME to "room".toByteArray(),
            LanRoomDiscovery.ATTR_IS_PUBLIC to "0".toByteArray(),
            LanRoomDiscovery.ATTR_HOST_IP to "999.1.2.3".toByteArray()
        )
        assertNull(LanRoomDiscovery.parseTxtAttributes("svc", "not-an-ip", 48721, badIp))

        val codelessPublic = mapOf(
            LanRoomDiscovery.ATTR_ROOM_NAME to "open".toByteArray(),
            LanRoomDiscovery.ATTR_IS_PUBLIC to "1".toByteArray()
        )
        assertNull(LanRoomDiscovery.parseTxtAttributes("svc", "192.168.1.10", 48721, codelessPublic))
    }

    @Test
    fun shouldAcceptResolvedServiceRejectsLostAndSelfServices() {
        val active = setOf("hoco-van-1111", "hoco-self-9999")
        assertTrue(LanRoomDiscovery.shouldAcceptResolvedService("hoco-van-1111", "hoco-self-9999", active))
        assertFalse(LanRoomDiscovery.shouldAcceptResolvedService("hoco-self-9999", "hoco-self-9999", active))
        assertFalse(LanRoomDiscovery.shouldAcceptResolvedService("hoco-gone-2222", "hoco-self-9999", active))
    }
}
