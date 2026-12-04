package com.tksapec.ywidget.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.serialization.encodeToString

class NewsCategoryCacheTest {
    @Test
    fun plannerFetchesFreshUnionOnceAndRetriesOnlyFailedCategories() {
        val profiles = listOf(
            WidgetNewsProfile(1, true, setOf(NewsCategory.Top, NewsCategory.Domestic)),
            WidgetNewsProfile(2, true, setOf(NewsCategory.Top, NewsCategory.Business)),
        )
        val cache = NewsCategoryCacheEnvelope(records = listOf(
            NewsCategoryCacheRecord("Top", listOf(NewsItem("top", "https://example.test/top", "Top")), 100_000, retryPending = false),
            NewsCategoryCacheRecord("Domestic", listOf(NewsItem("domestic", "https://example.test/domestic", "Domestic")), 100_000, retryPending = true),
            NewsCategoryCacheRecord("Business", listOf(NewsItem("business", "https://example.test/business", "Business")), 100_000, retryPending = false),
        ))
        assertEquals(setOf(NewsCategory.Domestic), planSharedNewsCategories(profiles, cache, emptySet(), 101_000, 60, dueOnly = false, retryAttempt = true))
        assertEquals(setOf(NewsCategory.Top, NewsCategory.Domestic, NewsCategory.Business), planSharedNewsCategories(profiles, cache, emptySet(), 101_000, 60, dueOnly = false, retryAttempt = false))
    }

    @Test
    fun legacyCategoryMigrationMarksTimestampUnknownAndDoesNotProjectUnknownToPersonal() {
        val cache = migrateLegacyNewsCategoryCache(listOf(
            NewsItem("known", "https://example.test/known", "World"),
            NewsItem("unknown", "https://example.test/unknown"),
        ))
        assertEquals(0L, cache.records.single().successAtMillis)
        assertEquals(listOf("known"), projectNewsForCategories(setOf(NewsCategory.World), cache, listOf(
            NewsItem("known", "https://example.test/known", "World"),
            NewsItem("unknown", "https://example.test/unknown"),
        ), includeUncategorizedLegacy = false).map { it.title })
        assertTrue(cache.records.all { it.items.all { item -> item.sourceCategoryName == it.categoryName } })
    }

    @Test
    fun sharedCategoryUsesShortestReferencingIntervalAndIsolatesProjectionStatus() {
        val profiles = listOf(
            WidgetNewsProfile(1, true, setOf(NewsCategory.Top), intervalMinutes = 60),
            WidgetNewsProfile(2, true, setOf(NewsCategory.Top), intervalMinutes = 10),
        )
        val cache = NewsCategoryCacheEnvelope(records = listOf(
            NewsCategoryCacheRecord("Top", listOf(NewsItem("top", "https://example.test/top", "Top")), 100_000, refreshing = true),
        ))
        assertEquals(setOf(NewsCategory.Top), planSharedNewsCategories(profiles, cache, emptySet(), 100_000 + 11 * 60_000, 60, true, false))
        val status = projectNewsStatusForCategories(setOf(NewsCategory.Top), cache, emptySet(), emptySet(), false)
        assertTrue(status.refreshing)
        assertEquals(100_000L, status.updatedAtMillis)
        assertTrue(status.failureCategories.isEmpty())
    }

    @Test
    fun cacheBoundHonorsSerializedByteBudgetAndKeepsOtherCategoriesFairly() {
        val large = (1..60).map { index -> NewsItem("t$index" + "x".repeat(12_000), "https://example.test/top/$index", NewsCategory.Top.name) }
        val small = (1..60).map { index -> NewsItem("world$index", "https://example.test/world/$index", NewsCategory.World.name) }
        val bounded = boundNewsCategoryCache(NewsCategoryCacheEnvelope(records = listOf(
            NewsCategoryCacheRecord(NewsCategory.Top.name, large),
            NewsCategoryCacheRecord(NewsCategory.World.name, small),
        )))
        val json = kotlinx.serialization.json.Json { encodeDefaults = true }
        assertTrue(json.encodeToString(bounded).toByteArray(Charsets.UTF_8).size <= MAX_PERSISTED_NEWS_JSON_BYTES)
        assertTrue(bounded.records.first { it.categoryName == NewsCategory.World.name }.items.isNotEmpty())
        assertTrue(bounded.records.first { it.categoryName == NewsCategory.Top.name }.items.isNotEmpty())
    }
}
