package com.tuhinislam.mouselink.core.network

import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.MessageDigest

data class LocalInterfaceInfo(
    val name: String,
    val ip: String,
    val prefixLength: Int,
    val broadcastIp: String,
    val linkType: String, // "wired" or "wifi"
    val isLinkLocal: Boolean,
    val networkInterface: NetworkInterface? = null
)

object NetworkUtils {
    private val VIRTUAL_OR_CELLULAR_KEYWORDS = listOf(
        "rmnet", "ccmni", "pdp", "wwan", "tun", "tap", "ppp", "veth",
        "docker", "virbr", "vmnet", "vbox", "tailscale", "zerotier", "wg", "nordlynx"
    )
    private val WIRED_KEYWORDS = listOf("eth", "usb", "rndis", "ncm", "ecm", "enx", "lan")
    private val WIFI_KEYWORDS = listOf("wlan", "wifi", "wl", "ap")

    fun isPrivateLocalIp(ip: String): Boolean {
        val trimmed = ip.trim()
        if (trimmed.isEmpty()) return false
        return try {
            val addr = InetAddress.getByName(trimmed)
            if (addr is Inet4Address) {
                addr.isSiteLocalAddress || addr.isLinkLocalAddress || addr.isLoopbackAddress
            } else {
                addr.isLinkLocalAddress || addr.isLoopbackAddress || addr.isSiteLocalAddress
            }
        } catch (_: Exception) {
            false
        }
    }

    fun classifyInterface(name: String, ip: String): String {
        val low = name.lowercase()
        if (VIRTUAL_OR_CELLULAR_KEYWORDS.any { low.contains(it) }) return "virtual"
        if (ip.startsWith("169.254.") || WIRED_KEYWORDS.any { low.contains(it) }) return "wired"
        if (WIFI_KEYWORDS.any { low.contains(it) }) return "wifi"
        return "wifi"
    }

    fun computeDirectedBroadcast(ipBytes: ByteArray, prefixLen: Int): String {
        if (ipBytes.size != 4) return "255.255.255.255"
        val mask = if (prefixLen <= 0) 0 else (-1 shl (32 - prefixLen.coerceIn(1, 32)))
        val ipInt = ((ipBytes[0].toInt() and 0xFF) shl 24) or
            ((ipBytes[1].toInt() and 0xFF) shl 16) or
            ((ipBytes[2].toInt() and 0xFF) shl 8) or
            (ipBytes[3].toInt() and 0xFF)
        val bcast = ipInt or mask.inv()
        return "${(bcast ushr 24) and 0xFF}.${(bcast ushr 16) and 0xFF}.${(bcast ushr 8) and 0xFF}.${bcast and 0xFF}"
    }

    fun enumerateSubnetHosts24(ip: String): List<String> {
        val parts = ip.split(".")
        if (parts.size != 4) return emptyList()
        val prefix = "${parts[0]}.${parts[1]}.${parts[2]}."
        val selfLast = parts[3].toIntOrNull()
        val hosts = ArrayList<String>(254)
        for (i in 1..254) {
            if (i != selfLast) {
                hosts.add(prefix + i)
            }
        }
        return hosts
    }

    fun enumerateLocalInterfaces(preferWired: Boolean = true, includeWired: Boolean = true): List<LocalInterfaceInfo> {
        val result = mutableListOf<LocalInterfaceInfo>()
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                val isUp = runCatching { nif.isUp && !nif.isLoopback }.getOrDefault(false)
                if (!isUp) continue

                for (ifAddr in nif.interfaceAddresses) {
                    val addr = ifAddr.address
                    if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                    val ip = addr.hostAddress ?: continue
                    val type = classifyInterface(nif.name, ip)
                    if (type == "virtual") continue
                    if (!includeWired && type == "wired") continue

                    val isApipa = ip.startsWith("169.254.")
                    val prefix = ifAddr.networkPrefixLength.toInt().let {
                        if (it in 1..32) it else if (isApipa) 16 else 24
                    }
                    val bcast = ifAddr.broadcast?.hostAddress ?: computeDirectedBroadcast(addr.address, prefix)
                    result.add(
                        LocalInterfaceInfo(
                            name = nif.name,
                            ip = ip,
                            prefixLength = prefix,
                            broadcastIp = bcast,
                            linkType = type,
                            isLinkLocal = isApipa,
                            networkInterface = nif
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }

        return result.sortedWith(
            compareBy<LocalInterfaceInfo>(
                {
                    if (preferWired) {
                        if (it.linkType == "wired") 0 else 1
                    } else {
                        if (it.linkType == "wifi") 0 else 1
                    }
                },
                { if (it.isLinkLocal) 1 else 0 },
                { it.ip }
            )
        )
    }

    fun sanitizeFilename(filename: String): String {
        val base = filename.replace("\\", "/").substringAfterLast('/')
        val clean = base.replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1f]"), "_").trim('.', ' ')
        if (clean.isEmpty()) return "flowlink_file"
        val reserved = setOf(
            "CON", "PRN", "AUX", "NUL",
            "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
        )
        val stem = clean.substringBefore('.').uppercase()
        return if (stem in reserved) "_$clean" else clean
    }

    fun isSafeSubpath(baseDir: File, targetFile: File): Boolean {
        return try {
            val baseCanon = baseDir.canonicalPath
            val targetCanon = targetFile.canonicalPath
            targetCanon == baseCanon || targetCanon.startsWith(baseCanon + File.separator)
        } catch (_: Exception) {
            false
        }
    }

    fun resolveDuplicateFile(targetFile: File, policy: String = "rename"): File? {
        if (!targetFile.exists() || policy == "overwrite") return targetFile
        if (policy == "skip") return null

        val parent = targetFile.parentFile ?: return targetFile
        val name = targetFile.name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var counter = 1
        while (true) {
            val candidate = File(parent, "$stem ($counter)$ext")
            if (!candidate.exists()) return candidate
            counter++
        }
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
