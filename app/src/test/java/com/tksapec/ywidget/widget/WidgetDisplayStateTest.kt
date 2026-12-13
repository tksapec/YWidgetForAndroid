package com.tksapec.ywidget.widget

import com.tksapec.ywidget.data.REFRESH_ACTIVE_TIMEOUT_MILLIS
import com.tksapec.ywidget.data.NewsItem
import com.tksapec.ywidget.data.WidgetSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetDisplayStateTest {
    @Test
    fun neverFetchedAndIdleDoesNotShowFetching() {
        val text = emptyNewsText(WidgetSettings(), now = 10_000L)

        assertEquals("未取得 / ↻で更新", text)
        assertFalse(text.contains("取得中"))
    }

    @Test
    fun activeQueueShowsQueued() {
        val settings = WidgetSettings(refreshQueued = true)

        assertEquals("更新予約中...", statusText(settings, now = 2_000L))
    }

    @Test
    fun activeRetryQueueIsNamedAsRetry() {
        val settings = WidgetSettings(
            news = listOf(NewsItem("Headline", "https://example.com/news")),
            refreshQueued = true,
            pendingWeatherRetry = true,
        )
        assertEquals("再試行待ち", statusText(settings, now = 2_000L))
    }

    @Test
    fun queuedRetryTakesPriorityOverPreviousStaleResult() {
        val settings = WidgetSettings(
            refreshQueued = true,
            refreshQueuedAtMillis = 1_000L,
            lastRefreshResult = com.tksapec.ywidget.data.RefreshResult.Stale,
            pendingWeatherRetry = true,
        )
        assertEquals("再試行待ち", statusText(settings, now = 2_000L))
        assertEquals("再試行", widgetFooterStatus(settings, now = 2_000L))
    }

    @Test
    fun compactVerticalSpacingOnlyAppliesAtSmallWidgetHeights() {
        assertTrue(shouldUseCompactVerticalSpacing(110f))
        assertTrue(shouldUseCompactVerticalSpacing(120f))
        assertFalse(shouldUseCompactVerticalSpacing(121f))
    }

    @Test
    fun queuedWorkRemainsQueuedWhileConstraintsDelayExecution() {
        val settings = WidgetSettings(refreshQueued = true)

        assertEquals(
            "更新予約中...",
            statusText(settings, now = REFRESH_ACTIVE_TIMEOUT_MILLIS + 60_000L),
        )
    }

    @Test
    fun staleNewsRefreshDoesNotShowUpdating() {
        val settings = WidgetSettings(newsRefreshing = true, refreshStartedAtMillis = 1_000L)

        assertEquals(
            "前回更新が中断されました",
            emptyNewsText(settings, now = 1_000L + REFRESH_ACTIVE_TIMEOUT_MILLIS),
        )
    }

    @Test
    fun firstNewsFetchShowsUpdatingWhileActive() {
        val settings = WidgetSettings(newsRefreshing = true, refreshStartedAtMillis = 1_000L)

        assertEquals("ニュース更新中...", statusText(settings, now = 2_000L))
    }

    @Test
    fun firstFetchFailureHasNoFakeSuccessTime() {
        val settings = WidgetSettings(lastNewsError = "failed")

        assertEquals("ニュース取得失敗", statusText(settings, now = 10_000L))
    }

    @Test
    fun laterFailureKeepsLastSuccessTime() {
        val settings = WidgetSettings(newsUpdatedAtMillis = 1_000L, lastNewsError = "failed")

        val text = statusText(settings, now = 10_000L)
        assertTrue(text.startsWith("最終成功: "))
        assertTrue(text.endsWith(" / 更新失敗"))
        assertFalse(text.contains("--:--"))
    }

    @Test
    fun activeRefreshKeepsExistingNewsAndShowsRefreshState() {
        val news = NewsItem("Headline", "https://example.com/news")
        val settings = WidgetSettings(
            news = listOf(news),
            newsUpdatedAtMillis = 1_000L,
            newsRefreshing = true,
            refreshStartedAtMillis = 2_000L,
        )

        assertEquals(listOf(news), newsForDisplay(settings))
        val text = statusText(settings, now = 3_000L)
        assertTrue(text.contains("更新中"))
    }

    @Test
    fun completedRefreshFlagsDoNotOverrideSuccessfulNewsStatus() {
        val settings = WidgetSettings(
            news = listOf(NewsItem("Headline", "https://example.com/news")),
            newsUpdatedAtMillis = 1_000L,
            newsRefreshing = true,
            refreshStartedAtMillis = 2_000L,
            lastRefreshFinishedAtMillis = 3_000L,
            lastRefreshResult = com.tksapec.ywidget.data.RefreshResult.Success,
        )

        assertTrue(statusText(settings, now = 4_000L).startsWith("更新: "))
    }

    @Test
    fun weatherOnlyFailureIsNotPresentedAsSuccessfulNewsRefresh() {
        val settings = WidgetSettings(
            news = listOf(NewsItem("Headline", "https://example.com/news")),
            newsUpdatedAtMillis = 1_000L,
            lastRefreshResult = com.tksapec.ywidget.data.RefreshResult.Failed,
            lastRefreshMessage = "天気取得失敗",
            lastRefreshFinishedAtMillis = 2_000L,
        )
        assertTrue(statusText(settings, now = 3_000L).startsWith("更新失敗 / 最終成功: "))
    }

    @Test
    fun footerKeepsRefreshStateCompactAndShowsTokyoDate() {
        assertEquals("未取得", widgetFooterStatus(WidgetSettings(), now = 1_000L))
        assertEquals(
            "再試行",
            widgetFooterStatus(WidgetSettings(refreshQueued = true, pendingWeatherRetry = true), now = 1_000L),
        )
        assertEquals("一部失敗", widgetFooterStatus(
            WidgetSettings(lastRefreshResult = com.tksapec.ywidget.data.RefreshResult.PartialSuccess),
            now = 1_000L,
        ))
        assertEquals("1/1", todayDateLabel(0L))
    }

    @Test
    fun unicodeShortcutLabelUsesGraphemeBoundariesAcrossScripts() {
        assertEquals("ABĆDEF…", truncateWidgetLabel("ABĆDEFG", maxClusters = 6))
        assertEquals("👩‍👩‍👧‍👦AB…", truncateWidgetLabel("👩‍👩‍👧‍👦ABCD", maxClusters = 3))
        assertEquals("🇯🇵A…", truncateWidgetLabel("🇯🇵ABCD", maxClusters = 2))
        assertEquals("각…", truncateWidgetLabel("각AB", maxClusters = 1))
        assertEquals("क्ष…", truncateWidgetLabel("क्षAB", maxClusters = 1))
    }

    @Test
    fun launcherLabelsExpandOnWideWidgetsAndStayCompactOnNarrowWidgets() {
        assertEquals(7, launcherLabelClustersForCount(appCount = 3, widgetWidthDp = 371f))
        assertEquals(7, launcherLabelClustersForCount(appCount = 3, widgetWidthDp = 360f))
        assertEquals(8, launcherLabelClustersForCount(appCount = 2, widgetWidthDp = 371f))
        assertEquals(9, launcherLabelClustersForCount(appCount = 1, widgetWidthDp = 371f))
        assertEquals(5, launcherLabelClustersForCount(appCount = 0, widgetWidthDp = 371f))
        assertEquals(4, launcherLabelClustersForCount(appCount = 3, widgetWidthDp = 359f))
        assertEquals(5, launcherLabelClustersForCount(appCount = 2, widgetWidthDp = 359f))
        assertEquals(6, launcherLabelClustersForCount(appCount = 1, widgetWidthDp = 359f))
        assertEquals(3, launcherLabelClustersForCount(appCount = 3, widgetWidthDp = 250f))
        assertEquals(4, launcherLabelClustersForCount(appCount = 3, widgetWidthDp = 300f))
        assertEquals(7, launcherLabelClustersForCount(appCount = 3, widgetWidthDp = 400f))
    }
}
