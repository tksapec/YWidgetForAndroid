package com.tksapec.ywidget.data

import java.text.Normalizer
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class ManagedNewsArticle(
    val url: String,
    val title: String,
    val firstSeenAtMillis: Long,
    val lastSeenAtMillis: Long,
    val isNew: Boolean = false,
    val isRead: Boolean = false,
    val isSaved: Boolean = false,
)

@Serializable
data class NewsManagementEnvelope(
    val schemaVersion: Int = NEWS_MANAGEMENT_SCHEMA_VERSION,
    val initialized: Boolean = false,
    val records: List<ManagedNewsArticle> = emptyList(),
)

internal const val NEWS_MANAGEMENT_SCHEMA_VERSION = 1
internal const val MAX_MANAGED_NEWS_RECORDS = 300
internal const val MAX_MANAGED_NEWS_BYTES = 256 * 1024
internal const val NEWS_MANAGEMENT_TTL_MILLIS = 30L * 24 * 60 * 60 * 1000

internal data class NewsManagementRead(val envelope: NewsManagementEnvelope, val writable: Boolean)
internal data class ManagedNewsPage(val items: List<ManagedNewsArticle>, val total: Int, val page: Int, val pageSize: Int)

internal fun managedNewsPage(
    records: List<ManagedNewsArticle>,
    scope: String,
    query: String,
    page: Int,
    pageSize: Int = 20,
): ManagedNewsPage {
    val normalizedQuery = query.trim()
    val filtered = records.filter { article ->
        when (scope) {
            "unread" -> !article.isRead
            "saved" -> article.isSaved
            else -> true
        }
    }.filter { article ->
        normalizedQuery.isBlank() || article.title.contains(normalizedQuery, true) || article.url.contains(normalizedQuery, true)
    }
    val safePageSize = pageSize.coerceIn(1, MAX_MANAGED_NEWS_RECORDS)
    val safePage = page.coerceAtLeast(1)
    val start = ((safePage - 1).toLong() * safePageSize).coerceAtMost(filtered.size.toLong()).toInt()
    return ManagedNewsPage(filtered.drop(start).take(safePageSize), filtered.size, safePage, safePageSize)
}

internal fun decodeNewsManagement(raw: String?, json: Json): NewsManagementRead {
    if (raw.isNullOrBlank()) return NewsManagementRead(NewsManagementEnvelope(), true)
    if (raw.toByteArray(Charsets.UTF_8).size > MAX_MANAGED_NEWS_BYTES) return NewsManagementRead(NewsManagementEnvelope(), false)
    val value = runCatching { json.decodeFromString<NewsManagementEnvelope>(raw) }.getOrNull()
        ?: return NewsManagementRead(NewsManagementEnvelope(), false)
    val valid = value.schemaVersion == NEWS_MANAGEMENT_SCHEMA_VERSION && value.records.size <= MAX_MANAGED_NEWS_RECORDS &&
        value.records.map { it.url }.distinct().size == value.records.size && value.records.all {
            it.url.length <= 4096 && isAllowedExternalUrl(it.url) &&
                it.title.length <= 512 && it.title.none(Char::isISOControl) && it.firstSeenAtMillis > 0L &&
                it.lastSeenAtMillis >= it.firstSeenAtMillis
        }
    return if (valid) NewsManagementRead(value, true) else NewsManagementRead(NewsManagementEnvelope(), false)
}

internal fun encodeNewsManagement(value: NewsManagementEnvelope, json: Json): String? {
    val bounded = boundManagedNews(value.records)
    val saved = bounded.filter { it.isSaved }.sortedByDescending { it.lastSeenAtMillis }
    val regular = bounded.filterNot { it.isSaved }.sortedByDescending { it.lastSeenAtMillis }.toMutableList()
    while (true) {
        val candidate = value.copy(records = saved + regular)
        val encoded = runCatching { json.encodeToString(candidate) }.getOrNull() ?: return null
        if (encoded.toByteArray(Charsets.UTF_8).size <= MAX_MANAGED_NEWS_BYTES) return encoded
        // Explicitly saved records are never silently evicted. If saved data alone
        // exceeds the storage budget, reject the mutation and let the UI report it.
        if (regular.isEmpty()) return null
        regular.removeAt(regular.lastIndex)
    }
}

internal fun parseNewsKeywords(value: String): List<String> =
    value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        .map { normalizeNewsText(it) }.distinct()

