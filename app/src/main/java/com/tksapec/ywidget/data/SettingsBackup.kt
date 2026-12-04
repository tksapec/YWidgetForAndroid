package com.tksapec.ywidget.data

import java.nio.charset.StandardCharsets
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class SettingsBackupDocument(
    val schemaVersion: Int = SETTINGS_BACKUP_SCHEMA_VERSION,
    val common: SettingsBackupProfile,
    val personalProfiles: List<SettingsBackupProfile> = emptyList(),
)

@Serializable
data class SettingsBackupProfile(
    val selectedCategories: List<String>,
    val displayCount: Int,
    val displayStyle: String,
    val launcherAppSlots: List<LauncherAppSlot>,
    val updateIntervalMinutes: Long,
    val weatherLocationMode: String,
    val fixedLocationQuery: String,
    val weatherForecastEnabled: Boolean,
    val rainAlertEnabled: Boolean,
    val newsManagementEnabled: Boolean,
    val newsUnreadOnly: Boolean,
    val newsIncludeKeywords: String,
    val newsExcludeKeywords: String,
    val economyModeEnabled: Boolean,
)

data class SettingsBackupExpectedScope(val incarnation: String?, val revision: Long)

internal fun settingsBackupChangeSummary(
    current: SettingsBackupProfile,
    restored: SettingsBackupProfile,
): List<String> = buildList {
    if (current.selectedCategories != restored.selectedCategories) add("カテゴリ: ${current.selectedCategories.joinToString()} → ${restored.selectedCategories.joinToString()}")
    if (current.displayCount != restored.displayCount) add("表示件数: ${current.displayCount} → ${restored.displayCount}")
    if (current.displayStyle != restored.displayStyle) add("表示スタイル: ${current.displayStyle} → ${restored.displayStyle}")
    if (current.updateIntervalMinutes != restored.updateIntervalMinutes) add("更新間隔: ${current.updateIntervalMinutes}分 → ${restored.updateIntervalMinutes}分")
    if (current.weatherLocationMode != restored.weatherLocationMode || current.fixedLocationQuery != restored.fixedLocationQuery) {
        add("天気地域: ${current.weatherLocationMode} ${current.fixedLocationQuery} → ${restored.weatherLocationMode} ${restored.fixedLocationQuery}")
    }
    if (current.weatherForecastEnabled != restored.weatherForecastEnabled) add("時間別・週間予報: ${current.weatherForecastEnabled} → ${restored.weatherForecastEnabled}")
    if (current.rainAlertEnabled != restored.rainAlertEnabled) add("雨予報: ${current.rainAlertEnabled} → ${restored.rainAlertEnabled}")
    if (current.newsManagementEnabled != restored.newsManagementEnabled || current.newsUnreadOnly != restored.newsUnreadOnly ||
        current.newsIncludeKeywords != restored.newsIncludeKeywords || current.newsExcludeKeywords != restored.newsExcludeKeywords) {
        add("ニュース管理・絞込条件が変更されます")
    }
    if (current.economyModeEnabled != restored.economyModeEnabled) add("節約モード: ${current.economyModeEnabled} → ${restored.economyModeEnabled}")
    if (current.launcherAppSlots != restored.launcherAppSlots) add("ランチャー登録が変更されます")
}

internal const val SETTINGS_BACKUP_SCHEMA_VERSION = 1
internal const val MAX_SETTINGS_BACKUP_BYTES = 256 * 1024
internal const val MAX_SETTINGS_BACKUP_PROFILES = 64

internal fun validateSettingsBackup(value: SettingsBackupDocument): Boolean =
    value.schemaVersion == SETTINGS_BACKUP_SCHEMA_VERSION &&
        value.personalProfiles.size <= MAX_SETTINGS_BACKUP_PROFILES &&
        isValidSettingsBackupProfile(value.common) &&
        value.personalProfiles.all(::isValidSettingsBackupProfile)

private fun isValidSettingsBackupProfile(profile: SettingsBackupProfile): Boolean {
    val categories = profile.selectedCategories.mapNotNull { name -> NewsCategory.entries.firstOrNull { it.name == name } }
    val locationMode = WeatherLocationMode.entries.any { it.name == profile.weatherLocationMode }
    return categories.isNotEmpty() && categories.size == profile.selectedCategories.size &&
        categories.distinct().size == categories.size &&
        profile.displayCount in 3..8 &&
        DisplayStyle.entries.any { it.name == profile.displayStyle } &&
        profile.launcherAppSlots.size == 3 &&
        profile.launcherAppSlots.map { it.slotIndex }.toSet() == setOf(0, 1, 2) &&
        profile.launcherAppSlots.all { slot ->
            slot.app?.let { app ->
                app.displayName.isNotBlank() && app.displayName.length <= 128 &&
                    app.packageName.isNotBlank() && app.packageName.length <= 256 &&
                    app.displayName.none(Char::isISOControl) && app.packageName.none(Char::isISOControl)
            } ?: true
        } &&
        profile.updateIntervalMinutes in SUPPORTED_UPDATE_INTERVALS &&
        locationMode && profile.fixedLocationQuery.length <= 256 &&
        profile.fixedLocationQuery.none(Char::isISOControl) &&
        (profile.weatherLocationMode != WeatherLocationMode.Fixed.name || profile.fixedLocationQuery.trim().isNotEmpty()) &&
        isValidNewsKeywordList(profile.newsIncludeKeywords) &&
        isValidNewsKeywordList(profile.newsExcludeKeywords)
}

internal fun encodeSettingsBackup(value: SettingsBackupDocument): String? {
    if (!validateSettingsBackup(value)) return null
    return runCatching { settingsBackupJson.encodeToString(value) }.getOrNull()
        ?.takeIf { it.toByteArray(StandardCharsets.UTF_8).size <= MAX_SETTINGS_BACKUP_BYTES }
}

internal fun decodeSettingsBackup(raw: String): SettingsBackupDocument? {
    if (raw.toByteArray(StandardCharsets.UTF_8).size > MAX_SETTINGS_BACKUP_BYTES) return null
    val decoded = runCatching { settingsBackupJson.decodeFromString<SettingsBackupDocument>(raw) }.getOrNull() ?: return null
    return decoded.takeIf(::validateSettingsBackup)
}

private val settingsBackupJson = Json {
    ignoreUnknownKeys = false
    encodeDefaults = true
    isLenient = false
}
