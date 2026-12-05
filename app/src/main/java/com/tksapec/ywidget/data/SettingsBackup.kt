package com.tksapec.ywidget.data

import java.nio.charset.StandardCharsets
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.tksapec.ywidget.network.checkJsonComplexity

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
    /** Null only for legacy v1 backups, which stored effective values without inheritance metadata. */
    val overrides: SettingsBackupOverrides? = null,
)

@Serializable
data class SettingsBackupOverrides(
    val updateIntervalMinutes: Long? = null,
    val weatherLocationMode: String? = null,
    val fixedLocationQuery: String? = null,
    val weatherForecastEnabled: Boolean? = null,
    val rainAlertEnabled: Boolean? = null,
    val newsManagementEnabled: Boolean? = null,
    val newsUnreadOnly: Boolean? = null,
    val newsIncludeKeywords: String? = null,
    val newsExcludeKeywords: String? = null,
)

data class SettingsBackupExpectedScope(val incarnation: String?, val revision: Long)
data class SettingsBackupCommonSnapshot(val revision: Long, val profile: SettingsBackupProfile)
data class SettingsBackupWidgetSnapshot(val scope: SettingsBackupExpectedScope, val profile: SettingsBackupProfile)
data class SettingsBackupPreviewSnapshot(
    val liveWidgetIds: Set<Int>,
    val common: SettingsBackupCommonSnapshot,
    val widgets: Map<Int, SettingsBackupWidgetSnapshot>,
)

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

internal fun settingsBackupInheritanceSummary(profile: SettingsBackupProfile): List<String> {
    val overrides = profile.overrides ?: return emptyList()
    return buildList {
        if (overrides.updateIntervalMinutes == null) add("更新間隔")
        if (overrides.weatherLocationMode == null) add("天気地域")
        if (overrides.fixedLocationQuery == null) add("固定地域検索語")
        if (overrides.weatherForecastEnabled == null) add("時間別・週間予報")
        if (overrides.rainAlertEnabled == null) add("雨予報")
        if (overrides.newsManagementEnabled == null) add("ニュース管理")
        if (overrides.newsUnreadOnly == null) add("未読のみ")
        if (overrides.newsIncludeKeywords == null) add("含む語")
        if (overrides.newsExcludeKeywords == null) add("除外語")
    }
}

internal const val SETTINGS_BACKUP_SCHEMA_VERSION = 2
internal const val LEGACY_SETTINGS_BACKUP_SCHEMA_VERSION = 1
internal const val MAX_SETTINGS_BACKUP_BYTES = 256 * 1024
internal const val MAX_SETTINGS_BACKUP_PROFILES = 64
internal const val MAX_SETTINGS_BACKUP_JSON_DEPTH = 16
// Current v2's largest legal document (64 profiles, 7 categories, 3 populated
// launcher slots per profile, and all 9 nullable overrides) contains 5,383
// key/value/container nodes under StrictBackupJsonStructure's counting rule.
// Keep a bounded margin while the independent 256 KiB byte and depth limits
// continue to constrain hostile input.
internal const val MAX_SETTINGS_BACKUP_JSON_ELEMENTS = 6144

internal fun validateSettingsBackup(value: SettingsBackupDocument): Boolean =
    value.schemaVersion in LEGACY_SETTINGS_BACKUP_SCHEMA_VERSION..SETTINGS_BACKUP_SCHEMA_VERSION &&
        value.personalProfiles.size <= MAX_SETTINGS_BACKUP_PROFILES &&
        (if (value.schemaVersion == LEGACY_SETTINGS_BACKUP_SCHEMA_VERSION) {
            value.common.overrides == null && value.personalProfiles.all { it.overrides == null }
        } else {
            value.common.overrides == null && value.personalProfiles.all { it.overrides != null }
        }) &&
        isValidSettingsBackupProfile(value.common) &&
        value.personalProfiles.all(::isValidSettingsBackupProfile) &&
        (value.schemaVersion == LEGACY_SETTINGS_BACKUP_SCHEMA_VERSION ||
            value.personalProfiles.all { isConsistentPersonalProfile(it, value.common) })

