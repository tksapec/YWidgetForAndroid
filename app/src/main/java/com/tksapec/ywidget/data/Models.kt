package com.tksapec.ywidget.data

import kotlinx.serialization.Serializable

@Serializable
data class NewsItem(
    val title: String,
    val url: String,
    val sourceCategoryName: String? = null,
)

data class WidgetSettings(
    val category: NewsCategory = NewsCategory.Top,
    val selectedCategories: Set<NewsCategory> = setOf(NewsCategory.Top),
    val displayCount: Int = 4,
    val displayStyle: DisplayStyle = DisplayStyle.Standard,
    val updateIntervalMinutes: Long = 60,
    val economyModeEnabled: Boolean = false,
    val news: List<NewsItem> = emptyList(),
    val newsManagementEnabled: Boolean = false,
    val newsManagementEnabledOverride: Boolean? = null,
    val newsUnreadOnly: Boolean = false,
    val newsUnreadOnlyOverride: Boolean? = null,
    val newsIncludeKeywords: String = "",
    val newsIncludeKeywordsOverride: String? = null,
    val newsExcludeKeywords: String = "",
    val newsExcludeKeywordsOverride: String? = null,
    val newsManagementRecords: List<ManagedNewsArticle> = emptyList(),
    val newsManagementStoreAvailable: Boolean = true,
    val newsNewUrls: Set<String> = emptySet(),
    val newsFilteredEmpty: Boolean = false,
    val newsUpdatedAtMillis: Long = 0L,
    val newsRefreshing: Boolean = false,
    val refreshQueued: Boolean = false,
    val refreshQueuedAtMillis: Long = 0L,
    val refreshStartedAtMillis: Long = 0L,
    val refreshGeneration: Long = 0L,
    val pendingNewsRetryCategories: Set<NewsCategory> = emptySet(),
    val pendingNewsFailureCategories: Set<NewsCategory> = emptySet(),
    val pendingWeatherRetry: Boolean = false,
    val weatherEnabled: Boolean = false,
    val weatherLocationMode: WeatherLocationMode = WeatherLocationMode.Disabled,
    val locationLabel: String? = null,
    val fixedLocationQuery: String = "",
    val fixedLatitude: Double? = null,
    val fixedLongitude: Double? = null,
    val weatherCode: Int? = null,
    val temperatureCelsius: Double? = null,
    val weatherUpdatedAtMillis: Long = 0L,
    val weatherAttemptAtMillis: Long = 0L,
    val weatherForecastEnabled: Boolean = false,
    val weatherForecastEnabledOverride: Boolean? = null,
    val weatherForecast: WeatherForecastSnapshot? = null,
    val weatherForecastError: String? = null,
    val weatherForecastAttemptAtMillis: Long = 0L,
    val weatherForecastRetryPending: Boolean = false,
    val weatherRefreshing: Boolean = false,
    val rainAlertEnabled: Boolean = false,
    val rainAlertGeneration: Long = 0L,
    val rainAlertLevel: RainAlertLevel = RainAlertLevel.None,
    val rainAlertMinutesUntilRain: Int? = null,
    val rainAlertRainAtMillis: Long? = null,
    val rainAlertRainfallMmPerHour: Double? = null,
    val rainTimeline: List<RainTimelineEntry> = emptyList(),
    val rainPredictedStartAtMillis: Long? = null,
    val rainPredictedEndAtMillis: Long? = null,
    val rainAlertNearbyOnly: Boolean = false,
    val rainNearbyForecast: Boolean? = null,
    val rainAlertUpdatedAtMillis: Long = 0L,
    val lastRainAlertError: String? = null,
    val lastNewsError: String? = null,
    val lastWeatherError: String? = null,
    val lastRefreshStartedAtMillis: Long = 0L,
    val lastRefreshFinishedAtMillis: Long = 0L,
    val lastRefreshResult: RefreshResult? = null,
    val lastRefreshMessage: String? = null,
    val lastWidgetUpdatedAtMillis: Long = 0L,
    val lastWidgetUpdateError: String? = null,
    val lastCurrentLatitude: Double? = null,
    val lastCurrentLongitude: Double? = null,
    val lastCurrentLocationLabel: String? = null,
    val lastCurrentLocationAtMillis: Long = 0L,
    val launcherAppSlots: List<LauncherAppSlot> = emptyLauncherAppSlots(),
    val personalizationEnabled: Boolean = false,
    val widgetInstanceId: Int? = null,
    val widgetInstanceIncarnation: String? = null,
    val widgetConfigRevision: Long = 0L,
    val weatherLocationModeOverride: WeatherLocationMode? = null,
    val fixedLocationQueryOverride: String? = null,
    val rainAlertEnabledOverride: Boolean? = null,
    val updateIntervalMinutesOverride: Long? = null,
    val rainAlertRetryPending: Boolean = false,
    val rainAlertRefreshing: Boolean = false,
)

