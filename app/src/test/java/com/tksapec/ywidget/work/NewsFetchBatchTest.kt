package com.tksapec.ywidget.work

import com.tksapec.ywidget.data.NewsCategory
import com.tksapec.ywidget.data.NewsItem
import java.net.SocketTimeoutException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NewsFetchBatchTest {
    @Test fun totalTimeoutRetainsCompletedCategoryAndMarksOnlyPendingAsFailed() = runBlocking {
        val categories = listOf(NewsCategory.Top, NewsCategory.World)
        val results = fetchNewsBatchPreservingPartial(
            categories = categories,
            categoryTimeoutMillis = 5_000,
            totalTimeoutMillis = 100,
        ) { category ->
            if (category == NewsCategory.Top) listOf(NewsItem("headline", "https://example.test/news"))
            else awaitCancellation()
        }

        assertEquals(2, results.size)
        assertEquals("headline", results[0].getOrThrow().single().title)
        assertTrue(results[1].exceptionOrNull() is SocketTimeoutException)
    }

    @Test fun categoryFailureDoesNotDiscardSiblingSuccess() = runBlocking {
        val categories = listOf(NewsCategory.Top, NewsCategory.World)
        val results = fetchNewsBatchPreservingPartial(categories, 5_000, 5_000) { category ->
            if (category == NewsCategory.Top) listOf(NewsItem("headline", "https://example.test/news"))
            else error("temporary category error")
        }
        assertEquals("headline", results[0].getOrThrow().single().title)
        assertTrue(results[1].isFailure)
    }
}
