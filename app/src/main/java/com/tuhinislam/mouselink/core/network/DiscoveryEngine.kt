package com.tuhinislam.mouselink.core.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.tuhinislam.mouselink.core.crypto.DeviceIdentity
import com.tuhinislam.mouselink.core.data.DeviceRegistry
import com.tuhinislam.mouselink.core.data.SettingsRepository
import com.tuhinislam.mouselink.core.protocol.AdvertisedInterface
import com.tuhinislam.mouselink.core.protocol.DiscoveryBeacon
import com.tuhinislam.mouselink.core.protocol.ProtocolConstants
import com.tuhinislam.mouselink.core.protocol.WireJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.encodeToString
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets

class DiscoveryEngine(
    private val context: Context,
    private val identity: DeviceIdentity,
    private val deviceRegistry: DeviceRegistry,
    private val settingsRepo: SettingsRepository,
    private val probeHelloCallback: suspend (String, Int) -> Boolean
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var multicastLock: WifiManager.MulticastLock? = null
    private var listenerJob: Job? = null
    private var beaconJob: Job? = null
    private var listenSocket: MulticastSocket? = null

    private val nsdManager: NsdManager? = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val nsdResolveGate = Semaphore(1)

    private val joinedInterfaceIps = mutableSetOf<String>()
    private var lastIfaceSignature: String = ""

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _activeInterfaces = MutableStateFlow<List<LocalInterfaceInfo>>(emptyList())
    val activeInterfaces: StateFlow<List<LocalInterfaceInfo>> = _activeInterfaces.asStateFlow()

    @Volatile
    private var running = false

    fun start() {
        if (running) return
        running = true

        acquireMulticastLock()
        refreshInterfacesSnapshot()

        listenerJob = scope.launch { runUdpListener() }
        beaconJob = scope.launch { runBeaconLoop() }
        startNsd()
    }

    fun stop() {
        running = false
        listenerJob?.cancel()
        beaconJob?.cancel()
        runCatching { listenSocket?.close() }
        listenSocket = null
        joinedInterfaceIps.clear()
        stopNsd()
        releaseMulticastLock()
    }

    fun refreshInterfacesSnapshot(): List<LocalInterfaceInfo> {
        val cfg = settingsRepo.settings.value
        val list = NetworkUtils.enumerateLocalInterfaces(
            preferWired = cfg.preferWiredLan,
            includeWired = cfg.wiredLanEnabled
        )
        _activeInterfaces.value = list
        return list
    }

    private fun acquireMulticastLock() {
        runCatching {
            val wifiMgr = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wifiMgr != null) {
                val lock = wifiMgr.createMulticastLock("MouseLinkDiscoveryMulticast").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                multicastLock = lock
            }
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            multicastLock?.let {
                if (it.isHeld) it.release()
            }
        }
        multicastLock = null
    }

    private fun getEffectiveDeviceName(): String {
        return settingsRepo.settings.value.deviceName.takeIf { it.isNotBlank() } ?: identity.deviceName
    }

    private fun buildBeaconBytes(ifaces: List<LocalInterfaceInfo>): ByteArray {
        val beacon = DiscoveryBeacon(
            magic = ProtocolConstants.DISCOVERY_MAGIC,
            uuid = identity.deviceUuid,
            name = getEffectiveDeviceName(),
            fingerprint = identity.fingerprint,
            controlPort = ProtocolConstants.CONTROL_PORT,
            filePort = ProtocolConstants.FILE_PORT,
            os = "Android",
            interfaces = ifaces.map {
                AdvertisedInterface(ip = it.ip, type = it.linkType, speed = 0)
            },
            timestamp = System.currentTimeMillis() / 1000.0
        )
        return WireJson.encodeToString(beacon).toByteArray(StandardCharsets.UTF_8)
    }

    private fun joinMulticastOnActiveInterfaces(sock: MulticastSocket, ifaces: List<LocalInterfaceInfo>) {
        val mcastGroup = InetAddress.getByName(ProtocolConstants.MULTICAST_GROUP)
        for (iface in ifaces) {
            if (iface.ip in joinedInterfaceIps) continue
            val nif = iface.networkInterface ?: continue
            runCatching {
                sock.joinGroup(InetSocketAddress(mcastGroup, ProtocolConstants.DISCOVERY_PORT), nif)
                joinedInterfaceIps.add(iface.ip)
            }
        }
    }

    private suspend fun runUdpListener() {
        val sock = runCatching {
            MulticastSocket(null).apply {
                reuseAddress = true
                soTimeout = 1000
                bind(InetSocketAddress(ProtocolConstants.DISCOVERY_PORT))
            }
        }.getOrNull() ?: return

        listenSocket = sock
        runCatching {
            val mcastAddr = InetAddress.getByName(ProtocolConstants.MULTICAST_GROUP)
            @Suppress("DEPRECATION")
            sock.joinGroup(mcastAddr)
        }
        joinMulticastOnActiveInterfaces(sock, refreshInterfacesSnapshot())

        val buffer = ByteArray(4096)
        try {
            while (running && scope.isActive) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    sock.receive(packet)
                    val senderIp = packet.address?.hostAddress ?: continue
                    if (!NetworkUtils.isPrivateLocalIp(senderIp)) continue
                    val jsonText = String(packet.data, packet.offset, packet.length, StandardCharsets.UTF_8)
                    handleIncomingBeacon(jsonText, senderIp)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    if (!running) break
                }
            }
        } finally {
            runCatching { sock.close() }
            listenSocket = null
        }
    }

    private suspend fun handleIncomingBeacon(jsonText: String, senderIp: String) {
        val beacon = runCatching { WireJson.decodeFromString<DiscoveryBeacon>(jsonText) }.getOrNull() ?: return
        if (beacon.magic != ProtocolConstants.DISCOVERY_MAGIC) return
        if (beacon.uuid.isBlank() || beacon.uuid == identity.deviceUuid) return

        val inferredTransport = inferTransport(senderIp, beacon.interfaces)
        deviceRegistry.onDiscovered(
            uuid = beacon.uuid,
            name = beacon.name,
            ip = senderIp,
            controlPort = beacon.controlPort,
            filePort = beacon.filePort,
            fingerprint = beacon.fingerprint,
            osInfo = beacon.os.ifBlank { "Windows" },
            transport = inferredTransport
        )
    }

    private fun inferTransport(senderIp: String, advertised: List<AdvertisedInterface>): String {
        if (senderIp.startsWith("169.254.")) return "wired"
        val ifaces = _activeInterfaces.value
        for (iface in ifaces) {
            if (iface.linkType == "wired" && sameSubnetPrefix(senderIp, iface.ip, iface.prefixLength)) {
                return "wired"
            }
        }
        if (advertised.any { it.ip == senderIp && it.type == "wired" }) {
            return "wired"
        }
        return "wifi"
    }

    private fun sameSubnetPrefix(ipA: String, ipB: String, prefixLen: Int): Boolean {
        return runCatching {
            val a = InetAddress.getByName(ipA).address
            val b = InetAddress.getByName(ipB).address
            if (a.size != 4 || b.size != 4) return false
            val mask = if (prefixLen <= 0) 0 else (-1 shl (32 - prefixLen.coerceIn(1, 32)))
            val intA = ((a[0].toInt() and 0xFF) shl 24) or ((a[1].toInt() and 0xFF) shl 16) or
                ((a[2].toInt() and 0xFF) shl 8) or (a[3].toInt() and 0xFF)
            val intB = ((b[0].toInt() and 0xFF) shl 24) or ((b[1].toInt() and 0xFF) shl 16) or
                ((b[2].toInt() and 0xFF) shl 8) or (b[3].toInt() and 0xFF)
            (intA and mask) == (intB and mask)
        }.getOrDefault(false)
    }

    fun sendBroadcastBurst() {
        val ifaces = refreshInterfacesSnapshot()
        if (ifaces.isEmpty()) return
        val payload = buildBeaconBytes(ifaces)
        val mcastAddr = InetAddress.getByName(ProtocolConstants.MULTICAST_GROUP)
        val globalBcast = InetAddress.getByName("255.255.255.255")

        for (iface in ifaces) {
            runCatching {
                DatagramSocket(0, InetAddress.getByName(iface.ip)).use { sock ->
                    sock.broadcast = true
                    runCatching {
                        val bcastAddr = InetAddress.getByName(iface.broadcastIp)
                        sock.send(DatagramPacket(payload, payload.size, bcastAddr, ProtocolConstants.DISCOVERY_PORT))
                    }
                    if (iface.isLinkLocal) {
                        runCatching {
                            val linkLocalBcast = InetAddress.getByName("169.254.255.255")
                            sock.send(DatagramPacket(payload, payload.size, linkLocalBcast, ProtocolConstants.DISCOVERY_PORT))
                        }
                    }
                    runCatching {
                        sock.send(DatagramPacket(payload, payload.size, globalBcast, ProtocolConstants.DISCOVERY_PORT))
                    }
                }
            }
            runCatching {
                MulticastSocket().use { ms ->
                    iface.networkInterface?.let { ms.networkInterface = it }
                    ms.timeToLive = 2
                    ms.send(DatagramPacket(payload, payload.size, mcastAddr, ProtocolConstants.DISCOVERY_PORT))
                }
            }
        }
    }

    private suspend fun runBeaconLoop() {
        while (running && scope.isActive) {
            runCatching {
                val ifaces = refreshInterfacesSnapshot()
                val sig = ifaces.joinToString("|") { "${it.ip}:${it.linkType}" }
                if (sig != lastIfaceSignature) {
                    lastIfaceSignature = sig
                    listenSocket?.let { joinMulticastOnActiveInterfaces(it, ifaces) }
                    stopNsd()
                    startNsd()
                }
                sendBroadcastBurst()
            }
            delay(ProtocolConstants.DISCOVERY_INTERVAL_MS)
        }
    }

    suspend fun scanNearbyActive(): Int {
        if (_isScanning.value) return 0
        _isScanning.value = true
        return try {
            sendBroadcastBurst()
            val ifaces = refreshInterfacesSnapshot()
            val localIps = ifaces.map { it.ip }.toSet()
            val candidates = LinkedHashSet<String>()

            // 1. Read ARP cache if exposed on this Android build (great for 169.254.x.x wired LAN)
            for (arpIp in readArpNeighbors()) {
                if (arpIp !in localIps && NetworkUtils.isPrivateLocalIp(arpIp)) {
                    candidates.add(arpIp)
                }
            }

            // 2. Sweep local /24 subnets around active Wi-Fi & USB-Ethernet adapters
            for (iface in ifaces) {
                for (host in NetworkUtils.enumerateSubnetHosts24(iface.ip)) {
                    if (host !in localIps) {
                        candidates.add(host)
                    }
                }
            }

            var found = 0
            val gate = Semaphore(32)
            coroutineScope {
                val results = candidates.map { candidateIp ->
                    async(Dispatchers.IO) {
                        gate.withPermit {
                            val portOpen = runCatching {
                                Socket().use { s ->
                                    s.connect(InetSocketAddress(candidateIp, ProtocolConstants.CONTROL_PORT), 280)
                                    true
                                }
                            }.getOrDefault(false)
                            if (portOpen) {
                                probeHelloCallback(candidateIp, ProtocolConstants.CONTROL_PORT)
                            } else {
                                false
                            }
                        }
                    }
                }.awaitAll()
                found = results.count { it }
            }
            found
        } finally {
            _isScanning.value = false
        }
    }

    private fun readArpNeighbors(): List<String> {
        val result = mutableListOf<String>()
        runCatching {
            val file = File("/proc/net/arp")
            if (!file.exists() || !file.canRead()) return emptyList()
            file.readLines().drop(1).forEach { line ->
                val ip = line.trim().split(Regex("\\s+")).firstOrNull() ?: return@forEach
                if (NetworkUtils.isPrivateLocalIp(ip) && !ip.endsWith(".255")) {
                    result.add(ip)
                }
            }
        }
        return result
    }

    @Suppress("DEPRECATION")
    private fun startNsd() {
        val mgr = nsdManager ?: return
        runCatching {
            val regInfo = NsdServiceInfo().apply {
                serviceName = "${getEffectiveDeviceName()}-${identity.deviceUuid.take(6)}"
                serviceType = ProtocolConstants.MDNS_SERVICE_TYPE
                port = ProtocolConstants.CONTROL_PORT
                setAttribute("uuid", identity.deviceUuid)
                setAttribute("name", getEffectiveDeviceName())
                setAttribute("fingerprint", identity.fingerprint)
                setAttribute("file_port", ProtocolConstants.FILE_PORT.toString())
            }
            val regListener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            }
            registrationListener = regListener
            mgr.registerService(regInfo, NsdManager.PROTOCOL_DNS_SD, regListener)
        }

        runCatching {
            val discListener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) = Unit
                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    if (!serviceInfo.serviceType.contains("_flowlink")) return
                    scope.launch {
                        nsdResolveGate.withPermit {
                            runCatching {
                                mgr.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                                        val host = resolved.host as? Inet4Address ?: return
                                        val ip = host.hostAddress ?: return
                                        if (!NetworkUtils.isPrivateLocalIp(ip)) return
                                        val attrs = resolved.attributes
                                        val peerUuid = attrs["uuid"]?.toString(StandardCharsets.UTF_8) ?: return
                                        if (peerUuid == identity.deviceUuid) return
                                        val peerName = attrs["name"]?.toString(StandardCharsets.UTF_8) ?: resolved.serviceName
                                        val peerFp = attrs["fingerprint"]?.toString(StandardCharsets.UTF_8) ?: ""
                                        val fPort = attrs["file_port"]?.toString(StandardCharsets.UTF_8)?.toIntOrNull()
                                            ?: ProtocolConstants.FILE_PORT
                                        val cPort = if (resolved.port > 0) resolved.port else ProtocolConstants.CONTROL_PORT
                                        scope.launch {
                                            deviceRegistry.onDiscovered(
                                                uuid = peerUuid,
                                                name = peerName,
                                                ip = ip,
                                                controlPort = cPort,
                                                filePort = fPort,
                                                fingerprint = peerFp,
                                                osInfo = "Windows",
                                                transport = if (ip.startsWith("169.254.")) "wired" else null
                                            )
                                        }
                                    }
                                })
                            }
                            delay(150)
                        }
                    }
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
                override fun onDiscoveryStopped(serviceType: String) = Unit
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            }
            discoveryListener = discListener
            mgr.discoverServices(ProtocolConstants.MDNS_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discListener)
        }
    }

    @Suppress("DEPRECATION")
    private fun stopNsd() {
        val mgr = nsdManager ?: return
        registrationListener?.let { listener ->
            runCatching { mgr.unregisterService(listener) }
        }
        registrationListener = null
        discoveryListener?.let { listener ->
            runCatching { mgr.stopServiceDiscovery(listener) }
        }
        discoveryListener = null
    }
}
