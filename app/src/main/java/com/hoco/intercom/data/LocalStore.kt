package com.hoco.intercom.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.hoco.intercom.model.ChatMessage
import java.io.File
import java.util.concurrent.Executors

/**
 * Local-only persistence for chat messages and display name.
 * Uses an escaped line-delimited format so JVM unit tests run with zero dependencies or org.json stubs.
 */
class LocalStore(
    private val storageFile: File,
    private val prefs: SharedPreferences? = null,
    private val writeAsync: Boolean = true
) {
    constructor(context: Context) : this(
        storageFile = File(context.filesDir, MESSAGES_FILE_NAME),
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        writeAsync = true
    )

    private val lock = Any()
    private val ioExecutor = if (writeAsync) {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "hoco-store-io").apply { isDaemon = true }
        }
    } else {
        null
    }

    private var cachedMessages: MutableList<ChatMessage>? = null

    fun getDisplayName(): String {
        val saved = prefs?.getString(KEY_DISPLAY_NAME, null)?.trim()
        if (!saved.isNullOrEmpty()) return saved.take(MAX_DISPLAY_NAME_CHARS)
        val model = try {
            Build.MODEL?.trim().orEmpty()
        } catch (_: Throwable) {
            ""
        }
        return model.ifEmpty { "Phone" }.take(MAX_DISPLAY_NAME_CHARS)
    }

    fun setDisplayName(name: String) {
        val clean = name.trim().replace("\n", " ").replace("\r", " ").take(MAX_DISPLAY_NAME_CHARS)
        if (clean.isEmpty()) return
        prefs?.edit()?.putString(KEY_DISPLAY_NAME, clean)?.apply()
    }

    fun getVolumeKeyPttEnabled(): Boolean {
        return prefs?.getBoolean(KEY_VOLUME_KEY_PTT, false) ?: false
    }

    fun setVolumeKeyPttEnabled(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_VOLUME_KEY_PTT, enabled)?.apply()
    }

    fun loadAll(): List<ChatMessage> {
        synchronized(lock) {
            return ensureLoadedLocked().toList()
        }
    }

    fun groupedByRoom(): Map<String, List<ChatMessage>> {
        return loadAll()
            .groupBy { it.roomKey }
            .entries
            .sortedByDescending { entry -> entry.value.maxOfOrNull { it.timestampMs } ?: 0L }
            .associate { it.key to it.value }
    }

    fun loadGroupedAsync(onLoaded: (Map<String, List<ChatMessage>>) -> Unit) {
        val exec = ioExecutor
        if (exec != null) {
            exec.execute { onLoaded(groupedByRoom()) }
        } else {
            onLoaded(groupedByRoom())
        }
    }

    fun append(message: ChatMessage): Boolean {
        val snapshot: List<ChatMessage>
        synchronized(lock) {
            val list = ensureLoadedLocked()
            if (list.any { it.id == message.id && it.roomKey == message.roomKey }) {
                return false
            }
            list.add(message)
            while (list.size > MAX_SAVED_MESSAGES) {
                list.removeAt(0)
            }
            snapshot = list.toList()
        }
        persist(snapshot)
        return true
    }

    fun clearRoom(roomKey: String) {
        val snapshot: List<ChatMessage>
        synchronized(lock) {
            val list = ensureLoadedLocked()
            list.removeAll { it.roomKey == roomKey }
            snapshot = list.toList()
        }
        persist(snapshot)
    }

    private fun ensureLoadedLocked(): MutableList<ChatMessage> {
        cachedMessages?.let { return it }
        val loaded = ArrayList<ChatMessage>()
        if (storageFile.exists()) {
            try {
                storageFile.forEachLine(Charsets.UTF_8) { line ->
                    decodeLine(line)?.let { loaded.add(it) }
                }
            } catch (_: Throwable) {
                // Corrupt file: start clean rather than crashing startup.
            }
        }
        if (loaded.size > MAX_SAVED_MESSAGES) {
            val trimmed = loaded.takeLast(MAX_SAVED_MESSAGES).toMutableList()
            cachedMessages = trimmed
            return trimmed
        }
        cachedMessages = loaded
        return loaded
    }

    private fun persist(snapshot: List<ChatMessage>) {
        val writeTask = Runnable {
            try {
                storageFile.parentFile?.mkdirs()
                val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
                tmp.bufferedWriter(Charsets.UTF_8).use { writer ->
                    for (msg in snapshot) {
                        writer.write(encodeLine(msg))
                        writer.newLine()
                    }
                }
                if (!tmp.renameTo(storageFile)) {
                    tmp.copyTo(storageFile, overwrite = true)
                    tmp.delete()
                }
            } catch (_: Throwable) {
                // Best-effort local persistence.
            }
        }
        val exec = ioExecutor
        if (exec != null) {
            exec.execute(writeTask)
        } else {
            writeTask.run()
        }
    }

    companion object {
        const val MAX_SAVED_MESSAGES = 500
        const val MAX_DISPLAY_NAME_CHARS = 24
        private const val MESSAGES_FILE_NAME = "hoco_messages.db"
        private const val PREFS_NAME = "hoco_prefs"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_VOLUME_KEY_PTT = "volume_key_ptt"

        internal fun encodeLine(msg: ChatMessage): String {
            return buildString {
                append(msg.id).append('|')
                append(msg.timestampMs).append('|')
                append(msg.senderId).append('|')
                append(if (msg.isLocal) '1' else '0').append('|')
                append(escape(msg.roomKey)).append('|')
                append(escape(msg.senderName)).append('|')
                append(escape(msg.text))
            }
        }

        internal fun decodeLine(line: String): ChatMessage? {
            if (line.isBlank()) return null
            val parts = line.split('|')
            if (parts.size != 7) return null
            val id = parts[0].toLongOrNull() ?: return null
            val ts = parts[1].toLongOrNull() ?: return null
            val senderId = parts[2].toIntOrNull() ?: return null
            val isLocal = parts[3] == "1"
            val roomKey = unescape(parts[4])
            val senderName = unescape(parts[5])
            val text = unescape(parts[6])
            return ChatMessage(
                id = id,
                roomKey = roomKey,
                senderId = senderId,
                senderName = senderName,
                text = text,
                timestampMs = ts,
                isLocal = isLocal
            )
        }

        private fun escape(input: String): String {
            val sb = StringBuilder(input.length)
            for (c in input) {
                when (c) {
                    '\\' -> sb.append("\\\\")
                    '|' -> sb.append("\\p")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    else -> sb.append(c)
                }
            }
            return sb.toString()
        }

        private fun unescape(input: String): String {
            val sb = StringBuilder(input.length)
            var i = 0
            while (i < input.length) {
                val c = input[i]
                if (c == '\\' && i + 1 < input.length) {
                    when (input[i + 1]) {
                        '\\' -> sb.append('\\')
                        'p' -> sb.append('|')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        else -> sb.append(input[i + 1])
                    }
                    i += 2
                } else {
                    sb.append(c)
                    i++
                }
            }
            return sb.toString()
        }
    }
}
