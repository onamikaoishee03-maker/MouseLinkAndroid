package com.tuhinislam.mouselink.core.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

object ProtocolConstants {
    const val DISCOVERY_PORT = 45355
    const val CONTROL_PORT = 45356
    const val FILE_PORT = 45357
    const val MULTICAST_GROUP = "239.255.60.60"
    const val DISCOVERY_MAGIC = "FLOWLINK_DISCOVERY_V1"
    const val MDNS_SERVICE_TYPE = "_flowlink._tcp."
    const val DEFAULT_CHUNK_SIZE = 1_048_576 // 1 MB
    const val MAX_BINARY_CLIPBOARD_BYTES = 50 * 1024 * 1024 + 1024
    const val MAX_AUTH_AGE_SECONDS = 30.0
    const val RSA_KEY_BITS = 2048
    const val RSA_PSS_MAX_SALT_LEN = 222 // Python cryptography PSS.MAX_LENGTH for RSA-2048 + SHA-256
    const val TLS_PROTOCOL = "TLSv1.3"
    const val DEVICE_OFFLINE_TIMEOUT_MS = 12_000L
    const val DISCOVERY_INTERVAL_MS = 2_000L
}

val WireJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    isLenient = true
    explicitNulls = false
}

@Serializable
data class AdvertisedInterface(
    val ip: String,
    val type: String = "wifi",
    val speed: Int = 0
)

@Serializable
data class DiscoveryBeacon(
    val magic: String = ProtocolConstants.DISCOVERY_MAGIC,
    val uuid: String,
    val name: String,
    val fingerprint: String,
    @SerialName("control_port") val controlPort: Int = ProtocolConstants.CONTROL_PORT,
    @SerialName("file_port") val filePort: Int = ProtocolConstants.FILE_PORT,
    val os: String = "Android",
    val interfaces: List<AdvertisedInterface> = emptyList(),
    val timestamp: Double = 0.0
)

@Serializable
data class HelloMessage(
    val action: String = "HELLO",
    val uuid: String,
    val name: String,
    val fingerprint: String = "",
    @SerialName("control_port") val controlPort: Int = ProtocolConstants.CONTROL_PORT,
    @SerialName("file_port") val filePort: Int = ProtocolConstants.FILE_PORT,
    val os: String = "Android"
)

@Serializable
data class PairRequestMessage(
    val action: String = "PAIR_REQUEST",
    val uuid: String,
    val name: String,
    val fingerprint: String,
    @SerialName("public_key_pem") val publicKeyPem: String,
    @SerialName("control_port") val controlPort: Int = ProtocolConstants.CONTROL_PORT,
    val pin: String
)

@Serializable
data class PairResponseMessage(
    val action: String = "PAIR_RESPONSE",
    val status: String,
    val uuid: String = "",
    val name: String = "",
    val fingerprint: String = "",
    @SerialName("public_key_pem") val publicKeyPem: String = "",
    val reason: String? = null
)

@Serializable
data class AuthToken(
    @SerialName("source_uuid") val sourceUuid: String,
    @SerialName("target_uuid") val targetUuid: String,
    val timestamp: Double,
    val nonce: String,
    val signature: String,
    @SerialName("public_key_pem") val publicKeyPem: String = ""
)

@Serializable
data class AuthRequestMessage(
    val action: String = "AUTH",
    val token: AuthToken
)

@Serializable
data class AuthResponseMessage(
    val action: String,
    val reason: String? = null
)

@Serializable
data class ScreenStreamOpenV2Request(
    val action: String = "SCREEN_STREAM_OPEN_V2",
    val quality: Int = 74,
    val fps: Int = 60,
    @SerialName("max_width") val maxWidth: Int = 1920,
    val bands: Int = 4
)

@Serializable
data class ScreenStreamOpenV1Request(
    val action: String = "SCREEN_STREAM_OPEN",
    val quality: Int = 74,
    val fps: Int = 60,
    @SerialName("max_width") val maxWidth: Int = 1920
)

@Serializable
data class InputEventMessage(
    val type: String = "input",
    val action: String,
    val dx: Int? = null,
    val dy: Int? = null,
    @SerialName("norm_x") val normX: Double? = null,
    @SerialName("norm_y") val normY: Double? = null,
    val button: String? = null,
    val down: Boolean? = null,
    val delta: Int? = null,
    val horizontal: Boolean? = null,
    val vk: Int? = null,
    val scan: Int? = null,
    val extended: Boolean? = null
)

@Serializable
data class ClipboardTextMessage(
    val type: String = "clipboard",
    val action: String = "sync",
    @SerialName("content_type") val contentType: String = "text",
    val data: String,
    @SerialName("source_uuid") val sourceUuid: String,
    @SerialName("source_name") val sourceName: String
)

@Serializable
data class ClipboardBinaryHeader(
    val type: String = "clipboard",
    val action: String = "sync_binary",
    @SerialName("content_type") val contentType: String = "image",
    @SerialName("byte_length") val byteLength: Int,
    val width: Int = 0,
    val height: Int = 0,
    val sha256: String,
    @SerialName("source_uuid") val sourceUuid: String,
    @SerialName("source_name") val sourceName: String
)

@Serializable
data class StatusReply(
    val status: String,
    @SerialName("resume_offset") val resumeOffset: Long = 0L,
    @SerialName("final_path") val finalPath: String? = null,
    val message: String? = null,
    val reason: String? = null
)

@Serializable
data class FileTransferMetadata(
    @SerialName("transfer_id") val transferId: String,
    @SerialName("batch_id") val batchId: String,
    @SerialName("batch_count") val batchCount: Int = 1,
    @SerialName("batch_total_bytes") val batchTotalBytes: Long = 0L,
    @SerialName("source_uuid") val sourceUuid: String,
    @SerialName("source_name") val sourceName: String,
    @SerialName("relative_path") val relativePath: String,
    @SerialName("file_size") val fileSize: Long,
    val sha256: String,
    @SerialName("chunk_size") val chunkSize: Int = ProtocolConstants.DEFAULT_CHUNK_SIZE,
    @SerialName("auth_token") val authToken: AuthToken? = null
)
