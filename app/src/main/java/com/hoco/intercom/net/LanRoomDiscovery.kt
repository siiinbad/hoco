package com.hoco.intercom.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.hoco.intercom.model.DiscoveredRoom
import com.hoco.intercom.protocol.HocoPacket
import java.net.Inet4Address
import java.security.SecureRandom
import java.util.ArrayDeque

/**
 * Same-network room discovery using Android's built-in NsdManager (mDNS / `_hoco._udp.`).
 * Private rooms never include their room code in advertised TXT attributes.
 */
class LanRoomDiscovery(context: Context) {

    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val lock = Any()
    private val random = SecureRandom()

    private var multicastLock: WifiManager.MulticastLock? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var advertisedServiceName: String? = null
    private var roomsCallback: ((List<DiscoveredRoom>) -> Unit)? = null
    private var stateCallback: ((Boolean, String?) -> Unit)? = null

    private val discovered = LinkedHashMap<String, DiscoveredRoom>()
    private val activeServiceNames = HashSet<String>()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolveInFlight = false

    fun startAdvertising(
        roomName: String,
        hostName: String,
        hostIp: String,
        port: Int = HocoPacket.DEFAULT_PORT,
        isPublic: Boolean,
        publicRoomCode: String = ""
    ) {
        val manager = nsdManager ?: return
        stopAdvertising()

        val slug = sanitizeServiceSlug(roomName)
        val suffix = (random.nextInt(0x10000)).toString(16).padStart(4, '0')
        val svcName = "hoco-$slug-$suffix"

        val info = NsdServiceInfo().apply {
            serviceName = svcName
            serviceType = SERVICE_TYPE
            this.port = port
            setAttribute(ATTR_ROOM_NAME, truncateUtf8String(roomName.ifBlank { "Room" }, 32))
            setAttribute(ATTR_HOST_NAME, truncateUtf8String(hostName.ifBlank { "Host" }, 24))
            setAttribute(ATTR_IS_PUBLIC, if (isPublic) "1" else "0")
            if (hostIp.isNotBlank()) {
                setAttribute(ATTR_HOST_IP, hostIp.trim())
            }
            // Security boundary: never publish the room code for Private rooms.
            if (isPublic && publicRoomCode.isNotBlank()) {
                setAttribute(ATTR_PUBLIC_CODE, publicRoomCode.trim())
            }
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                synchronized(lock) {
                    advertisedServiceName = serviceInfo.serviceName
                }
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                synchronized(lock) {
                    if (registrationListener === this) {
                        registrationListener = null
                        advertisedServiceName = null
                        releaseMulticastLockIfIdleLocked()
                    }
                }
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                synchronized(lock) {
                    if (advertisedServiceName == serviceInfo.serviceName) {
                        advertisedServiceName = null
                    }
                }
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                // Best-effort cleanup.
            }
        }

