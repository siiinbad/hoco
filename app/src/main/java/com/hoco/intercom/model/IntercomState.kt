package com.hoco.intercom.model

enum class SessionRole {
    NONE,
    HOST,
    JOIN
}

enum class RoomNetworkMode {
    SHARED_WIFI,
    PRIVATE_HOTSPOT
}

enum class ConnectionPhase {
    IDLE,
    STARTING,
    WAITING_FOR_PEER,
    CONNECTING,
    CONNECTED,
    DISCONNECTED,
    ERROR
}

enum class AudioRoute {
    WIRED_HEADSET,
    BLUETOOTH,
    SPEAKER_OR_EARPIECE
}

data class HotspotCredentials(
    val ssid: String,
    val passphrase: String,
    val roomCode: String = "",
    val hostIp: String = "",
    val isSharedWifi: Boolean = false,
    val isManualHotspot: Boolean = false
)

data class RoomParticipant(
    val peerId: Int,
    val name: String,
    val isSelf: Boolean = false,
    val isHost: Boolean = false,
    val isTalking: Boolean = false
)

data class ChatMessage(
    val id: Long,
    val roomKey: String,
    val senderId: Int,
    val senderName: String,
    val text: String,
    val timestampMs: Long,
    val isLocal: Boolean,
    val deliveryFailed: Boolean = false
)

data class IntercomUiState(
    val role: SessionRole = SessionRole.NONE,
    val phase: ConnectionPhase = ConnectionPhase.IDLE,
    val roomName: String = "",
    val roomKey: String = "",
    val localPeerId: Int = 0,
    val credentials: HotspotCredentials? = null,
    val participants: List<RoomParticipant> = emptyList(),
    val messages: List<ChatMessage> = emptyList(),
    val savedRooms: Map<String, List<ChatMessage>> = emptyMap(),
    val noiseSuppressionEnabled: Boolean = true,
    val volumeKeyPttEnabled: Boolean = false,
    val isLocalTalking: Boolean = false,
    val isPeerTalking: Boolean = false,
    val localLevel: Float = 0f,
    val peerLevel: Float = 0f,
    val audioRoute: AudioRoute = AudioRoute.SPEAKER_OR_EARPIECE,
    val statusMessage: String = "",
    val errorMessage: String? = null,
    val canFallbackToManualHotspot: Boolean = false
)
