package com.tksapec.ywidget.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class NewsCategoryCacheRecord(
    val categoryName: String,
    val items: List<NewsItem>,
    val successAtMillis: Long = 0L,
    val lastAttemptAtMillis: Long = 0L,
    val lastError: String? = null,
    val retryPending: Boolean = false,
    val unresolvedFailure: Boolean = false,
    val refreshing: Boolean = false,
    val refreshGeneration: Long? = null,
)

@Serializable
data class NewsCategoryCacheEnvelope(
    val schemaVersion: Int = NEWS_CATEGORY_CACHE_SCHEMA_VERSION,
    val records: List<NewsCategoryCacheRecord> = emptyList(),
)

data class NewsCategoryCacheRead(
    val envelope: NewsCategoryCacheEnvelope,
    val writable: Boolean,
)

data class NewsCategoryFetchUpdate(
    val category: NewsCategory,
    val items: List<NewsItem>?,
    val updatedAtMillis: Long,
    val retryPending: Boolean,
    val unresolvedFailure: Boolean,
)

internal fun decodeNewsCategoryCache(
    raw: String?,
    legacyNews: List<NewsItem>,
    json: Json,
): NewsCategoryCacheRead {
    if (raw == null) {
        return NewsCategoryCacheRead(migrateLegacyNewsCategoryCache(legacyNews), writable = true)
    }
    if (raw.toByteArray(Charsets.UTF_8).size > MAX_PERSISTED_NEWS_JSON_BYTES) {
        return NewsCategoryCacheRead(migrateLegacyNewsCategoryCache(legacyNews), writable = false)
    }
    if (raw.isBlank()) return NewsCategoryCacheRead(migrateLegacyNewsCategoryCache(legacyNews), writable = true)
    val envelope = runCatching { json.decodeFromString<NewsCategoryCacheEnvelope>(raw) }.getOrNull()
        ?: return NewsCategoryCacheRead(migrateLegacyNewsCategoryCache(legacyNews), writable = false)
    if (!isValidNewsCategoryCache(envelope)) {
        return NewsCategoryCacheRead(migrateLegacyNewsCategoryCache(legacyNews), writable = false)
    }
    return NewsCategoryCacheRead(envelope, writable = true)
}

internal fun encodeNewsCategoryCache(
    envelope: NewsCategoryCacheEnvelope,
    json: Json,
): String? {
    if (!isValidNewsCategoryCache(envelope)) return null
    return runCatching { json.encodeToString(envelope) }
        .getOrNull()
        ?.takeIf { it.toByteArray(Charsets.UTF_8).size <= MAX_PERSISTED_NEWS_JSON_BYTES }
}

internal fun isValidNewsCategoryCache(envelope: NewsCategoryCacheEnvelope): Boolean {
    if (envelope.schemaVersion != NEWS_CATEGORY_CACHE_SCHEMA_VERSION) return false
    if (envelope.records.size > NewsCategory.entries.size) return false
    if (envelope.records.map { it.categoryName }.distinct().size != envelope.records.size) return false
    if (envelope.records.sumOf { it.items.size } > MAX_PERSISTED_NEWS_ITEMS) return false
    return envelope.records.all { record ->
        NewsCategory.entries.any { it.name == record.categoryName } &&
            record.successAtMillis >= 0L &&
            record.lastAttemptAtMillis >= 0L &&
            (record.refreshGeneration == null || record.refreshGeneration >= 0L) &&
            record.items.size <= MAX_PERSISTED_NEWS_ITEMS &&
            record.items.all { item ->
                item.sourceCategoryName == record.categoryName &&
                    item.title.isNotBlank() &&
                    item.title.length <= 16 * 1024 &&
                    item.url.length <= 4 * 1024 &&
                    isAllowedExternalUrl(item.url)
            } &&
            (record.lastError == null || record.lastError == PARTIAL_NEWS_ERROR_MESSAGE || record.lastError == NEWS_CATEGORY_ERROR_MESSAGE)
    }
}