enum class RefreshResult(val label: String) {
    Success("成功"),
    PartialSuccess("一部成功"),
    Failed("失敗"),
    Cancelled("中断"),
    Stale("中断の可能性"),
    ;

    companion object {
        fun fromName(name: String?): RefreshResult? = entries.firstOrNull { it.name == name }
    }
}

@Serializable
data class LauncherAppShortcut(
    val displayName: String,
    val packageName: String,
)

@Serializable
data class LauncherAppSlot(
    val slotIndex: Int,
    val app: LauncherAppShortcut? = null,
)

fun emptyLauncherAppSlots(): List<LauncherAppSlot> = (0..2).map { slotIndex ->
    LauncherAppSlot(slotIndex = slotIndex)
}

fun normalizeLauncherAppSlots(slots: List<LauncherAppSlot>): List<LauncherAppSlot> {
    val usedPackages = mutableSetOf<String>()
    val byIndex = slots
        .filter { it.slotIndex in 0..2 }
        .sortedBy { it.slotIndex }
        .associateBy { it.slotIndex }

    return (0..2).map { slotIndex ->
        val app = byIndex[slotIndex]?.app?.takeIf {
            it.displayName.isNotBlank() &&
                it.packageName.isNotBlank() &&
                usedPackages.add(it.packageName)
        }
        LauncherAppSlot(slotIndex = slotIndex, app = app)
    }
}

data class NewsFetchSummary(
    val news: List<NewsItem>,
    val failedCategoryCount: Int,
    val failures: List<Throwable>,
) {
    val hasNews: Boolean = news.isNotEmpty()
}

internal data class NewsRefreshOutcome(
    val result: RefreshResult,
    val message: String,
)

internal fun classifyNewsRefresh(summary: NewsFetchSummary): NewsRefreshOutcome {
    return when {
        !summary.hasNews -> NewsRefreshOutcome(RefreshResult.Failed, "ニュース取得失敗")
        summary.failedCategoryCount > 0 -> NewsRefreshOutcome(
            RefreshResult.PartialSuccess,
            "一部カテゴリの取得に失敗",
        )
        else -> NewsRefreshOutcome(RefreshResult.Success, "更新完了")
    }
}

internal fun transientNewsRetryCategories(
    results: List<Pair<NewsCategory, Result<List<NewsItem>>>>,
    isTransientFailure: (Throwable) -> Boolean,
): Set<NewsCategory> = results.mapNotNull { (category, result) ->
    result.exceptionOrNull()?.takeIf(isTransientFailure)?.let { category }
}.toSet()

internal fun unresolvedNewsCategoriesAfterAttempt(
    previousFailures: Set<NewsCategory>,
    requestedCategories: Set<NewsCategory>,
    succeededCategories: Set<NewsCategory>,
    failedCategories: Set<NewsCategory>,
    retryAttempt: Boolean,
): Set<NewsCategory> =
    (if (retryAttempt) previousFailures - succeededCategories.intersect(requestedCategories) else emptySet()) +
        failedCategories

internal fun canToggleCategory(selected: Set<NewsCategory>, category: NewsCategory): Boolean =
    category !in selected || selected.size > 1

internal fun updateCategorySelection(
    selected: Set<NewsCategory>,
    category: NewsCategory,
    checked: Boolean,
): Set<NewsCategory> {
    val updated = if (checked) selected + category else selected - category
    return updated.ifEmpty { selected }
}

fun summarizeNewsFetchResults(results: List<Result<List<NewsItem>>>): NewsFetchSummary {
    val news = results
        .flatMap { it.getOrDefault(emptyList()) }
        .distinctBy { it.url }
    val failures = results.mapNotNull { it.exceptionOrNull() }
    val emptySuccessfulCategories = results.count {
        it.isSuccess && it.getOrDefault(emptyList()).isEmpty()
    }
    return NewsFetchSummary(
        news = news,
        failedCategoryCount = failures.size + emptySuccessfulCategories,
        failures = failures,
    )
}