internal fun isValidNewsKeywordList(value: String): Boolean {
    if (value.length > 512 || value.toByteArray(Charsets.UTF_8).size > 2048 ||
        value.any(Char::isISOControl)) return false
    val terms = parseNewsKeywords(value)
    return terms.size <= 20 && terms.all { it.length <= 128 && it.toByteArray(Charsets.UTF_8).size <= 512 }
}

internal fun normalizeNewsText(value: String): String =
    Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT)

internal fun projectManagedNews(
    items: List<NewsItem>,
    state: NewsManagementEnvelope,
    unreadOnly: Boolean,
    includeKeywords: String,
    excludeKeywords: String,
): List<NewsItem> {
    val records = state.records.associateBy { it.url }
    val include = parseNewsKeywords(includeKeywords)
    val exclude = parseNewsKeywords(excludeKeywords)
    return items.filter { item ->
        val record = records[item.url]
        val content = normalizeNewsText(item.title)
        (!unreadOnly || record?.isRead != true) &&
            (include.isEmpty() || include.any(content::contains)) &&
            exclude.none(content::contains)
    }
}

internal fun baselineManagedNews(items: List<NewsItem>, nowMillis: Long): NewsManagementEnvelope =
    NewsManagementEnvelope(initialized = true, records = boundManagedNews(items.distinctBy { it.url }.map { item ->
        ManagedNewsArticle(item.url, item.title.take(512), nowMillis, nowMillis, isNew = false, isRead = true)
    }))

internal fun ensureManagedNewsBaseline(
    previous: NewsManagementEnvelope,
    items: List<NewsItem>,
    nowMillis: Long,
): NewsManagementEnvelope {
    if (!previous.initialized) return baselineManagedNews(items, nowMillis)
    val existingUrls = previous.records.mapTo(mutableSetOf()) { it.url }
    val additions = items.distinctBy { it.url }.filterNot { it.url in existingUrls }.map { item ->
        ManagedNewsArticle(item.url, item.title.take(512), nowMillis, nowMillis, isNew = false, isRead = true)
    }
    return previous.copy(records = boundManagedNews(previous.records + additions, nowMillis))
}

internal fun ingestManagedNews(
    previous: NewsManagementEnvelope,
    items: List<NewsItem>,
    nowMillis: Long,
): NewsManagementEnvelope {
    if (!previous.initialized) return baselineManagedNews(items, nowMillis)
    // Wall clocks can move backwards. Keep the persisted timeline monotonic so
    // valid records do not become undecodable or expire solely due to clock skew.
    val effectiveNow = maxOf(nowMillis, previous.records.maxOfOrNull { it.lastSeenAtMillis } ?: nowMillis)
    val old = previous.records.associateBy { it.url }
    val combined = old.toMutableMap()
    items.distinctBy { it.url }.forEach { item ->
        val record = old[item.url]
        combined[item.url] = if (record == null) ManagedNewsArticle(
            url = item.url, title = item.title.take(512), firstSeenAtMillis = effectiveNow,
            lastSeenAtMillis = effectiveNow, isNew = true, isRead = false,
        ) else record.copy(title = item.title.take(512), lastSeenAtMillis = maxOf(record.lastSeenAtMillis, effectiveNow))
    }
    return previous.copy(records = boundManagedNews(combined.values.toList(), effectiveNow))
}

internal fun mutateManagedNews(
    state: NewsManagementEnvelope,
    url: String,
    isRead: Boolean? = null,
    isSaved: Boolean? = null,
): NewsManagementEnvelope? {
    var found = false
    val records = state.records.map { record ->
        if (record.url != url) record else {
            found = true
            record.copy(isRead = isRead ?: record.isRead, isNew = if (isRead == true) false else record.isNew,
                isSaved = isSaved ?: record.isSaved)
        }
    }
    return if (found) state.copy(records = records) else null
}

internal fun boundManagedNews(
    records: List<ManagedNewsArticle>,
    nowMillis: Long = Long.MAX_VALUE,
): List<ManagedNewsArticle> {
    val live = records.distinctBy { it.url }.filter {
        nowMillis == Long.MAX_VALUE || it.isSaved || nowMillis < it.lastSeenAtMillis ||
            nowMillis - it.lastSeenAtMillis <= NEWS_MANAGEMENT_TTL_MILLIS
    }
    val saved = live.filter { it.isSaved }.sortedByDescending { it.lastSeenAtMillis }
    val regular = live.filterNot { it.isSaved }.sortedByDescending { it.lastSeenAtMillis }
    return (saved + regular.take((MAX_MANAGED_NEWS_RECORDS - saved.size).coerceAtLeast(0)))
        .take(MAX_MANAGED_NEWS_RECORDS)
}