internal fun migrateLegacyNewsCategoryCache(legacyNews: List<NewsItem>): NewsCategoryCacheEnvelope {
    val records = NewsCategory.entries.mapNotNull { category ->
        val known = sanitizeNewsItems(legacyNews.filter { it.sourceCategoryName == category.name })
        known.takeIf { it.isNotEmpty() }?.let { items ->
            NewsCategoryCacheRecord(
                categoryName = category.name,
                items = items.map { it.copy(sourceCategoryName = category.name) },
                // The old cache had one timestamp for several categories. It cannot prove
                // when each category succeeded, so migration deliberately marks it stale.
                successAtMillis = 0L,
            )
        }
    }
    return boundNewsCategoryCache(NewsCategoryCacheEnvelope(records = records))
}

internal fun boundNewsCategoryCache(envelope: NewsCategoryCacheEnvelope): NewsCategoryCacheEnvelope {
    val input = envelope.records.associateBy { it.categoryName }
    val used = mutableMapOf<String, Int>()
    val selected = NewsCategory.entries.associate { it.name to mutableListOf<NewsItem>() }
    fun fits(): Boolean {
        val candidate = NewsCategoryCacheEnvelope(records = NewsCategory.entries.mapNotNull { category ->
            input[category.name]?.let { it.copy(items = selected.getValue(category.name).toList()) }
        })
        return selected.values.sumOf { it.size } <= MAX_PERSISTED_NEWS_ITEMS &&
            runCatching { cacheJson.encodeToString(candidate).toByteArray(Charsets.UTF_8).size <= MAX_PERSISTED_NEWS_JSON_BYTES }
                .getOrDefault(false)
    }
    var accepted = 0
    while (accepted < MAX_PERSISTED_NEWS_ITEMS) {
        var added = false
        for (category in NewsCategory.entries) {
            val record = input[category.name] ?: continue
            val next = used[category.name] ?: 0
            val item = record.items.getOrNull(next) ?: continue
            selected.getValue(category.name).add(item)
            if (!fits()) {
                selected.getValue(category.name).removeAt(selected.getValue(category.name).lastIndex)
                continue
            }
            used[category.name] = next + 1
            accepted++
            added = true
            if (accepted == MAX_PERSISTED_NEWS_ITEMS) break
        }
        if (!added) break
    }
    return NewsCategoryCacheEnvelope(
        records = NewsCategory.entries.mapNotNull { category ->
            input[category.name]?.let { record -> record.copy(items = selected.getValue(category.name).toList()) }
        },
    )
}

private val cacheJson = Json { encodeDefaults = true }

internal fun projectNewsForCategories(
    categories: Set<NewsCategory>,
    envelope: NewsCategoryCacheEnvelope,
    legacyNews: List<NewsItem>,
    includeUncategorizedLegacy: Boolean,
): List<NewsItem> {
    val cacheByName = envelope.records.associateBy { it.categoryName }
    val legacyByCategory = legacyNews.filter { it.sourceCategoryName != null }.groupBy { it.sourceCategoryName }
    val projection = mutableListOf<NewsItem>()
    for (category in NewsCategory.entries) {
        if (category !in categories) continue
        val current = cacheByName[category.name]?.items.orEmpty()
        val source = current.ifEmpty { legacyByCategory[category.name].orEmpty() }
        projection += source.map { it.copy(sourceCategoryName = category.name) }
    }
    if (includeUncategorizedLegacy) projection += legacyNews.filter { it.sourceCategoryName == null }
    return sanitizeNewsItems(projection.distinctBy { it.url })
}