fun WidgetSettings.isRefreshDue(now: Long): Boolean = isRefreshDue(now, scheduledTick = false)

internal fun effectiveUpdateIntervalMinutes(intervalMinutes: Long, economyModeEnabled: Boolean): Long {
    val desired = normalizeUpdateIntervalMinutes(intervalMinutes)
    if (!economyModeEnabled) return desired
    return (desired * 2L).coerceAtMost(24L * 60L)
}

internal fun WidgetSettings.isRefreshDue(now: Long, scheduledTick: Boolean): Boolean {
    return isNewsRefreshDue(now, scheduledTick) || isWeatherRefreshDue(now, scheduledTick)
}

internal fun WidgetSettings.isNewsRefreshDue(now: Long, scheduledTick: Boolean = false): Boolean {
    if (scheduledTick && (refreshQueued || newsRefreshing || weatherRefreshing)) return false
    val intervalMillis = effectiveUpdateIntervalMinutes(updateIntervalMinutes, economyModeEnabled)
        .coerceAtMost(Long.MAX_VALUE / 60_000L) * 60_000L
    val scheduledIntervalDue = scheduledTick && lastRefreshStartedAtMillis > 0L &&
        now >= lastRefreshStartedAtMillis && now - lastRefreshStartedAtMillis >= intervalMillis
    return pendingNewsRetryCategories.any { it in selectedCategories } ||
        newsUpdatedAtMillis <= 0L ||
        newsUpdatedAtMillis > now ||
        scheduledIntervalDue ||
        now - newsUpdatedAtMillis >= intervalMillis
}

internal fun WidgetSettings.isWeatherRefreshDue(now: Long, scheduledTick: Boolean = false): Boolean {
    if (scheduledTick && (refreshQueued || newsRefreshing || weatherRefreshing)) return false
    val intervalMillis = effectiveUpdateIntervalMinutes(updateIntervalMinutes, economyModeEnabled)
        .coerceAtMost(Long.MAX_VALUE / 60_000L) * 60_000L
    val scheduledIntervalDue = scheduledTick && weatherAttemptAtMillis <= 0L && lastRefreshStartedAtMillis > 0L &&
        now >= lastRefreshStartedAtMillis && now - lastRefreshStartedAtMillis >= intervalMillis
    val forecastDue = weatherForecastEnabled && (
        weatherForecastRetryPending || weatherForecast == null && weatherForecastAttemptAtMillis <= 0L &&
            (weatherAttemptAtMillis <= 0L || weatherAttemptAtMillis > now || now - weatherAttemptAtMillis >= intervalMillis) ||
            weatherForecast?.fetchedAtMillis?.let { it <= 0L || it > now || now - it >= intervalMillis } == true ||
            weatherForecastError != null && (weatherForecastAttemptAtMillis <= 0L || weatherForecastAttemptAtMillis > now ||
                now - weatherForecastAttemptAtMillis >= intervalMillis)
        )
    val lastAttemptAt = weatherAttemptAtMillis.takeIf { it > 0L } ?: weatherUpdatedAtMillis
    return weatherEnabled &&
        weatherLocationMode != WeatherLocationMode.Disabled &&
        (forecastDue || pendingWeatherRetry ||
            lastAttemptAt <= 0L ||
                lastAttemptAt > now ||
                scheduledIntervalDue ||
                now - lastAttemptAt >= intervalMillis
            )
}

internal data class RefreshRequestPlan(
    val news: Boolean,
    val weather: Boolean,
    val newsCategories: Set<NewsCategory> = emptySet(),
) {
    val hasRequests: Boolean get() = news || weather
}

internal fun refreshResultMessage(
    newsRequested: Boolean,
    weatherRequested: Boolean,
    successfulServiceCount: Int,
    failedServiceCount: Int,
): String = when {
    failedServiceCount == 0 -> "更新完了"
    successfulServiceCount > 0 -> "一部更新に失敗"
    newsRequested && weatherRequested -> "ニュース・天気取得失敗"
    weatherRequested -> "天気取得失敗"
    newsRequested -> "ニュース取得失敗"
    else -> "更新失敗"
}