private fun isConsistentPersonalProfile(profile: SettingsBackupProfile, common: SettingsBackupProfile): Boolean {
    val overrides = profile.overrides ?: return false
    return profile.updateIntervalMinutes == (overrides.updateIntervalMinutes ?: common.updateIntervalMinutes) &&
        profile.weatherLocationMode == (overrides.weatherLocationMode ?: common.weatherLocationMode) &&
        profile.fixedLocationQuery == (overrides.fixedLocationQuery ?: common.fixedLocationQuery) &&
        profile.weatherForecastEnabled == (overrides.weatherForecastEnabled ?: common.weatherForecastEnabled) &&
        profile.rainAlertEnabled == (overrides.rainAlertEnabled ?: common.rainAlertEnabled) &&
        profile.newsManagementEnabled == (overrides.newsManagementEnabled ?: common.newsManagementEnabled) &&
        profile.newsUnreadOnly == (overrides.newsUnreadOnly ?: common.newsUnreadOnly) &&
        profile.newsIncludeKeywords == (overrides.newsIncludeKeywords ?: common.newsIncludeKeywords) &&
        profile.newsExcludeKeywords == (overrides.newsExcludeKeywords ?: common.newsExcludeKeywords) &&
        profile.economyModeEnabled == common.economyModeEnabled
}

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
        (profile.overrides?.updateIntervalMinutes == null || profile.overrides.updateIntervalMinutes in SUPPORTED_UPDATE_INTERVALS) &&
        locationMode && profile.fixedLocationQuery.length <= 256 &&
        profile.fixedLocationQuery.none(Char::isISOControl) &&
        (profile.overrides?.weatherLocationMode == null || WeatherLocationMode.entries.any { it.name == profile.overrides.weatherLocationMode }) &&
        (profile.overrides?.fixedLocationQuery == null ||
            profile.overrides.fixedLocationQuery.length <= 256 && profile.overrides.fixedLocationQuery.none(Char::isISOControl)) &&
        (profile.weatherLocationMode != WeatherLocationMode.Fixed.name || profile.fixedLocationQuery.trim().isNotEmpty()) &&
        isValidNewsKeywordList(profile.newsIncludeKeywords) &&
        isValidNewsKeywordList(profile.newsExcludeKeywords) &&
        (profile.overrides?.newsIncludeKeywords == null || isValidNewsKeywordList(profile.overrides.newsIncludeKeywords)) &&
        (profile.overrides?.newsExcludeKeywords == null || isValidNewsKeywordList(profile.overrides.newsExcludeKeywords))
}

internal fun encodeSettingsBackup(value: SettingsBackupDocument): String? {
    if (!validateSettingsBackup(value)) return null
    return runCatching { settingsBackupJson.encodeToString(value) }.getOrNull()
        ?.takeIf { it.toByteArray(StandardCharsets.UTF_8).size <= MAX_SETTINGS_BACKUP_BYTES }
}

internal fun decodeSettingsBackup(raw: String): SettingsBackupDocument? {
    if (raw.toByteArray(StandardCharsets.UTF_8).size > MAX_SETTINGS_BACKUP_BYTES) return null
    val decoded = runCatching {
        checkJsonComplexity(raw, MAX_SETTINGS_BACKUP_JSON_DEPTH, MAX_SETTINGS_BACKUP_JSON_ELEMENTS)
        if (!StrictBackupJsonStructure(raw).isValid()) return null
        settingsBackupJson.decodeFromString<SettingsBackupDocument>(raw)
    }.getOrNull() ?: return null
    return decoded.takeIf(::validateSettingsBackup)
}

internal fun decodeSettingsBackup(raw: ByteArray): SettingsBackupDocument? {
    if (raw.size > MAX_SETTINGS_BACKUP_BYTES) return null
    val text = runCatching {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(raw)).toString()
    }.getOrNull() ?: return null
    return decodeSettingsBackup(text)
}

