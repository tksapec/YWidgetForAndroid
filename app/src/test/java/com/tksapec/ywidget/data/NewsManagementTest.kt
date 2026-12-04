package com.tksapec.ywidget.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewsManagementTest {
    private val baseline = 1_000_000L

    @Test
    fun firstEnableBaselinesExistingStoriesInsteadOfCallingThemNew() {
        val old = listOf(NewsItem("既存の記事", "https://news.example/old"))
        val state = baselineManagedNews(old, baseline)
        assertTrue(state.initialized)
        assertFalse(state.records.single().isNew)
        assertTrue(state.records.single().isRead)
    }

    @Test
    fun ingestionPreservesExactUrlReadAndSavedStateAndMarksOnlyNewUrl() {
        val url = "https://news.example/story?campaign=a"
        val first = baselineManagedNews(listOf(NewsItem("見出し", url)), baseline)
        val saved = mutateManagedNews(first, url, isRead = false, isSaved = true)!!
        val ingested = ingestManagedNews(saved, listOf(
            NewsItem("更新した見出し", url),
            NewsItem("別URLの記事", "https://news.example/story?campaign=b"),
        ), baseline + 1)
        val existing = ingested.records.single { it.url == url }
        assertFalse(existing.isNew)
        assertFalse(existing.isRead)
        assertTrue(existing.isSaved)
        assertTrue(ingested.records.single { it.url.endsWith("campaign=b") }.isNew)
    }

    @Test
    fun keywordFilterUsesNfkcCaseInsensitiveSubstringAndSeparatesFilteredEmpty() {
        val items = listOf(NewsItem("ＡＢＣ ニュース", "https://news.example/a"), NewsItem("除外する記事", "https://news.example/b"))
        val result = projectManagedNews(items, NewsManagementEnvelope(initialized = true), false, "abc", "除外")
        assertEquals(listOf("https://news.example/a"), result.map { it.url })
        assertTrue(projectManagedNews(items, NewsManagementEnvelope(initialized = true), false, "見つからない", "").isEmpty())
        assertTrue(parseNewsKeywords("foo,foo, BAR").size == 2)
    }

    @Test
    fun savedArticlesSurviveTtlAndReadClearsNewMarker() {
        val url = "https://news.example/saved"
        val state = ingestManagedNews(NewsManagementEnvelope(initialized = true), listOf(NewsItem("保存", url)), baseline)
        val marked = mutateManagedNews(state, url, isRead = true, isSaved = true)!!
        assertFalse(marked.records.single().isNew)
        assertTrue(boundManagedNews(marked.records, baseline + NEWS_MANAGEMENT_TTL_MILLIS + 1).single().isSaved)
        assertNull(mutateManagedNews(marked, "https://news.example/unknown", isRead = true))
    }

    @Test
    fun byteLimitTrimsOldestUnSavedEntriesButNeverTrimsSavedEntries() {
        val articles = (0 until 100).map { index ->
            ManagedNewsArticle(
                url = "https://news.example/$index/" + "x".repeat(3_900),
                title = "headline $index",
                firstSeenAtMillis = baseline + index,
                lastSeenAtMillis = baseline + index,
            )
        }
        val encoded = encodeNewsManagement(NewsManagementEnvelope(initialized = true, records = articles), Json { encodeDefaults = true })!!
        val bounded = Json { ignoreUnknownKeys = false }.decodeFromString<NewsManagementEnvelope>(encoded)
        assertTrue(encoded.toByteArray(Charsets.UTF_8).size <= MAX_MANAGED_NEWS_BYTES)
        assertTrue(bounded.records.size < articles.size)
        assertEquals(articles.last().url, bounded.records.first().url)

        val saved = articles.take(80).map { it.copy(isSaved = true) }
        assertNull(encodeNewsManagement(NewsManagementEnvelope(initialized = true, records = saved), Json { encodeDefaults = true }))
    }
}