internal fun planRefreshRequests(
    settings: WidgetSettings,
    nowMillis: Long,
    dueOnly: Boolean,
    retryAttempt: Boolean = false,
): RefreshRequestPlan {
    val weatherConfigured = settings.weatherEnabled && settings.weatherLocationMode != WeatherLocationMode.Disabled
    val pendingCategories = settings.pendingNewsRetryCategories.intersect(settings.selectedCategories)
    val newsCategories = when {
        retryAttempt && pendingCategories.isNotEmpty() -> pendingCategories
        retryAttempt && settings.newsRefreshing -> settings.selectedCategories
        retryAttempt -> emptySet()
        !dueOnly -> settings.selectedCategories
        pendingCategories.isNotEmpty() -> pendingCategories
        settings.isNewsRefreshDue(nowMillis) -> settings.selectedCategories
        else -> emptySet()
    }
    val weather = weatherConfigured && when {
        retryAttempt -> settings.pendingWeatherRetry || settings.weatherRefreshing
        !dueOnly -> true
        else -> settings.pendingWeatherRetry || settings.isWeatherRefreshDue(nowMillis)
    }
    return RefreshRequestPlan(
        news = newsCategories.isNotEmpty(),
        weather = weather,
        newsCategories = newsCategories,
    )
}

fun WidgetSettings.isNewsRefreshingActive(now: Long): Boolean {
    return newsRefreshing && isRefreshStateActive(now)
}

fun WidgetSettings.isWeatherRefreshingActive(now: Long): Boolean {
    return weatherRefreshing && isRefreshStateActive(now)
}

fun WidgetSettings.isRefreshQueuedActive(@Suppress("UNUSED_PARAMETER") now: Long): Boolean {
    return refreshQueued
}

internal fun WidgetSettings.isOrphanedQueuedRefresh(hasActiveWork: Boolean, now: Long): Boolean {
    if (!refreshQueued || hasActiveWork) return false
    if (refreshQueuedAtMillis <= 0L) return true
    val ageMagnitude = kotlin.math.abs(now - refreshQueuedAtMillis)
    return ageMagnitude < 0L || ageMagnitude >= QUEUED_REFRESH_RECOVERY_GRACE_MILLIS
}

fun WidgetSettings.shouldCleanupStaleRefreshState(now: Long): Boolean {
    return hasStaleRefreshState(now)
}

fun WidgetSettings.hasStaleRefreshState(now: Long): Boolean {
    return hasRunningRefreshState() &&
        !hasCompletedRefreshAfterCurrentStart() &&
        !isRefreshStateWithinTimeout(now)
}

private fun WidgetSettings.hasRunningRefreshState(): Boolean {
    return newsRefreshing || weatherRefreshing
}

private fun WidgetSettings.isRefreshStateActive(now: Long): Boolean {
    return !hasCompletedRefreshAfterCurrentStart() && isRefreshStateWithinTimeout(now)
}

private fun WidgetSettings.isRefreshStateWithinTimeout(now: Long): Boolean {
    return refreshStartedAtMillis > 0L &&
        now >= refreshStartedAtMillis &&
        now - refreshStartedAtMillis < REFRESH_ACTIVE_TIMEOUT_MILLIS
}

internal fun WidgetSettings.hasCompletedRefreshAfterCurrentStart(): Boolean {
    return lastRefreshFinishedAtMillis > 0L &&
        refreshStartedAtMillis > 0L &&
        lastRefreshFinishedAtMillis >= refreshStartedAtMillis &&
        lastRefreshResult != null
}

internal fun WidgetSettings.needsRefreshStateCleanupAfterFinish(): Boolean {
    return newsRefreshing || weatherRefreshing || refreshStartedAtMillis != 0L ||
        (refreshQueued && refreshQueuedAtMillis <= 0L)
}

internal fun WidgetSettings.hasInterruptedRefreshAttempt(): Boolean =
    refreshStartedAtMillis > 0L && lastRefreshFinishedAtMillis < refreshStartedAtMillis

internal fun WidgetSettings.hasFreshCachedCurrentLocation(now: Long): Boolean {
    return lastCurrentLatitude != null &&
        lastCurrentLongitude != null &&
        isTimestampFresh(
            timestampMillis = lastCurrentLocationAtMillis,
            nowMillis = now,
            maxAgeMillis = CURRENT_LOCATION_CACHE_MAX_AGE_MILLIS,
        )
}