internal fun readSettingsBackupBytes(input: InputStream): ByteArray? = runCatching {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var total = 0
    while (true) {
        val count = input.read(buffer)
        when {
            count < 0 -> break
            count == 0 -> {
                val value = input.read()
                if (value < 0) break
                if (total >= MAX_SETTINGS_BACKUP_BYTES) return null
                output.write(value)
                total++
            }
            else -> {
                if (count > MAX_SETTINGS_BACKUP_BYTES - total) return null
                output.write(buffer, 0, count)
                total += count
            }
        }
    }
    output.toByteArray()
}.getOrNull()

/** A small bounded JSON scanner that rejects duplicate object keys before kotlinx.serialization collapses them. */
private class StrictBackupJsonStructure(private val input: String) {
    private var position = 0
    private var elements = 0

    fun isValid(): Boolean = runCatching {
        skipWhitespace()
        readValue(0)
        skipWhitespace()
        position == input.length
    }.getOrDefault(false)

    private fun readValue(depth: Int) {
        countElement()
        skipWhitespace()
        when (peek()) {
            '{' -> readObject(depth + 1)
            '[' -> readArray(depth + 1)
            '"' -> readString()
            't' -> readLiteral("true")
            'f' -> readLiteral("false")
            'n' -> readLiteral("null")
            '-', in '0'..'9' -> readNumber()
            else -> error("invalid JSON")
        }
    }

    private fun readObject(depth: Int) {
        require(depth <= MAX_SETTINGS_BACKUP_JSON_DEPTH)
        position++
        skipWhitespace()
        if (consume('}')) return
        val keys = mutableSetOf<String>()
        while (true) {
            skipWhitespace()
            require(peek() == '"')
            countElement()
            val key = readString()
            require(keys.add(key))
            skipWhitespace()
            require(consume(':'))
            readValue(depth)
            skipWhitespace()
            if (consume('}')) return
            require(consume(','))
        }
    }

    private fun readArray(depth: Int) {
        require(depth <= MAX_SETTINGS_BACKUP_JSON_DEPTH)
        position++
        skipWhitespace()
        if (consume(']')) return
        while (true) {
            readValue(depth)
            skipWhitespace()
            if (consume(']')) return
            require(consume(','))
        }
    }

    private fun readString(): String {
        val start = position
        require(consume('"'))
        while (position < input.length) {
            val character = input[position++]
            when {
                character == '"' -> {
                    return settingsBackupJson.decodeFromString(input.substring(start, position))
                }
                character == '\\' -> {
                    require(position < input.length)
                    if (input[position++] == 'u') {
                        repeat(4) {
                            require(position < input.length && input[position].digitToIntOrNull(16) != null)
                            position++
                        }
                    }
                }
                character < ' ' -> error("invalid JSON string")
            }
        }
        error("unterminated JSON string")
    }

    private fun readLiteral(literal: String) {
        require(input.regionMatches(position, literal, 0, literal.length))
        position += literal.length
    }

    private fun readNumber() {
        val start = position
        while (position < input.length && input[position] !in charArrayOf(' ', '\t', '\r', '\n', ',', ']', '}')) position++
        require(NUMBER.matches(input.substring(start, position)))
    }

    private fun countElement() {
        elements++
        require(elements <= MAX_SETTINGS_BACKUP_JSON_ELEMENTS)
    }

    private fun skipWhitespace() {
        while (position < input.length && input[position] in charArrayOf(' ', '\t', '\r', '\n')) position++
    }

    private fun peek(): Char? = input.getOrNull(position)
    private fun consume(value: Char): Boolean = if (peek() == value) { position++; true } else false

    private companion object {
        val NUMBER = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")
    }
}

private val settingsBackupJson = Json {
    ignoreUnknownKeys = false
    encodeDefaults = true
    isLenient = false
}