        synchronized(lock) {
            registrationListener = listener
            advertisedServiceName = svcName
            acquireMulticastLockLocked()
        }
        try {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Throwable) {
            synchronized(lock) {
                if (registrationListener === listener) {
                    registrationListener = null
                    advertisedServiceName = null
                    releaseMulticastLockIfIdleLocked()
                }
            }
        }
    }

    fun stopAdvertising() {
        val manager = nsdManager
        val listener = synchronized(lock) {
            val l = registrationListener
            registrationListener = null
            advertisedServiceName = null
            releaseMulticastLockIfIdleLocked()
            l
        }
        if (manager != null && listener != null) {
            try {
                manager.unregisterService(listener)
            } catch (_: Throwable) {
                // Already unregistered or system reset.
            }
        }
    }

    fun startDiscovery(
        onRoomsChanged: (List<DiscoveredRoom>) -> Unit,
        onDiscoveryStateChanged: (scanning: Boolean, error: String?) -> Unit = { _, _ -> }
    ) {
        val manager = nsdManager
        if (manager == null) {
            onDiscoveryStateChanged(
                false,
                "Nearby room discovery is unavailable on this device. Enter the room code manually."
            )
            return
        }
        stopDiscovery()

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                val sc = synchronized(lock) {
                    if (discoveryListener === this) stateCallback else null
                }
                sc?.invoke(true, null)
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.startsWith("_hoco._udp")) return
                synchronized(lock) {
                    if (discoveryListener !== this) return
                    if (serviceInfo.serviceName == advertisedServiceName) return
                    activeServiceNames.add(serviceInfo.serviceName)
                    if (resolveQueue.none { it.serviceName == serviceInfo.serviceName }) {
                        resolveQueue.addLast(serviceInfo)
                    }
                    processNextResolveLocked(manager)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val cb: ((List<DiscoveredRoom>) -> Unit)?
                val snapshot: List<DiscoveredRoom>
                synchronized(lock) {
                    if (discoveryListener !== this) return
                    activeServiceNames.remove(serviceInfo.serviceName)
                    resolveQueue.removeAll { it.serviceName == serviceInfo.serviceName }
                    if (discovered.remove(serviceInfo.serviceName) == null) return
                    cb = roomsCallback
                    snapshot = sortedRoomsLocked()
                }
                cb?.invoke(snapshot)
            }

            override fun onDiscoveryStopped(serviceType: String) {}

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                val sc = synchronized(lock) {
                    if (discoveryListener === this) stateCallback else null
                }
                stopDiscovery()
                sc?.invoke(
                    false,
                    "Nearby scan failed (code $errorCode). Enter the room code manually."
                )
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                // Best-effort cleanup.
            }
        }

        synchronized(lock) {
            discoveryListener = listener
            roomsCallback = onRoomsChanged
            stateCallback = onDiscoveryStateChanged
            discovered.clear()
            activeServiceNames.clear()
            resolveQueue.clear()
            resolveInFlight = false
            acquireMulticastLockLocked()
        }
        try {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Throwable) {
            val sc = synchronized(lock) {
                if (discoveryListener === listener) {
                    discoveryListener = null
                    roomsCallback = null
                    val s = stateCallback
                    stateCallback = null
                    activeServiceNames.clear()
                    releaseMulticastLockIfIdleLocked()
                    s
                } else {
                    null
                }
            }
            sc?.invoke(
                false,
                "Couldn't start nearby scan. Check Wi-Fi and enter the room code manually."
            )
        }
    }

    fun stopDiscovery() {
        val manager = nsdManager
        val listener = synchronized(lock) {
            val l = discoveryListener
            discoveryListener = null
            roomsCallback = null
            stateCallback = null
            discovered.clear()
            activeServiceNames.clear()
            resolveQueue.clear()
            resolveInFlight = false
            releaseMulticastLockIfIdleLocked()
            l
        }
        if (manager != null && listener != null) {
            try {
                manager.stopServiceDiscovery(listener)
            } catch (_: Throwable) {
                // Already stopped or system reset.
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun processNextResolveLocked(manager: NsdManager) {
        if (resolveInFlight || discoveryListener == null) return
        val next = resolveQueue.pollFirst() ?: return
        resolveInFlight = true
        val activeDiscovery = discoveryListener
        try {
            manager.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    synchronized(lock) {
                        resolveInFlight = false
                        if (discoveryListener === activeDiscovery) {
                            processNextResolveLocked(manager)
                        }
                    }
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val cb: ((List<DiscoveredRoom>) -> Unit)?
                    val snapshot: List<DiscoveredRoom>?
                    synchronized(lock) {
                        resolveInFlight = false
                        if (discoveryListener !== activeDiscovery) return
                        if (shouldAcceptResolvedService(
                                serviceName = serviceInfo.serviceName,
                                advertisedName = advertisedServiceName,
                                activeNames = activeServiceNames
                            )
                        ) {
                            val hostAddr = serviceInfo.host
                            val ipv4 = if (hostAddr is Inet4Address) hostAddr.hostAddress.orEmpty() else ""
                            val room = parseTxtAttributes(
                                serviceName = serviceInfo.serviceName,
                                hostIp = ipv4,
                                port = serviceInfo.port,
                                attributes = serviceInfo.attributes
                            )
                            if (room != null) {
                                discovered[room.serviceName] = room
                                cb = roomsCallback
                                snapshot = sortedRoomsLocked()
                            } else {
                                cb = null
                                snapshot = null
                            }
                        } else {
                            cb = null
                            snapshot = null
                        }
                        processNextResolveLocked(manager)
                    }
                    if (cb != null && snapshot != null) {
                        cb.invoke(snapshot)
                    }
                }
            })
        } catch (_: Throwable) {
            resolveInFlight = false
        }
    }

    private fun sortedRoomsLocked(): List<DiscoveredRoom> {
        return discovered.values.sortedWith(
            compareByDescending<DiscoveredRoom> { it.isPublic }.thenBy { it.roomName.lowercase() }
        )
    }

    private fun acquireMulticastLockLocked() {
        try {
            if (multicastLock == null) {
                multicastLock = wifiManager?.createMulticastLock("hoco-nsd")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld == false) {
                multicastLock?.acquire()
            }
        } catch (_: Throwable) {
            // Optional on devices that restrict multicast locks.
        }
    }

    private fun releaseMulticastLockIfIdleLocked() {
        if (registrationListener == null && discoveryListener == null) {
            try {
                if (multicastLock?.isHeld == true) {
                    multicastLock?.release()
                }
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        const val SERVICE_TYPE = "_hoco._udp."
        internal const val ATTR_ROOM_NAME = "rn"
        internal const val ATTR_HOST_NAME = "hn"
        internal const val ATTR_IS_PUBLIC = "pub"
        internal const val ATTR_HOST_IP = "ip"
        internal const val ATTR_PUBLIC_CODE = "cd"

        internal fun shouldAcceptResolvedService(
            serviceName: String,
            advertisedName: String?,
            activeNames: Set<String>
        ): Boolean = serviceName != advertisedName && serviceName in activeNames

        internal fun parseTxtAttributes(
            serviceName: String,
            hostIp: String,
            port: Int,
            attributes: Map<String, ByteArray?>
        ): DiscoveredRoom? {
            val roomName = decodeAttr(attributes, ATTR_ROOM_NAME).trim()
            if (roomName.isEmpty()) return null
            val hostName = decodeAttr(attributes, ATTR_HOST_NAME).trim().ifEmpty { "Host" }
            val isPublic = decodeAttr(attributes, ATTR_IS_PUBLIC) == "1"
            val resolvedIp = hostIp.trim().takeIf { isValidIpv4Literal(it) }
                ?: decodeAttr(attributes, ATTR_HOST_IP).trim().takeIf { isValidIpv4Literal(it) }
                ?: return null
            // Security boundary: never expose a room code for Private rooms even if present in TXT.
            val publicCode = if (isPublic) decodeAttr(attributes, ATTR_PUBLIC_CODE).trim() else ""
            if (isPublic && publicCode.isEmpty()) return null
            return DiscoveredRoom(
                serviceName = serviceName,
                roomName = roomName,
                hostName = hostName,
                hostIp = resolvedIp,
                port = if (port in 1..65535) port else HocoPacket.DEFAULT_PORT,
                isPublic = isPublic,
                publicRoomCode = publicCode
            )
        }

        private fun decodeAttr(attributes: Map<String, ByteArray?>, key: String): String {
            val bytes = attributes[key] ?: return ""
            return String(bytes, Charsets.UTF_8)
        }

        private fun isValidIpv4Literal(input: String): Boolean {
            val parts = input.split('.')
            if (parts.size != 4) return false
            return parts.all { part ->
                val n = part.toIntOrNull() ?: return@all false
                n in 0..255
            }
        }

        private fun sanitizeServiceSlug(roomName: String): String {
            val slug = roomName.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '-' }
                .trim('-')
                .take(12)
            return slug.ifEmpty { "room" }
        }

        private fun truncateUtf8String(text: String, maxBytes: Int): String {
            return String(HocoPacket.truncateUtf8(text, maxBytes), Charsets.UTF_8)
        }
    }
}