internal fun WidgetSettings.refreshDiagnosticSummary(): String {
    return "newsRefreshing=$newsRefreshing, " +
        "weatherRefreshing=$weatherRefreshing, " +
        "refreshQueued=$refreshQueued, " +
        "refreshStartedAt=$refreshStartedAtMillis, " +
        "refreshGeneration=$refreshGeneration, " +
        "lastRefreshFinishedAt=$lastRefreshFinishedAtMillis, " +
        "lastRefreshResult=$lastRefreshResult, " +
        "lastRefreshMessage=${if (lastRefreshMessage.isNullOrBlank()) "none" else "present"}, " +
        "newsUpdatedAt=$newsUpdatedAtMillis, " +
        "weatherUpdatedAt=$weatherUpdatedAtMillis, " +
        "rainAlertEnabled=$rainAlertEnabled, " +
        "rainAlertGeneration=$rainAlertGeneration, " +
        "rainAlertLevel=$rainAlertLevel, " +
        "rainAlertMinutes=$rainAlertMinutesUntilRain, " +
        "rainAlertRainAt=$rainAlertRainAtMillis, " +
        "rainAlertRainfall=$rainAlertRainfallMmPerHour, " +
        "rainAlertNearbyOnly=$rainAlertNearbyOnly, " +
        "rainAlertUpdatedAt=$rainAlertUpdatedAtMillis, " +
        "newsSize=${news.size}, " +
        "weatherCode=$weatherCode, " +
        "temperature=$temperatureCelsius, " +
        "lastCurrentLocationAt=$lastCurrentLocationAtMillis, " +
        "lastNewsError=${lastNewsError?.let { "present" } ?: "none"}, " +
        "lastWeatherError=${lastWeatherError?.let { "present" } ?: "none"}, " +
        "lastRainAlertError=${lastRainAlertError?.let { "present" } ?: "none"}, " +
        "lastWidgetUpdatedAt=$lastWidgetUpdatedAtMillis, " +
        "lastWidgetUpdateError=${lastWidgetUpdateError?.let { "present" } ?: "none"}"
}

const val REFRESH_ACTIVE_TIMEOUT_MILLIS: Long = 2 * 60 * 1_000L
const val QUEUED_REFRESH_RECOVERY_GRACE_MILLIS: Long = 60 * 1_000L
const val PARTIAL_NEWS_ERROR_MESSAGE: String =
    "\u4E00\u90E8\u30AB\u30C6\u30B4\u30EA\u306E\u53D6\u5F97\u306B\u5931\u6557"
const val CURRENT_LOCATION_UNAVAILABLE_MESSAGE: String =
    "\u73FE\u5728\u5730\u3092\u53D6\u5F97\u3067\u304D\u307E\u305B\u3093\u3067\u3057\u305F\u3002\u56FA\u5B9A\u5730\u57DF\u306E\u4F7F\u7528\u3092\u304A\u3059\u3059\u3081\u3057\u307E\u3059\u3002"
const val LOCATION_PERMISSION_DENIED_MESSAGE: String = "\u4F4D\u7F6E\u60C5\u5831\u672A\u8A31\u53EF"
const val WEATHER_DATA_FORMAT_ERROR_MESSAGE: String = "\u5929\u6C17\u30C7\u30FC\u30BF\u5F62\u5F0F\u30A8\u30E9\u30FC"
const val WEATHER_CODE_ERROR_MESSAGE: String = "\u5929\u6C17\u30B3\u30FC\u30C9\u53D6\u5F97\u5931\u6557"
const val WEATHER_TEMPERATURE_ERROR_MESSAGE: String = "\u6C17\u6E29\u53D6\u5F97\u5931\u6557"
private const val GENERIC_WEATHER_ERROR_MESSAGE: String = "\u5929\u6C17\u53D6\u5F97\u5931\u6557"

