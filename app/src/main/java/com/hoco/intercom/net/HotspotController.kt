package com.hoco.intercom.net

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.hoco.intercom.model.HotspotCredentials
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicInteger

class HotspotController(context: Context) {

    private val appContext = context.applicationContext
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val p2pManager =
        appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val generation = AtomicInteger(0)

    private var hotspotReservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var dhcpTimeoutRunnable: Runnable? = null
    private var p2pChannel: WifiP2pManager.Channel? = null
    private var p2pReceiver: BroadcastReceiver? = null
    private var p2pGroupActive = false
    private var p2pTimeoutRunnable: Runnable? = null
    private val p2pScheduledRunnables = mutableListOf<Runnable>()
    private var multicastLock: WifiManager.MulticastLock? = null

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun startCustomHotspot(
        rawName: String,
        rawPassphrase: String,
        onStarted: (HotspotCredentials) -> Unit,
        onStopped: () -> Unit,
        onFailed: (reason: String) -> Unit
    ) {
        // shortcut: API 26-28 lacks WifiP2pConfig.Builder, so fall back to system-assigned LocalOnlyHotspot.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            startLocalHotspot(onStarted, onStopped, onFailed)
            return
        }

        val networkName = formatP2pNetworkName(rawName)
        if (networkName == null) {
            onFailed("Enter a room name (up to $MAX_CUSTOM_NAME_BYTES characters).")
            return
        }
        val passphrase = validatePassphrase(rawPassphrase)
        if (passphrase == null) {
            onFailed("Password must be 8–63 standard keyboard characters.")
            return
        }

        val manager = p2pManager
        if (manager == null) {
            startLocalHotspot(onStarted, onStopped, onFailed)
            return
        }

        val token = stopInternal()

        if (!wifiManager.isWifiEnabled) {
            onFailed("Turn on Wi-Fi first so hoco can start your room.")
            return
        }

        var delivered = false
        var stoppedNotified = false
        var createSucceeded = false
        val channel = try {
            manager.initialize(appContext, Looper.getMainLooper()) {
                mainHandler.post {
                    if (generation.get() != token) return@post
                    if (delivered && !stoppedNotified) {
                        stoppedNotified = true
                        p2pGroupActive = false
                        stopInternal()
                        onStopped()
                    } else if (!delivered) {
                        p2pGroupActive = false
                        stopInternal()
                        onFailed("Wi-Fi Direct disconnected while starting the room. Try again or use your phone's own hotspot.")
                    }
                }
            }
        } catch (_: Throwable) {
            null
        }

        if (channel == null) {
            if (generation.get() == token) {
                onFailed("Couldn't initialize Wi-Fi Direct on this phone.")
            }
            return
        }
        p2pChannel = channel

        val timeout = Runnable {
            if (generation.get() == token && !delivered) {
                stopInternal()
                onFailed("Couldn't start the Wi-Fi Direct room in time. Try again or use your phone's own hotspot.")
            }
        }
        p2pTimeoutRunnable = timeout
        mainHandler.postDelayed(timeout, P2P_STARTUP_TIMEOUT_MS)

