package com.hoco.intercom.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotConfigTest {

    @Test
    fun formatP2pNetworkNameAddsPrefixAndTrims() {
        assertEquals("DIRECT-hc-kitchen", HotspotController.formatP2pNetworkName("kitchen"))
        assertEquals("DIRECT-hc-kitchen", HotspotController.formatP2pNetworkName("  kitchen  "))
        assertEquals("DIRECT-ab-studio", HotspotController.formatP2pNetworkName("DIRECT-ab-studio"))
    }

    @Test
    fun formatP2pNetworkNameRejectsInvalidOrTooLong() {
        assertNull(HotspotController.formatP2pNetworkName(""))
        assertNull(HotspotController.formatP2pNetworkName("   "))
        assertNull(HotspotController.formatP2pNetworkName("bad\nname"))
        assertNull(HotspotController.formatP2pNetworkName("bad\rname"))
        assertNull(HotspotController.formatP2pNetworkName("bad\u0000name"))

        val exactMax = "a".repeat(HotspotController.MAX_CUSTOM_NAME_BYTES)
        assertEquals("DIRECT-hc-$exactMax", HotspotController.formatP2pNetworkName(exactMax))
        assertNull(HotspotController.formatP2pNetworkName("a".repeat(HotspotController.MAX_CUSTOM_NAME_BYTES + 1)))

        // Multi-byte UTF-8: 8 x 3-byte chars = 24 bytes > 22 bytes allowed after DIRECT-hc-.
        assertNull(HotspotController.formatP2pNetworkName("あ".repeat(8)))
        // 7 x 3-byte chars = 21 bytes <= 22 bytes allowed.
        assertEquals("DIRECT-hc-" + "あ".repeat(7), HotspotController.formatP2pNetworkName("あ".repeat(7)))

        // Pre-prefixed names also respect the 32-byte total SSID limit.
        val exactPrefixed = "DIRECT-ab-" + "x".repeat(22)
        assertEquals(exactPrefixed, HotspotController.formatP2pNetworkName(exactPrefixed))
        assertNull(HotspotController.formatP2pNetworkName(exactPrefixed + "x"))
    }

    @Test
    fun validatePassphraseChecksLengthAndAscii() {
        assertEquals("abcd1234", HotspotController.validatePassphrase("abcd1234"))
        assertEquals("abcd1234", HotspotController.validatePassphrase("  abcd1234  "))
        assertEquals("x".repeat(63), HotspotController.validatePassphrase("x".repeat(63)))

        assertNull(HotspotController.validatePassphrase("1234567"))
        assertNull(HotspotController.validatePassphrase("x".repeat(64)))
        assertNull(HotspotController.validatePassphrase("passwörd"))
        assertNull(HotspotController.validatePassphrase("pass\nword"))
    }

    @Test
    fun validateSsidChecksControlCharsAndUtf8ByteLimit() {
        assertEquals("MyHotspot", HotspotController.validateSsid("  MyHotspot  "))
        assertNull(HotspotController.validateSsid(""))
        assertNull(HotspotController.validateSsid("   "))
        assertNull(HotspotController.validateSsid("bad\nname"))
        assertNull(HotspotController.validateSsid("bad\rname"))
        assertNull(HotspotController.validateSsid("bad\u0000name"))
        assertEquals("a".repeat(32), HotspotController.validateSsid("a".repeat(32)))
        assertNull(HotspotController.validateSsid("a".repeat(33)))
        assertNull(HotspotController.validateSsid("あ".repeat(11))) // 33 UTF-8 bytes
    }

    @Test
    fun shouldAcceptP2pGroupFiltersStaleAndInvalidGroups() {
        assertFalse(HotspotController.shouldAcceptP2pGroup(false, true, "DIRECT-hc-room", "DIRECT-hc-room", "abcd1234"))
        assertFalse(HotspotController.shouldAcceptP2pGroup(true, false, "DIRECT-hc-room", "DIRECT-hc-room", "abcd1234"))
        assertFalse(HotspotController.shouldAcceptP2pGroup(true, true, "DIRECT-hc-old", "DIRECT-hc-room", "abcd1234"))
        assertFalse(HotspotController.shouldAcceptP2pGroup(true, true, "DIRECT-hc-room", "DIRECT-hc-room", ""))
        assertFalse(HotspotController.shouldAcceptP2pGroup(true, true, "DIRECT-hc-room", "DIRECT-hc-room", null))
        assertTrue(HotspotController.shouldAcceptP2pGroup(true, true, "DIRECT-hc-room", "DIRECT-hc-room", "abcd1234"))
    }

    @Test
    fun computeBroadcastAddressHandlesCommonPrefixes() {
        assertEquals(
            "192.168.1.255",
            HotspotController.computeBroadcastAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 42), 24)?.hostAddress
        )
        assertEquals(
            "10.0.255.255",
            HotspotController.computeBroadcastAddress(byteArrayOf(10, 0, 5, 9), 16)?.hostAddress
        )
        assertEquals(
            "172.16.15.255",
            HotspotController.computeBroadcastAddress(byteArrayOf(172.toByte(), 16, 4, 12), 20)?.hostAddress
        )
        assertEquals(
            "192.168.0.7",
            HotspotController.computeBroadcastAddress(byteArrayOf(192.toByte(), 168.toByte(), 0, 7), 32)?.hostAddress
        )
        assertNull(HotspotController.computeBroadcastAddress(byteArrayOf(1, 2, 3), 24))
        assertNull(HotspotController.computeBroadcastAddress(byteArrayOf(1, 2, 3, 4), 33))
    }
}
