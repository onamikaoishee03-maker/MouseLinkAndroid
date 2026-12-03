package com.tuhinislam.mouselink.core.data

import com.tuhinislam.mouselink.core.protocol.WireJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

@Serializable
data class AppSettings(
    val themeMode: String = "system", // "system", "light", "dark"
    val deviceName: String = "",
    val autoReconnect: Boolean = true,
    val autoTrustLocalApp: Boolean = false,
    val wiredLanEnabled: Boolean = true,
    val preferWiredLan: Boolean = true,
    val clipboardSyncEnabled: Boolean = true,
    val clipboardSyncImages: Boolean = true,
    val maxClipboardImageMb: Int = 50,
    val duplicateHandling: String = "rename", // "rename", "overwrite", "skip"
    val downloadTreeUri: String = "",
    val trackpadSensitivity: Float = 1.15f,
    val naturalScroll: Boolean = true,
    val showTouchLoupe: Boolean = false,
    val defaultQualityPresetIndex: Int = 0
)

class SettingsRepository(private val settingDao: SettingDao) {
    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    suspend fun load() {
        val raw = settingDao.getValue(SETTINGS_KEY)
        if (!raw.isNullOrBlank()) {
            runCatching {
                _settings.value = WireJson.decodeFromString<AppSettings>(raw)
            }
        }
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        settingDao.setValue(SettingEntity(SETTINGS_KEY, WireJson.encodeToString(next)))
    }

    companion object {
        private const val SETTINGS_KEY = "app_settings_v1"
    }
}
