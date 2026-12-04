package com.tksapec.ywidget.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
