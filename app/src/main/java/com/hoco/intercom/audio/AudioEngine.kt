package com.hoco.intercom.audio

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.core.content.ContextCompat
import com.hoco.intercom.model.AudioRoute
import com.hoco.intercom.protocol.HocoPacket
import com.hoco.intercom.protocol.JitterBuffer
import com.hoco.intercom.protocol.XorFecDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.sin

class AudioEngine(
    context: Context,
    private val onEncodedFrame: (ByteArray) -> Unit,
    private val onLocalLevel: (Float) -> Unit,
    private val onPeerLevel: (Float) -> Unit,
    private val onRouteChanged: (AudioRoute) -> Unit,
    private val onAudioError: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private class PeerAudioStream {
        // 80 ms jitter cushion at 10 ms/frame gives 1-for-4 XOR FEC headroom before playout.
        val jitterBuffer = JitterBuffer(
            frameSize = HocoPacket.SAMPLES_PER_FRAME,
            capacity = 24,
            targetDepth = 8
        )
        val fecDecoder = XorFecDecoder(frameBytes = HocoPacket.PCM_BYTES_PER_FRAME)
        val lastFrame = ShortArray(HocoPacket.SAMPLES_PER_FRAME)
        var plcRemaining = 0
    }

    private val voiceFilter = BasicVoiceFilter(HocoPacket.SAMPLE_RATE)
    private val peerStreams = ConcurrentHashMap<Int, PeerAudioStream>()
    // Reused strictly on the single UDP receive thread.
    private val rxScratch = ShortArray(HocoPacket.SAMPLES_PER_FRAME)
    private val fecRecoveredBytes = ByteArray(HocoPacket.PCM_BYTES_PER_FRAME)

    private val running = AtomicBoolean(false)
    private val talking = AtomicBoolean(false)
    private val audioFocusPaused = AtomicBoolean(false)
    private val noiseSuppressionEnabled = AtomicBoolean(true)
    private val beepRequested = AtomicBoolean(false)
    private val sessionGen = AtomicInteger(0)

    // Serializes start/stop off MainThread so old AudioRecord/AudioTrack fully release before new ones open.
    private val lifecycleExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "hoco-audio-ctl").apply { isDaemon = true }
    }

    private var previousAudioMode: Int = AudioManager.MODE_NORMAL
    private var hasSavedAudioMode = false
    private var audioFocusRequest: AudioFocusRequest? = null
    private var scoReceiver: BroadcastReceiver? = null
    private var captureThread: Thread? = null
    private var playbackThread: Thread? = null

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                audioFocusPaused.set(true)
                talking.set(false)
                onLocalLevel(0f)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                audioFocusPaused.set(false)
                if (running.get()) {
                    ignoreErrors { audioManager.mode = AudioManager.MODE_IN_COMMUNICATION }
                    refreshAudioRoute()
                }
            }
        }
    }
    @Volatile
    private var activeRecord: AudioRecord? = null
    @Volatile
    private var activeTrack: AudioTrack? = null
    @Volatile
    private var noiseSuppressor: NoiseSuppressor? = null
    @Volatile
    private var echoCanceler: AcousticEchoCanceler? = null

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            refreshAudioRoute()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            refreshAudioRoute()
        }
    }

    init {
        // Keep the Home screen earphone indicator live before a room starts.
        audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
    }

    fun start() {
        val gen = sessionGen.incrementAndGet()
        running.set(true)
        audioFocusPaused.set(false)
        lifecycleExecutor.execute {
            if (sessionGen.get() != gen || !running.get()) return@execute

            requestVoiceFocus()
            if (!hasSavedAudioMode) {
                previousAudioMode = audioManager.mode
                hasSavedAudioMode = true
            }
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            registerLegacyScoReceiverIfNeeded()
            refreshAudioRoute()

            peerStreams.clear()
            voiceFilter.reset()

            captureThread = Thread({ runCaptureLoop(gen) }, "hoco-audio-capture").apply {
                isDaemon = true
                start()
            }
            playbackThread = Thread({ runPlaybackLoop(gen) }, "hoco-audio-playback").apply {
                isDaemon = true
                start()
            }
        }
    }

    fun stop() {
        val gen = sessionGen.incrementAndGet()
        running.set(false)
        talking.set(false)
        audioFocusPaused.set(false)
        beepRequested.set(false)

        lifecycleExecutor.execute {
            val cap = captureThread
            val play = playbackThread
            val rec = activeRecord
            val trk = activeTrack
            val prevMode = previousAudioMode
            captureThread = null
            playbackThread = null

            cap?.interrupt()
            play?.interrupt()
            ignoreErrors { rec?.stop() }
            ignoreErrors { trk?.stop() }
            ignoreErrors { cap?.join(500) }
            ignoreErrors { play?.join(500) }

            if (sessionGen.get() == gen && !running.get()) {
                unregisterLegacyScoReceiver()
                releaseCommunicationRouting()
                abandonVoiceFocus()
                if (hasSavedAudioMode) {
                    ignoreErrors { audioManager.mode = prevMode }
                    hasSavedAudioMode = false
                }
            }
        }

        onLocalLevel(0f)
        onPeerLevel(0f)
    }

    fun setTalking(enabled: Boolean) {
        talking.set(enabled)
        if (!enabled) {
            onLocalLevel(0f)
        }
    }

    fun setNoiseSuppression(enabled: Boolean) {
        noiseSuppressionEnabled.set(enabled)
        ignoreErrors { noiseSuppressor?.enabled = enabled }
    }

    fun pushRemoteFrame(peerId: Int, seq: Int, payload: ByteArray, offset: Int, length: Int) {
        if (!running.get() || length != HocoPacket.PCM_BYTES_PER_FRAME) return
        val stream = getOrCreatePeerStream(peerId) ?: return
        HocoPacket.littleEndianBytesToShorts(payload, offset, length, rxScratch)
        stream.jitterBuffer.push(seq, rxScratch)

        val recoveredSeq = stream.fecDecoder.onDataFrame(seq, payload, offset, fecRecoveredBytes)
        if (recoveredSeq != null) {
            HocoPacket.littleEndianBytesToShorts(fecRecoveredBytes, 0, length, rxScratch)
            stream.jitterBuffer.push(recoveredSeq, rxScratch)
        }
    }

    fun pushRemoteFecFrame(peerId: Int, baseSeq: Int, count: Int, payload: ByteArray, offset: Int, length: Int) {
        if (!running.get() || length != HocoPacket.PCM_BYTES_PER_FRAME) return
        val stream = getOrCreatePeerStream(peerId) ?: return
        val recoveredSeq = stream.fecDecoder.onParityFrame(baseSeq, count, payload, offset, fecRecoveredBytes)
        if (recoveredSeq != null) {
            HocoPacket.littleEndianBytesToShorts(fecRecoveredBytes, 0, length, rxScratch)
            stream.jitterBuffer.push(recoveredSeq, rxScratch)
        }
    }

    private fun getOrCreatePeerStream(peerId: Int): PeerAudioStream? {
        peerStreams[peerId]?.let { return it }
        if (peerStreams.size >= MAX_REMOTE_SPEAKERS) return null
        return peerStreams.computeIfAbsent(peerId) { PeerAudioStream() }
    }

    fun resetPeerPlayback(peerId: Int) {
        peerStreams.remove(peerId)?.let {
            it.jitterBuffer.reset()
            it.fecDecoder.reset()
        }
        if (peerStreams.isEmpty()) {
            onPeerLevel(0f)
        }
    }

    fun resetAllPeerPlayback() {
        peerStreams.clear()
        onPeerLevel(0f)
    }

    fun playDisconnectBeep() {
        if (running.get()) {
            beepRequested.set(true)
        } else {
            // Even after stop, play a short standalone alert through the current route.
            Thread({ playStandaloneBeep() }, "hoco-disconnect-beep").apply {
                isDaemon = true
                start()
            }
        }
    }

    fun currentRoute(): AudioRoute = detectRoute()

    private fun refreshAudioRoute() {
        val route = detectRoute()
        if (running.get()) {
            applyPreferredCommunicationDevice(route)
        }
        onRouteChanged(route)
    }

    private fun detectRoute(): AudioRoute {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val hasWired = outputs.any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        }
        if (hasWired) return AudioRoute.WIRED_HEADSET

        val hasBluetooth = outputs.any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        if (hasBluetooth) return AudioRoute.BLUETOOTH

        return AudioRoute.SPEAKER_OR_EARPIECE
    }

    @Suppress("DEPRECATION")
    private fun applyPreferredCommunicationDevice(route: AudioRoute) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = audioManager.availableCommunicationDevices
            val preferred = when (route) {
                AudioRoute.WIRED_HEADSET -> devices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_DEVICE
                }
                AudioRoute.BLUETOOTH -> devices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                }
                AudioRoute.SPEAKER_OR_EARPIECE -> devices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                } ?: devices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                }
            }
            if (preferred != null) {
                ignoreErrors { audioManager.setCommunicationDevice(preferred) }
            }
        } else {
            ignoreErrors {
                when (route) {
                    AudioRoute.BLUETOOTH -> {
                        audioManager.isSpeakerphoneOn = false
                        // Wait for ACTION_SCO_AUDIO_STATE_UPDATED before enabling isBluetoothScoOn.
                        audioManager.startBluetoothSco()
                    }
                    AudioRoute.WIRED_HEADSET -> {
                        audioManager.isBluetoothScoOn = false
                        audioManager.stopBluetoothSco()
                        audioManager.isSpeakerphoneOn = false
                    }
                    AudioRoute.SPEAKER_OR_EARPIECE -> {
                        audioManager.isBluetoothScoOn = false
                        audioManager.stopBluetoothSco()
                        audioManager.isSpeakerphoneOn = true
                    }
                }
            }
        }
    }

    private fun requestVoiceFocus() {
        ignoreErrors {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(focusChangeListener, mainHandler)
                .build()
            audioFocusRequest = req
            audioManager.requestAudioFocus(req)
        }
    }

    private fun abandonVoiceFocus() {
        val req = audioFocusRequest ?: return
        audioFocusRequest = null
        ignoreErrors { audioManager.abandonAudioFocusRequest(req) }
    }

    @Suppress("DEPRECATION")
    private fun registerLegacyScoReceiverIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S || scoReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED) return
                val state = intent.getIntExtra(
                    AudioManager.EXTRA_SCO_AUDIO_STATE,
                    AudioManager.SCO_AUDIO_STATE_ERROR
                )
                if (state == AudioManager.SCO_AUDIO_STATE_CONNECTED && running.get()) {
                    ignoreErrors { audioManager.isBluetoothScoOn = true }
                } else if (state == AudioManager.SCO_AUDIO_STATE_DISCONNECTED) {
                    ignoreErrors { audioManager.isBluetoothScoOn = false }
                }
            }
        }
        scoReceiver = receiver
        ignoreErrors {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
    }

    private fun unregisterLegacyScoReceiver() {
        val receiver = scoReceiver ?: return
        scoReceiver = null
        ignoreErrors { appContext.unregisterReceiver(receiver) }
    }

    @Suppress("DEPRECATION")
    private fun releaseCommunicationRouting() {
        ignoreErrors {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                audioManager.isBluetoothScoOn = false
                audioManager.stopBluetoothSco()
                audioManager.isSpeakerphoneOn = false
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun runCaptureLoop(gen: Int) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val minBuf = AudioRecord.getMinBufferSize(
            HocoPacket.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            onAudioError("This phone's microphone doesn't support 48 kHz mono capture.")
            return
        }

        val bufferSize = maxOf(minBuf, HocoPacket.PCM_BYTES_PER_FRAME * 8)
        val pcmShorts = ShortArray(HocoPacket.SAMPLES_PER_FRAME)
        val pcmBytes = ByteArray(HocoPacket.PCM_BYTES_PER_FRAME)
        var restartAttempts = 0

        while (running.get() && sessionGen.get() == gen && !Thread.currentThread().isInterrupted) {
            if (audioFocusPaused.get()) {
                try {
                    Thread.sleep(60)
                } catch (_: InterruptedException) {
                    break
                }
                continue
            }

            val record = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    HocoPacket.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
            } catch (_: Throwable) {
                null
            }

            if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
                ignoreErrors { record?.release() }
                if (++restartAttempts >= MAX_AUDIO_RESTARTS) {
                    onAudioError("Microphone unavailable. Close other apps using the mic and try again.")
                    return
                }
                try {
                    Thread.sleep(200)
                } catch (_: InterruptedException) {
                    break
                }
                continue
            }
            activeRecord = record

            val sessionId = record.audioSessionId
            val localNs = if (ignoreErrorsValue(false) { NoiseSuppressor.isAvailable() }) {
                ignoreErrorsValue(null) {
                    NoiseSuppressor.create(sessionId)?.apply { enabled = noiseSuppressionEnabled.get() }
                }
            } else {
                null
            }
            noiseSuppressor = localNs

            val localAec = if (ignoreErrorsValue(false) { AcousticEchoCanceler.isAvailable() }) {
                ignoreErrorsValue(null) { AcousticEchoCanceler.create(sessionId)?.apply { enabled = true } }
            } else {
                null
            }
            echoCanceler = localAec

            val localAgc = if (ignoreErrorsValue(false) { AutomaticGainControl.isAvailable() }) {
                ignoreErrorsValue(null) { AutomaticGainControl.create(sessionId)?.apply { enabled = false } }
            } else {
                null
            }

            var levelTick = 0
            var wasTalking = false
            var consecutiveErrors = 0
            var needsRestart = false

            try {
                record.startRecording()
                while (running.get() && sessionGen.get() == gen && !Thread.currentThread().isInterrupted) {
                    if (audioFocusPaused.get()) {
                        if (wasTalking) {
                            wasTalking = false
                            voiceFilter.reset()
                        }
                        Thread.sleep(60)
                        continue
                    }

                    val read = record.read(pcmShorts, 0, pcmShorts.size, AudioRecord.READ_BLOCKING)
                    if (read <= 0) {
                        consecutiveErrors++
                        // Prevent 100% CPU busy-spin at URGENT_AUDIO when preempted by a phone call.
                        Thread.sleep(100)
                        if (read == AudioRecord.ERROR_DEAD_OBJECT ||
                            read == AudioRecord.ERROR_INVALID_OPERATION ||
                            consecutiveErrors >= 5
                        ) {
                            needsRestart = true
                            break
                        }
                        continue
                    }
                    consecutiveErrors = 0
                    restartAttempts = 0

                    if (!talking.get()) {
                        if (wasTalking) {
                            wasTalking = false
                            voiceFilter.reset()
                        }
                        continue
                    }
                    wasTalking = true

                    if (noiseSuppressionEnabled.get()) {
                        voiceFilter.process(pcmShorts, read)
                    }

                    if (++levelTick >= 4) {
                        levelTick = 0
                        onLocalLevel(BasicVoiceFilter.computeRmsLevel(pcmShorts, read))
                    }

                    if (read == HocoPacket.SAMPLES_PER_FRAME) {
                        HocoPacket.shortsToLittleEndianBytes(pcmShorts, read, pcmBytes)
                        onEncodedFrame(pcmBytes)
                    }
                }
            } catch (_: InterruptedException) {
                break
            } catch (_: Throwable) {
                needsRestart = running.get() && sessionGen.get() == gen
            } finally {
                if (activeRecord === record) activeRecord = null
                if (noiseSuppressor === localNs) noiseSuppressor = null
                if (echoCanceler === localAec) echoCanceler = null
                ignoreErrors { localNs?.release() }
                ignoreErrors { localAec?.release() }
                ignoreErrors { localAgc?.release() }
                ignoreErrors { record.stop() }
                ignoreErrors { record.release() }
            }

            if (!needsRestart) break
            if (++restartAttempts >= MAX_AUDIO_RESTARTS) {
                onAudioError("Microphone was interrupted. Rejoin the room to restore voice.")
                return
            }
            try {
                Thread.sleep(200)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private fun runPlaybackLoop(gen: Int) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val frame = ShortArray(HocoPacket.SAMPLES_PER_FRAME)
        val outFrame = ShortArray(HocoPacket.SAMPLES_PER_FRAME)
        val mixAccum = IntArray(HocoPacket.SAMPLES_PER_FRAME)
        val silence = ShortArray(HocoPacket.SAMPLES_PER_FRAME)
        val fadeInSamples = minOf(192, HocoPacket.SAMPLES_PER_FRAME) // 4 ms at 48 kHz
        val beepSamples = buildDisconnectBeepPcm()
        var restartAttempts = 0

        while (running.get() && sessionGen.get() == gen && !Thread.currentThread().isInterrupted) {
            val track = buildAudioTrack()
            if (track == null) {
                if (++restartAttempts >= MAX_AUDIO_RESTARTS) {
                    onAudioError("Audio output unavailable on this phone.")
                    return
                }
                try {
                    Thread.sleep(200)
                } catch (_: InterruptedException) {
                    break
                }
                continue
            }
            activeTrack = track

            var lastSample: Short = 0
            var peerWasAudible = false
            var levelTick = 0
            var needsRestart = false

            try {
                track.play()
                while (running.get() && sessionGen.get() == gen && !Thread.currentThread().isInterrupted) {
                    if (beepRequested.compareAndSet(true, false)) {
                        val written = track.write(beepSamples, 0, beepSamples.size, AudioTrack.WRITE_BLOCKING)
                        if (written < 0) {
                            needsRestart = true
                            break
                        }
                        lastSample = 0
                        if (peerWasAudible) {
                            peerWasAudible = false
                            onPeerLevel(0f)
                        }
                        continue
                    }

                    var activeCount = 0
                    for (stream in peerStreams.values) {
                        if (stream.jitterBuffer.poll(frame)) {
                            System.arraycopy(frame, 0, stream.lastFrame, 0, frame.size)
                            stream.plcRemaining = PLC_MAX_FRAMES
                            if (activeCount == 0) {
                                for (i in frame.indices) mixAccum[i] = frame[i].toInt()
                            } else {
                                for (i in frame.indices) mixAccum[i] += frame[i].toInt()
                            }
                            activeCount++
                        } else if (stream.plcRemaining > 0) {
                            val decay = if (stream.plcRemaining == PLC_MAX_FRAMES) 0.55f else 0.25f
                            stream.plcRemaining--
                            if (activeCount == 0) {
                                for (i in frame.indices) mixAccum[i] = (stream.lastFrame[i] * decay).toInt()
                            } else {
                                for (i in frame.indices) mixAccum[i] += (stream.lastFrame[i] * decay).toInt()
                            }
                            activeCount++
                        }
                    }

                    val written: Int
                    if (activeCount > 0) {
                        for (i in outFrame.indices) {
                            val mixed = mixAccum[i]
                                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                            outFrame[i] = if (!peerWasAudible && i < fadeInSamples) {
                                val fade = (i + 1).toFloat() / fadeInSamples.toFloat()
                                (mixed * fade).toInt().toShort()
                            } else {
                                mixed.toShort()
                            }
                        }
                        written = track.write(outFrame, 0, outFrame.size, AudioTrack.WRITE_BLOCKING)
                        lastSample = outFrame[outFrame.size - 1]
                        peerWasAudible = true
                        if (++levelTick >= 4) {
                            levelTick = 0
                            onPeerLevel(BasicVoiceFilter.computeRmsLevel(outFrame, outFrame.size))
                        }
                    } else {
                        if (lastSample != 0.toShort()) {
                            for (i in silence.indices) {
                                val fade = 1f - (i.toFloat() / silence.size.toFloat())
                                silence[i] = (lastSample * fade).toInt().toShort()
                            }
                            written = track.write(silence, 0, silence.size, AudioTrack.WRITE_BLOCKING)
                            lastSample = 0
                            silence.fill(0)
                        } else {
                            written = track.write(silence, 0, silence.size, AudioTrack.WRITE_BLOCKING)
                        }
                        if (peerWasAudible) {
                            peerWasAudible = false
                            onPeerLevel(0f)
                        }
                    }

                    if (written < 0) {
                        Thread.sleep(100)
                        needsRestart = true
                        break
                    }
                    restartAttempts = 0
                }
            } catch (_: InterruptedException) {
                break
            } catch (_: Throwable) {
                needsRestart = running.get() && sessionGen.get() == gen
            } finally {
                if (activeTrack === track) activeTrack = null
                ignoreErrors { track.stop() }
                ignoreErrors { track.release() }
            }

            if (!needsRestart) break
            if (++restartAttempts >= MAX_AUDIO_RESTARTS) {
                onAudioError("Audio output was interrupted. Rejoin the room to restore sound.")
                return
            }
            try {
                Thread.sleep(200)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private fun playStandaloneBeep() {
        val track = buildAudioTrack() ?: return
        val beep = buildDisconnectBeepPcm()
        try {
            track.play()
            track.write(beep, 0, beep.size, AudioTrack.WRITE_BLOCKING)
            Thread.sleep(60)
        } catch (_: Throwable) {
            // Best effort alert.
        } finally {
            ignoreErrors { track.stop() }
            ignoreErrors { track.release() }
        }
    }

    private fun buildAudioTrack(): AudioTrack? {
        val minBuf = AudioTrack.getMinBufferSize(
            HocoPacket.SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return null

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(HocoPacket.SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minBuf, HocoPacket.PCM_BYTES_PER_FRAME * 6))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
        } catch (_: Throwable) {
            return null
        }

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            return null
        }
        return track
    }

    /** Descending two-tone chime (880 Hz -> 587 Hz) with cosine fade to prevent clicks. */
    private fun buildDisconnectBeepPcm(): ShortArray {
        val sr = HocoPacket.SAMPLE_RATE
        val toneLen = (sr * 0.11).toInt()
        val gapLen = (sr * 0.04).toInt()
        val total = toneLen * 2 + gapLen
        val pcm = ShortArray(total)

        fun fillTone(start: Int, freqHz: Double) {
            val fadeSamples = (sr * 0.01).toInt()
            for (i in 0 until toneLen) {
                val env = when {
                    i < fadeSamples -> i.toDouble() / fadeSamples
                    i > toneLen - fadeSamples -> (toneLen - i).toDouble() / fadeSamples
                    else -> 1.0
                }
                val sample = sin(2.0 * PI * freqHz * i / sr) * env * 13_000.0
                pcm[start + i] = sample.toInt().toShort()
            }
        }

        fillTone(0, 880.0)
        fillTone(toneLen + gapLen, 587.33)
        return pcm
    }

    private inline fun ignoreErrors(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
            // Best-effort audio teardown or routing call.
        }
    }

    private inline fun <T> ignoreErrorsValue(fallback: T, block: () -> T): T {
        return try {
            block()
        } catch (_: Throwable) {
            fallback
        }
    }

    companion object {
        private const val MAX_REMOTE_SPEAKERS = 8
        private const val PLC_MAX_FRAMES = 2
        private const val MAX_AUDIO_RESTARTS = 3
    }
}