        fun checkGroupInfo() {
            if (generation.get() != token || p2pChannel !== channel) return
            if (!delivered && !createSucceeded) return
            try {
                manager.requestGroupInfo(channel) { group ->
                    mainHandler.post {
                        if (generation.get() != token) return@post
                        if (!delivered) {
                            if (group != null &&
                                shouldAcceptP2pGroup(
                                    createSucceeded = createSucceeded,
                                    isGroupOwner = group.isGroupOwner,
                                    actualSsid = group.networkName,
                                    expectedSsid = networkName,
                                    passphrase = group.passphrase
                                )
                            ) {
                                delivered = true
                                p2pGroupActive = true
                                clearP2pRunnables()
                                releaseMulticastLock()
                                val p2pIp = findP2pGroupOwnerAddress()?.hostAddress.orEmpty()
                                onStarted(
                                    HotspotCredentials(
                                        ssid = group.networkName,
                                        passphrase = group.passphrase,
                                        hostIp = p2pIp,
                                        isManualHotspot = false
                                    )
                                )
                            }
                        } else if (group == null && !stoppedNotified) {
                            stoppedNotified = true
                            p2pGroupActive = false
                            stopInternal()
                            onStopped()
                        }
                    }
                }
            } catch (_: SecurityException) {
                if (generation.get() == token && !delivered) {
                    stopInternal()
                    onFailed("Allow Nearby Wi-Fi permission so hoco can start a local room.")
                }
            } catch (t: Throwable) {
                if (generation.get() == token && !delivered) {
                    stopInternal()
                    onFailed("Couldn't start room: ${t.message ?: "unknown error"}")
                }
            }
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (generation.get() != token) return
                when (intent?.action) {
                    WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                        checkGroupInfo()
                    }
                    WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                        val p2pState = intent.getIntExtra(
                            WifiP2pManager.EXTRA_WIFI_STATE,
                            WifiP2pManager.WIFI_P2P_STATE_ENABLED
                        )
                        if (p2pState == WifiP2pManager.WIFI_P2P_STATE_DISABLED) {
                            if (delivered && !stoppedNotified) {
                                stoppedNotified = true
                                p2pGroupActive = false
                                stopInternal()
                                onStopped()
                            } else if (!delivered) {
                                stopInternal()
                                onFailed("Turn on Wi-Fi first so hoco can start your room.")
                            }
                        }
                    }
                }
            }
        }

        fun scheduleStartupPolling() {
            for (r in p2pScheduledRunnables) {
                mainHandler.removeCallbacks(r)
            }
            p2pScheduledRunnables.clear()
            val pollDelays = longArrayOf(200L, 600L, 1_200L, 2_200L)
            for (delay in pollDelays) {
                val r = Runnable {
                    if (generation.get() == token && !delivered) {
                        checkGroupInfo()
                    }
                }
                p2pScheduledRunnables.add(r)
                mainHandler.postDelayed(r, delay)
            }
        }

        var createAttempted = false
        fun createCustomGroup() {
            if (createAttempted || generation.get() != token) return
            createAttempted = true

            val filter = IntentFilter().apply {
                addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            }
            p2pReceiver = receiver
            try {
                ContextCompat.registerReceiver(
                    appContext,
                    receiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
            } catch (t: Throwable) {
                p2pReceiver = null
                stopInternal()
                onFailed("Couldn't start room listener: ${t.message ?: "unknown error"}")
                return
            }

            try {
                val config = WifiP2pConfig.Builder()
                    .setNetworkName(networkName)
                    .setPassphrase(passphrase)
                    .enablePersistentMode(false)
                    .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_AUTO)
                    .build()

                // Mark active before createGroup so early leave or startup timeout still calls removeGroup.
                p2pGroupActive = true
                manager.createGroup(channel, config, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        mainHandler.post {
                            if (generation.get() != token) return@post
                            createSucceeded = true
                            scheduleStartupPolling()
                            checkGroupInfo()
                        }
                    }

                    override fun onFailure(reason: Int) {
                        mainHandler.post {
                            if (generation.get() != token) return@post
                            p2pGroupActive = false
                            stopInternal()
                            val message = when (reason) {
                                WifiP2pManager.P2P_UNSUPPORTED ->
                                    "This phone doesn't support custom Wi-Fi Direct rooms. Use your phone's own hotspot instead."
                                WifiP2pManager.BUSY ->
                                    "Wi-Fi Direct is busy right now. Wait a moment and try again."
                                else ->
                                    "Couldn't start custom room on this phone. Try using your phone's own hotspot."
                            }
                            onFailed(message)
                        }
                    }
                })
            } catch (_: SecurityException) {
                if (generation.get() == token) {
                    p2pGroupActive = false
                    stopInternal()
                    onFailed("Allow Nearby Wi-Fi permission so hoco can start a local room.")
                }
            } catch (t: Throwable) {
                if (generation.get() == token) {
                    p2pGroupActive = false
                    stopInternal()
                    onFailed("Couldn't start room: ${t.message ?: "unknown error"}")
                }
            }
        }

        // Clear any stale group first to avoid WifiP2pManager.BUSY; proceed regardless of result.
        try {
            manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    mainHandler.post { createCustomGroup() }
                }

                override fun onFailure(reason: Int) {
                    mainHandler.post { createCustomGroup() }
                }
            })
        } catch (_: Throwable) {
            createCustomGroup()
        }
    }

    @SuppressLint("MissingPermission")
    fun startLocalHotspot(
        onStarted: (HotspotCredentials) -> Unit,
        onStopped: () -> Unit,
        onFailed: (reason: String) -> Unit
    ) {
        val token = stopInternal()
        try {
            wifiManager.startLocalOnlyHotspot(
                object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                        if (generation.get() != token) {
                            try {
                                reservation.close()
                            } catch (_: Throwable) {
                            }
                            return
                        }
                        hotspotReservation = reservation
                        val creds = extractCredentials(reservation)
                        if (creds != null) {
                            onStarted(creds)
                        } else {
                            stop()
                            onFailed("Your phone started a hotspot, but didn't share its name or password.")
                        }
                    }

                    override fun onStopped() {
                        if (generation.get() != token) return
                        hotspotReservation = null
                        onStopped()
                    }

                    override fun onFailed(reason: Int) {
                        if (generation.get() != token) return
                        hotspotReservation = null
                        val message = when (reason) {
                            ERROR_TETHERING_DISALLOWED ->
                                "This phone blocked automatic hotspot. Turn on your phone's hotspot manually instead."
                            ERROR_INCOMPATIBLE_MODE ->
                                "Turn off mobile hotspot or Wi-Fi Direct first, then try again."
                            ERROR_NO_CHANNEL ->
                                "No Wi-Fi channel available right now. Wait a moment and try again."
                            else ->
                                "Couldn't start automatic hotspot on this phone. Try using your phone's own hotspot."
                        }
                        onFailed(message)
                    }
                },
                mainHandler
            )
        } catch (_: SecurityException) {
            if (generation.get() == token) {
                onFailed("Allow Nearby Wi-Fi permission so hoco can start a local room.")
            }
        } catch (t: Throwable) {
            if (generation.get() == token) {
                onFailed("Couldn't start automatic hotspot: ${t.message ?: "unknown error"}")
            }
        }
    }

    fun connectToHotspot(
        ssid: String,
        passphrase: String,
        onConnected: (network: Network, gatewayIp: InetAddress) -> Unit,
        onLost: () -> Unit,
        onFailed: (reason: String) -> Unit
    ) {
        val token = stopInternal()
        val cleanSsid = validateSsid(ssid)
        if (cleanSsid == null) {
            onFailed("Enter a valid room name (up to $MAX_SSID_BYTES characters).")
            return
        }
        val cleanPass = validatePassphrase(passphrase)
        if (cleanPass == null) {
            onFailed("Password must be 8–63 standard keyboard characters.")
            return
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            onFailed(
                "On Android 9 and older, join \"$cleanSsid\" in Wi-Fi Settings first, then tap \"Connect directly\"."
            )
            return
        }

        val callback = object : ConnectivityManager.NetworkCallback() {
            private var delivered = false
            private var activeNetwork: Network? = null

            private fun tryDeliver(network: Network, props: LinkProperties?) {
                if (delivered || generation.get() != token) return
                val gateway = extractGateway(props) ?: return
                delivered = true
                clearDhcpTimeout()
                onConnected(network, gateway)
            }

            override fun onAvailable(network: Network) {
                mainHandler.post {
                    if (generation.get() != token) return@post
                    activeNetwork = network
                    tryDeliver(network, connectivityManager.getLinkProperties(network))
                    if (!delivered) {
                        clearDhcpTimeout()
                        val timeout = Runnable {
                            if (!delivered && generation.get() == token) {
                                stopInternal()
                                onFailed("Connected to Wi-Fi, couldn't find the host. Keep both phones close and try \"Connect directly\".")
                            }
                        }
                        dhcpTimeoutRunnable = timeout
                        mainHandler.postDelayed(timeout, DHCP_WAIT_TIMEOUT_MS)
                    }
                }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                mainHandler.post {
                    if (generation.get() != token) return@post
                    if (activeNetwork == null || activeNetwork == network) {
                        tryDeliver(network, linkProperties)
                    }
                }
            }

            override fun onUnavailable() {
                mainHandler.post {
                    if (generation.get() != token) return@post
                    stopInternal()
                    onFailed("Couldn't join \"$cleanSsid\". Check the name and password, and keep phones close.")
                }
            }

            override fun onLost(network: Network) {
                mainHandler.post {
                    if (generation.get() != token) return@post
                    clearDhcpTimeout()
                    if (delivered) {
                        delivered = false
                        onLost()
                    }
                }
            }
        }

        networkCallback = callback
        try {
            val specifier = WifiNetworkSpecifier.Builder()
                .setSsid(cleanSsid)
                .setWpa2Passphrase(cleanPass)
                .build()

            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specifier)
                .build()

            connectivityManager.requestNetwork(request, callback, 25_000)
        } catch (t: Throwable) {
            networkCallback = null
            if (generation.get() == token) {
                onFailed("Couldn't connect to Wi-Fi room: ${t.message ?: "unknown error"}")
            }
        }
    }

    data class WifiLanInfo(
        val network: Network,
        val localIp: String,
        val broadcastAddress: InetAddress?,
        val gatewayAddress: InetAddress?
    )

    /**
     * Finds the active Wi-Fi network's local IPv4, subnet broadcast, and gateway.
     * Used for zero-data Shared Wi-Fi rooms and direct hotspot fallback.
     */
    @Suppress("DEPRECATION")
    fun findCurrentWifiLanInfo(): WifiLanInfo? {
        val networks = connectivityManager.allNetworks
        var fallback: WifiLanInfo? = null
        for (network in networks) {
            val caps = connectivityManager.getNetworkCapabilities(network) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            val props = connectivityManager.getLinkProperties(network) ?: continue
            val ipv4Link = props.linkAddresses
                .firstOrNull { it.address is Inet4Address && !it.address.isLoopbackAddress }
            val gw = extractGateway(props)
            val localAddr = ipv4Link?.address as? Inet4Address
            if (localAddr != null) {
                val info = WifiLanInfo(
                    network = network,
                    localIp = localAddr.hostAddress.orEmpty(),
                    broadcastAddress = computeBroadcastAddress(localAddr.address, ipv4Link.prefixLength),
                    gatewayAddress = gw
                )
                if (gw != null) return info
                if (fallback == null) fallback = info
            } else if (gw != null && fallback == null) {
                fallback = WifiLanInfo(
                    network = network,
                    localIp = "",
                    broadcastAddress = null,
                    gatewayAddress = gw
                )
            }
        }
        return fallback
    }

    /**
     * Finds the local IPv4 address of an active Wi-Fi Direct group interface (e.g., p2p-wlan0-0)
     * so Private Hotspot UDP sockets bind only to the P2P interface instead of the host's main Wi-Fi.
     */
    fun findP2pGroupOwnerAddress(): InetAddress? {
        return try {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return null
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                val name = iface.name.orEmpty().lowercase()
                if (!name.startsWith("p2p") || !iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr
                    }
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    fun acquireMulticastLock() {
        if (multicastLock?.isHeld == true) return
        try {
            val lock = multicastLock ?: wifiManager.createMulticastLock("hoco-lan-discovery").apply {
                setReferenceCounted(false)
            }.also { multicastLock = it }
            lock.acquire()
        } catch (_: Throwable) {
            // Best-effort; direct Host IP fallback still works without multicast lock.
        }
    }

    private fun releaseMulticastLock() {
        try {
            multicastLock?.let { if (it.isHeld) it.release() }
        } catch (_: Throwable) {
        }
    }

    fun stop() {
        stopInternal()
    }

    private fun stopInternal(): Int {
        val token = generation.incrementAndGet()
        clearDhcpTimeout()

        networkCallback?.let { cb ->
            try {
                connectivityManager.unregisterNetworkCallback(cb)
            } catch (_: Throwable) {
            }
        }
        networkCallback = null

        hotspotReservation?.let { res ->
            try {
                res.close()
            } catch (_: Throwable) {
            }
        }
        hotspotReservation = null

        clearP2pRunnables()
        releaseMulticastLock()

        p2pReceiver?.let { receiver ->
            try {
                appContext.unregisterReceiver(receiver)
            } catch (_: Throwable) {
            }
        }
        p2pReceiver = null

        val ch = p2pChannel
        val wasActive = p2pGroupActive
        p2pChannel = null
        p2pGroupActive = false
        if (ch != null) {
            val manager = p2pManager
            if (wasActive && manager != null) {
                try {
                    manager.removeGroup(ch, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() {
                            closeChannel(ch)
                        }

                        override fun onFailure(reason: Int) {
                            closeChannel(ch)
                        }
                    })
                } catch (_: Throwable) {
                    closeChannel(ch)
                }
            } else {
                closeChannel(ch)
            }
        }
        return token
    }

    private fun closeChannel(channel: WifiP2pManager.Channel) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            try {
                channel.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun clearP2pRunnables() {
        p2pTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        p2pTimeoutRunnable = null
        for (r in p2pScheduledRunnables) {
            mainHandler.removeCallbacks(r)
        }
        p2pScheduledRunnables.clear()
    }

    private fun clearDhcpTimeout() {
        dhcpTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        dhcpTimeoutRunnable = null
    }

    private fun extractGateway(props: LinkProperties?): InetAddress? {
        if (props == null) return null

        // Prefer the default IPv4 route gateway (works across OEM hotspot subnets).
        val defaultGateway = props.routes
            .firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
            ?.gateway
        if (defaultGateway != null && !defaultGateway.isAnyLocalAddress) {
            return defaultGateway
        }

        // Fallback: any IPv4 route gateway that isn't 0.0.0.0.
        val anyGateway = props.routes
            .firstOrNull { it.gateway is Inet4Address && !it.gateway!!.isAnyLocalAddress }
            ?.gateway
        if (anyGateway != null) return anyGateway

        // Last resort: derive .1 from the device's own IPv4 address on this Wi-Fi link.
        val localIpv4 = props.linkAddresses
            .mapNotNull { it.address as? Inet4Address }
            .firstOrNull { !it.isLoopbackAddress }
            ?: return null
        val bytes = localIpv4.address.clone()
        bytes[3] = 1
        return try {
            InetAddress.getByAddress(bytes)
        } catch (_: Throwable) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun extractCredentials(
        reservation: WifiManager.LocalOnlyHotspotReservation
    ): HotspotCredentials? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val config = reservation.softApConfiguration
            val ssid = config.ssid?.removeSurrounding("\"") ?: return null
            val pass = config.passphrase ?: return null
            HotspotCredentials(ssid = ssid, passphrase = pass, isManualHotspot = false)
        } else {
            val config = reservation.wifiConfiguration ?: return null
            val ssid = config.SSID?.removeSurrounding("\"") ?: return null
            val pass = config.preSharedKey?.removeSurrounding("\"") ?: return null
            HotspotCredentials(ssid = ssid, passphrase = pass, isManualHotspot = false)
        }
    }

    companion object {
        private const val DHCP_WAIT_TIMEOUT_MS = 5_000L
        private const val P2P_STARTUP_TIMEOUT_MS = 8_000L

        const val P2P_PREFIX = "DIRECT-hc-"
        const val MAX_SSID_BYTES = 32
        const val MAX_CUSTOM_NAME_BYTES = MAX_SSID_BYTES - P2P_PREFIX.length

        private val P2P_PREFIX_REGEX = Regex("^DIRECT-[A-Za-z0-9]{2}.+")

        fun validateSsid(rawSsid: String): String? {
            val trimmed = rawSsid.trim()
            if (trimmed.isEmpty() || trimmed.any { it == '\r' || it == '\n' || it == '\u0000' }) {
                return null
            }
            return if (trimmed.toByteArray(Charsets.UTF_8).size <= MAX_SSID_BYTES) trimmed else null
        }

        fun formatP2pNetworkName(rawName: String): String? {
            val trimmed = rawName.trim()
            if (trimmed.isEmpty() || trimmed.any { it == '\r' || it == '\n' || it == '\u0000' }) {
                return null
            }
            val candidate = if (P2P_PREFIX_REGEX.matches(trimmed)) trimmed else P2P_PREFIX + trimmed
            return if (candidate.toByteArray(Charsets.UTF_8).size <= MAX_SSID_BYTES) candidate else null
        }

        fun validatePassphrase(rawPassphrase: String): String? {
            val trimmed = rawPassphrase.trim()
            if (trimmed.length !in 8..63) return null
            return if (trimmed.all { it.code in 0x20..0x7E }) trimmed else null
        }

        internal fun shouldAcceptP2pGroup(
            createSucceeded: Boolean,
            isGroupOwner: Boolean,
            actualSsid: String?,
            expectedSsid: String,
            passphrase: String?
        ): Boolean = createSucceeded &&
            isGroupOwner &&
            actualSsid == expectedSsid &&
            !passphrase.isNullOrBlank()

        fun computeBroadcastAddress(ipv4Bytes: ByteArray, prefixLength: Int): InetAddress? {
            if (ipv4Bytes.size != 4 || prefixLength !in 0..32) return null
            val ip = ((ipv4Bytes[0].toInt() and 0xFF) shl 24) or
                ((ipv4Bytes[1].toInt() and 0xFF) shl 16) or
                ((ipv4Bytes[2].toInt() and 0xFF) shl 8) or
                (ipv4Bytes[3].toInt() and 0xFF)
            val mask = if (prefixLength == 0) 0 else (-1 shl (32 - prefixLength))
            val bcast = ip or mask.inv()
            val out = byteArrayOf(
                ((bcast ushr 24) and 0xFF).toByte(),
                ((bcast ushr 16) and 0xFF).toByte(),
                ((bcast ushr 8) and 0xFF).toByte(),
                (bcast and 0xFF).toByte()
            )
            return try {
                InetAddress.getByAddress(out)
            } catch (_: Throwable) {
                null
            }
        }
    }
}
