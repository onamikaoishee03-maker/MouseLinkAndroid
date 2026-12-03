package com.tuhinislam.mouselink.core.data

import com.tuhinislam.mouselink.core.protocol.ProtocolConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ManagedPeer(
    val entity: DeviceEntity,
    val isOnline: Boolean = false,
    val lastSeenWallMs: Long = 0L,
    val wiredIp: String? = null,
    val wiredLastSeenMs: Long = 0L,
    val wifiIp: String? = null,
    val wifiLastSeenMs: Long = 0L,
    val transportLabel: String = "Wi-Fi"
) {
    val statusText: String
        get() = when {
            entity.isBlocked -> "Blocked"
            isOnline && entity.isTrusted -> "Connected"
            isOnline -> "Ready to Pair"
            else -> "Offline"
        }
}

class DeviceRegistry(
    private val deviceDao: DeviceDao,
    private val settingsRepo: SettingsRepository,
    private val selfUuid: String
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val peersMap = LinkedHashMap<String, ManagedPeer>()

    private val _peers = MutableStateFlow<List<ManagedPeer>>(emptyList())
    val peers: StateFlow<List<ManagedPeer>> = _peers.asStateFlow()

    var onRouteChanged: ((String) -> Unit)? = null

    suspend fun initialize() {
        val persisted = deviceDao.getAll()
        mutex.withLock {
            peersMap.clear()
            for (entity in persisted) {
                if (entity.uuid != selfUuid) {
                    val isApipa = entity.ipAddress.startsWith("169.254.")
                    peersMap[entity.uuid] = ManagedPeer(
                        entity = entity,
                        isOnline = false,
                        wiredIp = if (isApipa) entity.ipAddress else null,
                        transportLabel = if (isApipa) "Wired LAN" else "Wi-Fi"
                    )
                }
            }
            emitPeersLocked()
        }

        scope.launch {
            while (isActive) {
                delay(2_500L)
                val now = System.currentTimeMillis()
                var changed = false
                mutex.withLock {
                    for ((uid, peer) in peersMap) {
                        if (peer.isOnline && (now - peer.lastSeenWallMs > ProtocolConstants.DEVICE_OFFLINE_TIMEOUT_MS)) {
                            peersMap[uid] = peer.copy(isOnline = false)
                            changed = true
                        }
                    }
                    if (changed) emitPeersLocked()
                }
            }
        }
    }

    suspend fun onDiscovered(
        uuid: String,
        name: String,
        ip: String,
        controlPort: Int = ProtocolConstants.CONTROL_PORT,
        filePort: Int = ProtocolConstants.FILE_PORT,
        fingerprint: String = "",
        publicKeyPem: String = "",
        osInfo: String = "Windows",
        transport: String? = null
    ) {
        if (uuid.isBlank() || uuid == selfUuid) return
        val now = System.currentTimeMillis()
        val resolvedTransport = transport ?: if (ip.startsWith("169.254.")) "wired" else "wifi"
        var routeChanged = false
        var uiChanged = false
        var toPersist: DeviceEntity? = null

        mutex.withLock {
            val existing = peersMap[uuid]
            if (existing != null) {
                val oldEntity = existing.entity
                val newWiredIp = if (resolvedTransport == "wired") ip else existing.wiredIp
                val newWiredTs = if (resolvedTransport == "wired") now else existing.wiredLastSeenMs
                val newWifiIp = if (resolvedTransport == "wifi") ip else existing.wifiIp
                val newWifiTs = if (resolvedTransport == "wifi") now else existing.wifiLastSeenMs

                val (bestIp, bestLabel) = selectBestIp(
                    wiredIp = newWiredIp,
                    wiredTs = newWiredTs,
                    wifiIp = newWifiIp,
                    wifiTs = newWifiTs,
                    fallbackIp = ip,
                    nowMs = now
                )
                routeChanged = oldEntity.ipAddress != bestIp

                val nextName = if (name.isNotBlank() && name != "Unknown") name else oldEntity.name
                val nextFp = fingerprint.ifBlank { oldEntity.fingerprint }
                val nextPub = publicKeyPem.ifBlank { oldEntity.publicKeyPem }
                val nextOs = osInfo.ifBlank { oldEntity.osInfo }

                val metadataChanged = !existing.isOnline ||
                    oldEntity.name != nextName ||
                    oldEntity.ipAddress != bestIp ||
                    oldEntity.port != controlPort ||
                    oldEntity.filePort != filePort ||
                    oldEntity.fingerprint != nextFp ||
                    oldEntity.publicKeyPem != nextPub ||
                    oldEntity.osInfo != nextOs ||
                    existing.transportLabel != bestLabel

                val shouldSaveDb = metadataChanged || (now - oldEntity.lastSeenEpoch >= 60_000L)
                val updatedEntity = oldEntity.copy(
                    name = nextName,
                    fingerprint = nextFp,
                    publicKeyPem = nextPub,
                    ipAddress = bestIp,
                    port = controlPort,
                    filePort = filePort,
                    osInfo = nextOs,
                    lastSeenEpoch = if (shouldSaveDb) now else oldEntity.lastSeenEpoch
                )
                peersMap[uuid] = existing.copy(
                    entity = updatedEntity,
                    isOnline = true,
                    lastSeenWallMs = now,
                    wiredIp = newWiredIp,
                    wiredLastSeenMs = newWiredTs,
                    wifiIp = newWifiIp,
                    wifiLastSeenMs = newWifiTs,
                    transportLabel = bestLabel
                )
                if (shouldSaveDb) toPersist = updatedEntity
                if (metadataChanged) {
                    uiChanged = true
                    emitPeersLocked()
                }
            } else {
                val entity = DeviceEntity(
                    uuid = uuid,
                    name = name.ifBlank { "Mouse Link PC" },
                    publicKeyPem = publicKeyPem,
                    fingerprint = fingerprint,
                    ipAddress = ip,
                    port = controlPort,
                    filePort = filePort,
                    osInfo = osInfo.ifBlank { "Windows" },
                    isTrusted = false,
                    isBlocked = false,
                    autoAcceptFiles = false,
                    lastSeenEpoch = now,
                    createdAtEpoch = now
                )
                val isWired = resolvedTransport == "wired"
                peersMap[uuid] = ManagedPeer(
                    entity = entity,
                    isOnline = true,
                    lastSeenWallMs = now,
                    wiredIp = if (isWired) ip else null,
                    wiredLastSeenMs = if (isWired) now else 0L,
                    wifiIp = if (!isWired) ip else null,
                    wifiLastSeenMs = if (!isWired) now else 0L,
                    transportLabel = if (isWired) "Wired LAN" else "Wi-Fi"
                )
                toPersist = entity
                uiChanged = true
                emitPeersLocked()
            }
        }
        if (toPersist != null) {
            deviceDao.upsert(toPersist!!)
        }
        if (routeChanged) {
            onRouteChanged?.invoke(uuid)
        }
    }

    suspend fun markSeen(uuid: String, ip: String? = null) {
        if (uuid.isBlank() || uuid == selfUuid) return
        val now = System.currentTimeMillis()
        var routeChanged = false
        var updatedToSave: DeviceEntity? = null

        mutex.withLock {
            val existing = peersMap[uuid] ?: return
            var nextWiredIp = existing.wiredIp
            var nextWiredTs = existing.wiredLastSeenMs
            var nextWifiIp = existing.wifiIp
            var nextWifiTs = existing.wifiLastSeenMs
            var nextIp = existing.entity.ipAddress
            var nextLabel = existing.transportLabel

            if (!ip.isNullOrBlank()) {
                val isWired = ip.startsWith("169.254.") || existing.transportLabel == "Wired LAN"
                if (ip.startsWith("169.254.") || isWired) {
                    nextWiredIp = ip
                    nextWiredTs = now
                } else {
                    nextWifiIp = ip
                    nextWifiTs = now
                }
                val (bestIp, bestLabel) = selectBestIp(nextWiredIp, nextWiredTs, nextWifiIp, nextWifiTs, ip, now)
                routeChanged = bestIp != nextIp
                nextIp = bestIp
                nextLabel = bestLabel
            }

            val uiChanged = !existing.isOnline || routeChanged || nextLabel != existing.transportLabel
            val shouldSaveDb = uiChanged || (now - existing.entity.lastSeenEpoch >= 60_000L)
            val entity = existing.entity.copy(
                ipAddress = nextIp,
                lastSeenEpoch = if (shouldSaveDb) now else existing.entity.lastSeenEpoch
            )
            peersMap[uuid] = existing.copy(
                entity = entity,
                isOnline = true,
                lastSeenWallMs = now,
                wiredIp = nextWiredIp,
                wiredLastSeenMs = nextWiredTs,
                wifiIp = nextWifiIp,
                wifiLastSeenMs = nextWifiTs,
                transportLabel = nextLabel
            )
            if (shouldSaveDb) updatedToSave = entity
            if (uiChanged) emitPeersLocked()
        }

        if (updatedToSave != null) {
            deviceDao.upsert(updatedToSave!!)
        }
        if (routeChanged) {
            onRouteChanged?.invoke(uuid)
        }
    }

    suspend fun refreshTransportPreferences() {
        val now = System.currentTimeMillis()
        val routeChangedUuids = mutableListOf<String>()
        val toPersist = mutableListOf<DeviceEntity>()

        mutex.withLock {
            for ((uid, peer) in peersMap) {
                val (bestIp, bestLabel) = selectBestIp(
                    peer.wiredIp,
                    peer.wiredLastSeenMs,
                    peer.wifiIp,
                    peer.wifiLastSeenMs,
                    peer.entity.ipAddress,
                    now
                )
                if (bestIp != peer.entity.ipAddress || bestLabel != peer.transportLabel) {
                    if (bestIp != peer.entity.ipAddress) routeChangedUuids.add(uid)
                    val updatedEntity = peer.entity.copy(ipAddress = bestIp)
                    peersMap[uid] = peer.copy(entity = updatedEntity, transportLabel = bestLabel)
                    toPersist.add(updatedEntity)
                }
            }
            if (toPersist.isNotEmpty()) emitPeersLocked()
        }

        for (e in toPersist) {
            deviceDao.upsert(e)
        }
        for (uid in routeChangedUuids) {
            onRouteChanged?.invoke(uid)
        }
    }

    private fun selectBestIp(
        wiredIp: String?,
        wiredTs: Long,
        wifiIp: String?,
        wifiTs: Long,
        fallbackIp: String,
        nowMs: Long
    ): Pair<String, String> {
        val cfg = settingsRepo.settings.value
        val wiredFresh = cfg.wiredLanEnabled && !wiredIp.isNullOrBlank() && (nowMs - wiredTs < 15_000L)
        val wifiFresh = !wifiIp.isNullOrBlank() && (nowMs - wifiTs < 15_000L)

        if (wiredFresh && (cfg.preferWiredLan || !wifiFresh)) {
            return wiredIp!! to "Wired LAN"
        }
        if (wifiFresh) {
            return wifiIp!! to "Wi-Fi"
        }
        if (cfg.wiredLanEnabled && !wiredIp.isNullOrBlank()) {
            return wiredIp to "Wired LAN"
        }
        return fallbackIp to if (fallbackIp.startsWith("169.254.")) "Wired LAN" else "Wi-Fi"
    }

    suspend fun getPeer(uuid: String): ManagedPeer? = mutex.withLock { peersMap[uuid] }

    suspend fun getTrustedPeers(): List<ManagedPeer> = mutex.withLock {
        peersMap.values.filter { it.entity.isTrusted && !it.entity.isBlocked }
    }

    suspend fun getOnlineTrustedPeers(): List<ManagedPeer> = mutex.withLock {
        peersMap.values.filter { it.isOnline && it.entity.isTrusted && !it.entity.isBlocked }
    }

    suspend fun setTrusted(uuid: String, trusted: Boolean, publicKeyPem: String? = null) {
        val now = System.currentTimeMillis()
        var toSave: DeviceEntity? = null
        mutex.withLock {
            val peer = peersMap[uuid] ?: return
            val updated = peer.entity.copy(
                isTrusted = trusted,
                publicKeyPem = publicKeyPem?.takeIf { it.isNotBlank() } ?: peer.entity.publicKeyPem,
                lastSeenEpoch = now
            )
            peersMap[uuid] = peer.copy(entity = updated, isOnline = true, lastSeenWallMs = now)
            toSave = updated
            emitPeersLocked()
        }
        if (toSave != null) deviceDao.upsert(toSave!!)
    }

    suspend fun setAutoAcceptFiles(uuid: String, autoAccept: Boolean) {
        mutex.withLock {
            val peer = peersMap[uuid] ?: return
            peersMap[uuid] = peer.copy(entity = peer.entity.copy(autoAcceptFiles = autoAccept))
            emitPeersLocked()
        }
        deviceDao.setAutoAcceptFiles(uuid, autoAccept)
    }

    suspend fun renamePeer(uuid: String, newName: String) {
        var toSave: DeviceEntity? = null
        mutex.withLock {
            val peer = peersMap[uuid] ?: return
            val updated = peer.entity.copy(name = newName.trim())
            peersMap[uuid] = peer.copy(entity = updated)
            toSave = updated
            emitPeersLocked()
        }
        if (toSave != null) deviceDao.upsert(toSave!!)
    }

    suspend fun removePeer(uuid: String) {
        mutex.withLock {
            peersMap.remove(uuid)
            emitPeersLocked()
        }
        deviceDao.deleteByUuid(uuid)
    }

    private fun emitPeersLocked() {
        // Stable deterministic sort: NEVER sort by lastSeenEpoch (which flips order every 2s beacon)
        _peers.value = peersMap.values.sortedWith(
            compareByDescending<ManagedPeer> { it.isOnline && it.entity.isTrusted }
                .thenByDescending { it.isOnline }
                .thenByDescending { it.entity.isTrusted }
                .thenBy { it.entity.name.lowercase() }
                .thenBy { it.entity.uuid }
        )
    }
}
