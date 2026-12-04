package com.tksapec.ywidget.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

sealed interface WidgetSettingsScope {
    data object Common : WidgetSettingsScope
    data class Instance(val appWidgetId: Int) : WidgetSettingsScope
}

data class WidgetNewsProfile(
    val appWidgetId: Int,
    val personalized: Boolean,
    val categories: Set<NewsCategory>,
)

@Serializable
data class WidgetInstanceConfigRecord(
    val appWidgetId: Int,
    val incarnation: String,
    val revision: Long,
    val enabled: Boolean,
    val selectedCategories: List<String>,
    val displayCount: Int,
    val displayStyle: String,
    val launcherAppSlots: List<LauncherAppSlot>,
)

@Serializable
data class WidgetInstanceConfigEnvelope(
    val schemaVersion: Int = WIDGET_INSTANCE_CONFIG_SCHEMA_VERSION,
    val records: List<WidgetInstanceConfigRecord> = emptyList(),
)

data class WidgetInstanceConfigRead(
    val envelope: WidgetInstanceConfigEnvelope,
    val writable: Boolean,
)

sealed interface WidgetConfigMutationResult {
    data class Saved(val record: WidgetInstanceConfigRecord) : WidgetConfigMutationResult
    data object InvalidWidgetId : WidgetConfigMutationResult
    data object InvalidOrUnknownStore : WidgetConfigMutationResult
    data object CapacityExceeded : WidgetConfigMutationResult
    data object RevisionConflict : WidgetConfigMutationResult
    data object MissingRecord : WidgetConfigMutationResult
    data object NotPersonalized : WidgetConfigMutationResult
}

internal fun decodeWidgetInstanceConfig(
    raw: String?,
    json: Json,
): WidgetInstanceConfigRead {
    if (raw.isNullOrBlank()) return WidgetInstanceConfigRead(WidgetInstanceConfigEnvelope(), writable = true)
    if (raw.toByteArray(Charsets.UTF_8).size > MAX_WIDGET_INSTANCE_CONFIG_BYTES) {
        return WidgetInstanceConfigRead(WidgetInstanceConfigEnvelope(), writable = false)
    }
    val envelope = runCatching { json.decodeFromString<WidgetInstanceConfigEnvelope>(raw) }.getOrNull()
        ?: return WidgetInstanceConfigRead(WidgetInstanceConfigEnvelope(), writable = false)
    if (!isValidWidgetInstanceConfig(envelope)) {
        return WidgetInstanceConfigRead(WidgetInstanceConfigEnvelope(), writable = false)
    }
    return WidgetInstanceConfigRead(envelope, writable = true)
}

internal fun encodeWidgetInstanceConfig(
    envelope: WidgetInstanceConfigEnvelope,
    json: Json,
): String? {
    if (!isValidWidgetInstanceConfig(envelope)) return null
    return runCatching { json.encodeToString(envelope) }
        .getOrNull()
        ?.takeIf { it.toByteArray(Charsets.UTF_8).size <= MAX_WIDGET_INSTANCE_CONFIG_BYTES }
}

internal fun isValidWidgetInstanceConfig(envelope: WidgetInstanceConfigEnvelope): Boolean {
    if (envelope.schemaVersion != WIDGET_INSTANCE_CONFIG_SCHEMA_VERSION) return false
    if (envelope.records.size > MAX_WIDGET_INSTANCE_RECORDS) return false
    if (envelope.records.map { it.appWidgetId }.distinct().size != envelope.records.size) return false
    return envelope.records.all { record ->
        record.appWidgetId > 0 &&
            record.incarnation.length in 8..64 &&
            record.revision >= 1L &&
            record.selectedCategories.isNotEmpty() &&
            record.selectedCategories.size <= NewsCategory.entries.size &&
            record.selectedCategories.distinct().size == record.selectedCategories.size &&
            record.selectedCategories.all { name -> NewsCategory.entries.any { it.name == name } } &&
            record.displayCount in 3..8 &&
            DisplayStyle.entries.any { it.name == record.displayStyle } &&
            validLauncherSlots(record.launcherAppSlots)
    }
}

private fun validLauncherSlots(slots: List<LauncherAppSlot>): Boolean {
    if (slots.size != 3 || slots.map { it.slotIndex }.toSet() != setOf(0, 1, 2)) return false
    return slots.all { slot ->
        slot.app?.let { app ->
            app.displayName.isNotBlank() && app.displayName.length <= MAX_WIDGET_CONFIG_TEXT_CHARS &&
                app.packageName.isNotBlank() && app.packageName.length <= MAX_WIDGET_CONFIG_TEXT_CHARS &&
                app.displayName.none(Char::isISOControl) && app.packageName.none(Char::isISOControl)
        } ?: true
    }
}

internal fun WidgetInstanceConfigRecord.toUserWidgetConfig(): UserWidgetConfig = UserWidgetConfig(
    selectedCategories = selectedCategories.mapNotNull { name -> NewsCategory.entries.firstOrNull { it.name == name } }.toSet(),
    displayCount = displayCount,
    displayStyle = DisplayStyle.fromName(displayStyle),
    launcherAppSlots = normalizeLauncherAppSlots(launcherAppSlots),
)

internal fun isValidUserWidgetConfig(config: UserWidgetConfig): Boolean =
    config.selectedCategories.isNotEmpty() && config.displayCount in 3..8 &&
        config.launcherAppSlots.size == 3 && config.launcherAppSlots.all { it.slotIndex in 0..2 }

internal fun nextWidgetConfigRevision(current: Long): Long = if (current == Long.MAX_VALUE) 1L else current + 1L

data class UserWidgetConfig(
    val selectedCategories: Set<NewsCategory>,
    val displayCount: Int,
    val displayStyle: DisplayStyle,
    val launcherAppSlots: List<LauncherAppSlot>,
)

internal const val WIDGET_INSTANCE_CONFIG_SCHEMA_VERSION = 1
internal const val MAX_WIDGET_INSTANCE_RECORDS = 64
internal const val MAX_WIDGET_INSTANCE_CONFIG_BYTES = 128 * 1024
private const val MAX_WIDGET_CONFIG_TEXT_CHARS = 256
