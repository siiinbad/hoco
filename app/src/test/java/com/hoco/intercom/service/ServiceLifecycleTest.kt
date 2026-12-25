package com.hoco.intercom.service

import org.junit.Assert.assertFalse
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
}