fun userFacingWeatherErrorMessage(error: Throwable): String {
    val rawMessage = error.message.orEmpty()
    val diagnostic = error.toString()
    if (
        rawMessage.contains("UNAVAILABLE", ignoreCase = true) ||
        diagnostic.contains("UNAVAILABLE", ignoreCase = true)
    ) {
        return CURRENT_LOCATION_UNAVAILABLE_MESSAGE
    }
    return when (rawMessage) {
        LOCATION_PERMISSION_DENIED_MESSAGE,
        "\u4F4D\u7F6E\u60C5\u5831\u304C\u8A31\u53EF\u3055\u308C\u3066\u3044\u307E\u305B\u3093",
        GENERIC_WEATHER_ERROR_MESSAGE,
        -> rawMessage
        "\u73FE\u5728\u5730\u53D6\u5F97\u5931\u6557",
        CURRENT_LOCATION_UNAVAILABLE_MESSAGE,
        -> CURRENT_LOCATION_UNAVAILABLE_MESSAGE
        "\u56FA\u5B9A\u5730\u57DF\u672A\u8A2D\u5B9A",
        "\u56FA\u5B9A\u5730\u57DF\u89E3\u6C7A\u5931\u6557",
        "\u5929\u6C17\u8868\u793A\u306A\u3057",
        WEATHER_DATA_FORMAT_ERROR_MESSAGE,
        WEATHER_CODE_ERROR_MESSAGE,
        WEATHER_TEMPERATURE_ERROR_MESSAGE,
        -> rawMessage
        else -> GENERIC_WEATHER_ERROR_MESSAGE
    }
}

enum class DisplayStyle(
    val label: String,
    val itemFontSp: Int,
    val headerFontSp: Int,
    val verticalPaddingDp: Int,
) {
    Compact("\u30B3\u30F3\u30D1\u30AF\u30C8", 12, 12, 1),
    Standard("\u6A19\u6E96", 14, 13, 2),
    Large("\u5927\u304D\u3081", 16, 14, 3);

    companion object {
        fun fromName(name: String): DisplayStyle = entries.firstOrNull { it.name == name } ?: Standard
    }
}

enum class WeatherLocationMode(val label: String) {
    Current("\u73FE\u5728\u5730\u3092\u4F7F\u3046"),
    Fixed("\u56FA\u5B9A\u5730\u57DF\u3092\u4F7F\u3046"),
    Disabled("\u8868\u793A\u3057\u306A\u3044");

    companion object {
        fun fromName(name: String): WeatherLocationMode = entries.firstOrNull { it.name == name } ?: Disabled
    }
}

enum class NewsCategory(
    val label: String,
    val rssUrl: String,
) {
    Top("\u4E3B\u8981", "https://news.yahoo.co.jp/rss/topics/top-picks.xml"),
    Domestic("\u56FD\u5185", "https://news.yahoo.co.jp/rss/topics/domestic.xml"),
    World("\u56FD\u969B", "https://news.yahoo.co.jp/rss/topics/world.xml"),
    Business("\u7D4C\u6E08", "https://news.yahoo.co.jp/rss/topics/business.xml"),
    It("IT", "https://news.yahoo.co.jp/rss/topics/it.xml"),
    Science("\u79D1\u5B66", "https://news.yahoo.co.jp/rss/topics/science.xml"),
    Sports("\u30B9\u30DD\u30FC\u30C4", "https://news.yahoo.co.jp/rss/topics/sports.xml");

    companion object {
        fun fromName(name: String): NewsCategory = entries.firstOrNull { it.name == name } ?: Top
    }
}

fun weatherIconForCode(code: Int): String = when (code) {
    0 -> "\u2600"
    1, 2 -> "\u26C5"
    3 -> "\u2601"
    45, 48 -> "\u9727"
    51, 53, 55, 56, 57 -> "\u9727\u96E8"
    61, 63, 65, 66, 67, 80, 81, 82 -> "\u2602"
    71, 73, 75, 77, 85, 86 -> "\u96EA"
    95, 96, 99 -> "\u96F7"
    else -> "\u2601"
}

fun weatherDescriptionForCode(code: Int): String = when (code) {
    0 -> "快晴"
    1 -> "晴れ"
    2 -> "晴れ時々くもり"
    3 -> "くもり"
    45, 48 -> "霧"
    51, 53, 55, 56, 57 -> "霧雨"
    61, 63, 65, 66, 67 -> "雨"
    71, 73, 75, 77 -> "雪"
    80, 81, 82 -> "にわか雨"
    85, 86 -> "にわか雪"
    95, 96, 99 -> "雷雨"
    else -> "天気"
}
