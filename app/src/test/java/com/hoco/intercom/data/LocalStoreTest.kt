package com.hoco.intercom.data

import com.hoco.intercom.model.ChatMessage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun savesReloadsEscapesDedupesAndClearsPerRoom() {
        val file = File(tempFolder.root, "messages.db")
        val store1 = LocalStore(storageFile = file, prefs = null, writeAsync = false)

        val msg1 = ChatMessage(
            id = 101L,
            roomKey = "Van|Crew\\1",
            senderId = 1,
            senderName = "Sam|Host",
            text = "Line1\nLine2|pipe\\slash\rEnd",
            timestampMs = 1_000L,
            isLocal = true
        )
        val msg2 = ChatMessage(
            id = 202L,
            roomKey = "OtherRoom",
            senderId = 2,
            senderName = "Alex",
            text = "Hi!",
            timestampMs = 2_000L,
            isLocal = false
        )

        assertTrue(store1.append(msg1))
        assertFalse("Duplicate id in same room must be ignored", store1.append(msg1))
        assertTrue(store1.append(msg2))

        val store2 = LocalStore(storageFile = file, prefs = null, writeAsync = false)
        val loaded = store2.loadAll()
        assertEquals(2, loaded.size)
        assertEquals(msg1, loaded[0])
        assertEquals(msg2, loaded[1])

        store2.clearRoom("Van|Crew\\1")
        val remaining = LocalStore(storageFile = file, prefs = null, writeAsync = false).loadAll()
        assertEquals(listOf(msg2), remaining)
    }

    @Test
    fun enforcesMaxSavedMessagesCap() {
        val file = File(tempFolder.root, "cap.db")
        val store = LocalStore(storageFile = file, prefs = null, writeAsync = false)
        val total = LocalStore.MAX_SAVED_MESSAGES + 25
        for (i in 1..total) {
            store.append(
                ChatMessage(
                    id = i.toLong(),
                    roomKey = "r",
                    senderId = 1,
                    senderName = "A",
                    text = "m$i",
                    timestampMs = i.toLong(),
                    isLocal = true
                )
            )
        }
        val reloaded = LocalStore(storageFile = file, prefs = null, writeAsync = false).loadAll()
        assertEquals(LocalStore.MAX_SAVED_MESSAGES, reloaded.size)
        assertEquals(26L, reloaded.first().id)
        assertEquals(total.toLong(), reloaded.last().id)
    }
}
