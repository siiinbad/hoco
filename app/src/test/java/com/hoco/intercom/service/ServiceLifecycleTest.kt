package com.hoco.intercom.service

import com.hoco.intercom.model.ConnectionPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceLifecycleTest {

    @Test
    fun shouldStopOnStopActionOnlyWhenStopIsStillPending() {
        assertTrue(IntercomService.shouldStopOnStopAction(pendingStop = true))
        assertFalse(IntercomService.shouldStopOnStopAction(pendingStop = false))
    }

    @Test
    fun shouldHandleServiceDestroyIgnoresStaleSessionGen() {
        assertTrue(IntercomSessionController.shouldHandleServiceDestroy(destroyedGen = 5L, currentGen = 5L))
        assertTrue(IntercomSessionController.shouldHandleServiceDestroy(destroyedGen = 0L, currentGen = 5L))
        assertFalse(IntercomSessionController.shouldHandleServiceDestroy(destroyedGen = 4L, currentGen = 5L))
    }

    @Test
    fun canSendChatOnlyWhenConnected() {
        assertTrue(IntercomSessionController.canSendChat(ConnectionPhase.CONNECTED))
        assertFalse(IntercomSessionController.canSendChat(ConnectionPhase.IDLE))
        assertFalse(IntercomSessionController.canSendChat(ConnectionPhase.STARTING))
        assertFalse(IntercomSessionController.canSendChat(ConnectionPhase.WAITING_FOR_PEER))
        assertFalse(IntercomSessionController.canSendChat(ConnectionPhase.CONNECTING))
        assertFalse(IntercomSessionController.canSendChat(ConnectionPhase.DISCONNECTED))
        assertFalse(IntercomSessionController.canSendChat(ConnectionPhase.ERROR))
    }

    @Test
    fun parseIpv4LiteralValidatesOctets() {
        assertEquals("192.168.1.42", IntercomSessionController.parseIpv4Literal(" 192.168.1.42 ")?.hostAddress)
        assertNull(IntercomSessionController.parseIpv4Literal("192.168.1.256"))
        assertNull(IntercomSessionController.parseIpv4Literal("192.168.1"))
        assertNull(IntercomSessionController.parseIpv4Literal("not-an-ip"))
    }
}