internal fun planSharedNewsCategories(
    profiles: List<WidgetNewsProfile>,
    cache: NewsCategoryCacheEnvelope,
    legacyRetryCategories: Set<NewsCategory>,
    nowMillis: Long,
    intervalMinutes: Long,
    dueOnly: Boolean,
    retryAttempt: Boolean,
    interruptedLegacyRefresh: Boolean = false,
): Set<NewsCategory> {
    val effectiveCategories = profiles.flatMapTo(mutableSetOf()) { it.categories }
    if (effectiveCategories.isEmpty()) return emptySet()
    val cacheByCategory = cache.records.associateBy { NewsCategory.fromName(it.categoryName) }
    val retryable = effectiveCategories.filterTo(mutableSetOf()) { category ->
        category in legacyRetryCategories || cacheByCategory[category]?.retryPending == true || cacheByCategory[category]?.refreshing == true
    }
    if (retryAttempt) {
        return when {
            retryable.isNotEmpty() -> orderedNewsCategories(retryable).toSet()
            interruptedLegacyRefresh -> orderedNewsCategories(effectiveCategories).toSet()
            else -> emptySet()
        }
    }
    if (!dueOnly) return orderedNewsCategories(effectiveCategories).toSet()
    val due = effectiveCategories.filter { category ->
        val record = cacheByCategory[category]
        (category in legacyRetryCategories || record?.retryPending == true || record?.refreshing == true ||
            record == null || profiles.asSequence().filter { category in it.categories }.any { profile ->
                val lastAttempt = record.lastAttemptAtMillis.takeIf { it > 0L } ?: record.successAtMillis
                val freshnessMillis = effectiveUpdateIntervalMinutes(profile.intervalMinutes, profile.economyModeEnabled)
                    .coerceAtMost(Long.MAX_VALUE / 60_000L) * 60_000L
                lastAttempt <= 0L || lastAttempt > nowMillis || nowMillis - lastAttempt >= freshnessMillis
            })
    }
    return orderedNewsCategories(due.toSet()).toSet()
}

internal fun projectNewsStatusForCategories(
    categories: Set<NewsCategory>,
    envelope: NewsCategoryCacheEnvelope,
    legacyRetryCategories: Set<NewsCategory>,
    legacyFailureCategories: Set<NewsCategory>,
    legacyRefreshing: Boolean,
): NewsCategoryProjectionStatus {
    val records = envelope.records.associateBy { NewsCategory.fromName(it.categoryName) }
    val selected = orderedNewsCategories(categories)
    val refreshing = selected.any { records[it]?.refreshing == true } ||
        (envelope.records.isEmpty() && legacyRefreshing && selected.isNotEmpty())
    val retry = selected.filterTo(mutableSetOf()) { category ->
        records[category]?.retryPending ?: (category in legacyRetryCategories)
    }
    val failures = selected.filterTo(mutableSetOf()) { category ->
        records[category]?.unresolvedFailure ?: (category in legacyFailureCategories)
    }
    val successTimes = selected.mapNotNull { records[it]?.successAtMillis?.takeIf { time -> time > 0L } }
    val updatedAt = successTimes.minOrNull() ?: 0L
    val lastError = selected.firstNotNullOfOrNull { records[it]?.lastError }
    return NewsCategoryProjectionStatus(
        refreshing = refreshing,
        retryCategories = retry,
        failureCategories = failures,
        updatedAtMillis = updatedAt,
        lastError = lastError,
        allSelectedFresh = selected.isNotEmpty() && selected.all { category ->
            val timestamp = records[category]?.successAtMillis ?: 0L
            timestamp > 0L
        },
    )
}

internal data class NewsCategoryProjectionStatus(
    val refreshing: Boolean,
    val retryCategories: Set<NewsCategory>,
    val failureCategories: Set<NewsCategory>,
    val updatedAtMillis: Long,
    val lastError: String?,
    val allSelectedFresh: Boolean,
)

internal fun orderedNewsCategories(categories: Set<NewsCategory>): List<NewsCategory> =
    NewsCategory.entries.filter { it in categories }

internal const val NEWS_CATEGORY_CACHE_SCHEMA_VERSION = 1
internal const val NEWS_CATEGORY_ERROR_MESSAGE = "ニュース取得失敗"
