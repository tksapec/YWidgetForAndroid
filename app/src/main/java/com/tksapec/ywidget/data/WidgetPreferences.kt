package com.tksapec.ywidget.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

val Context.widgetDataStore by preferencesDataStore(name = "widget_settings")

class WidgetPreferences internal constructor(private val dataStore: DataStore<Preferences>) {
    constructor(context: Context) : this(context.widgetDataStore)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val settingsFlow: Flow<WidgetSettings> = dataStore.data.map(::decodeCommonSettings)

    private fun decodeCommonSettings(preferences: Preferences): WidgetSettings {
        val category = NewsCategory.fromName(preferences[Keys.category] ?: NewsCategory.Top.name)
        val selectedCategories = decodeCategories(
            preferences[Keys.selectedCategories],
            category,
        )
        val newsJson = preferences[Keys.newsJson].orEmpty()
        val decodedNews = decodePersistedNewsCache(newsJson, json)
        val retryTargets = decodeRefreshRetryTargets(preferences[Keys.refreshRetryTargets])
        val launcherAppSlots = decodeLauncherAppSlots(
            slotsJson = preferences[Keys.launcherAppSlotsJson],
            legacyAppsJson = preferences[Keys.launcherAppsJson],
        )

        return WidgetSettings(
            category = category,
            selectedCategories = selectedCategories,
            displayCount = (preferences[Keys.displayCount] ?: 4).coerceIn(3, 8),
            displayStyle = DisplayStyle.fromName(preferences[Keys.displayStyle] ?: DisplayStyle.Standard.name),
            updateIntervalMinutes = normalizeUpdateIntervalMinutes(preferences[Keys.updateIntervalMinutes] ?: 60L),
            news = decodedNews.orEmpty(),
            newsUpdatedAtMillis = if (decodedNews == null) 0L else preferences[Keys.newsUpdatedAtMillis] ?: 0L,
            newsRefreshing = preferences[Keys.newsRefreshing] ?: false,
            refreshQueued = preferences[Keys.refreshQueued] ?: false,
            refreshQueuedAtMillis = preferences[Keys.refreshQueuedAtMillis] ?: 0L,
            refreshStartedAtMillis = preferences[Keys.refreshStartedAtMillis] ?: 0L,
            refreshGeneration = preferences[Keys.refreshGeneration] ?: 0L,
            pendingNewsRetryCategories = retryTargets.newsCategories,
            pendingNewsFailureCategories = retryTargets.unresolvedNewsCategories,
            pendingWeatherRetry = retryTargets.weather,
            weatherEnabled = preferences[Keys.weatherEnabled] ?: false,
            weatherLocationMode = WeatherLocationMode.fromName(
                preferences[Keys.weatherLocationMode] ?: WeatherLocationMode.Disabled.name,
            ),
            locationLabel = preferences[Keys.locationLabel],
            fixedLocationQuery = preferences[Keys.fixedLocationQuery].orEmpty(),
            fixedLatitude = preferences[Keys.fixedLatitude],
            fixedLongitude = preferences[Keys.fixedLongitude],
            weatherCode = preferences[Keys.weatherCode],
            temperatureCelsius = preferences[Keys.temperatureCelsius],
            weatherUpdatedAtMillis = preferences[Keys.weatherUpdatedAtMillis] ?: 0L,
            weatherRefreshing = preferences[Keys.weatherRefreshing] ?: false,
            rainAlertEnabled = preferences[Keys.rainAlertEnabled] ?: false,
            rainAlertGeneration = preferences[Keys.rainAlertGeneration] ?: 0L,
            rainAlertLevel = RainAlertLevel.fromName(preferences[Keys.rainAlertLevel]),
            rainAlertMinutesUntilRain = preferences[Keys.rainAlertMinutesUntilRain],
            rainAlertRainAtMillis = preferences[Keys.rainAlertRainAtMillis],
            rainAlertRainfallMmPerHour = preferences[Keys.rainAlertRainfallMmPerHour],
            rainAlertNearbyOnly = preferences[Keys.rainAlertNearbyOnly] ?: false,
            rainAlertUpdatedAtMillis = preferences[Keys.rainAlertUpdatedAtMillis] ?: 0L,
            lastRainAlertError = safeStoredRainAlertError(preferences[Keys.lastRainAlertError]),
            lastNewsError = safeStoredNewsError(preferences[Keys.lastNewsError]),
            lastWeatherError = safeStoredWeatherError(preferences[Keys.lastWeatherError]),
            lastRefreshStartedAtMillis = preferences[Keys.lastRefreshStartedAtMillis] ?: 0L,
            lastRefreshFinishedAtMillis = preferences[Keys.lastRefreshFinishedAtMillis] ?: 0L,
            lastRefreshResult = RefreshResult.fromName(preferences[Keys.lastRefreshResult]),
            lastRefreshMessage = preferences[Keys.lastRefreshMessage],
            lastWidgetUpdatedAtMillis = preferences[Keys.lastWidgetUpdatedAtMillis] ?: 0L,
            lastWidgetUpdateError = safeStoredWidgetUpdateError(preferences[Keys.lastWidgetUpdateError]),
            lastCurrentLatitude = preferences[Keys.lastCurrentLatitude],
            lastCurrentLongitude = preferences[Keys.lastCurrentLongitude],
            lastCurrentLocationLabel = preferences[Keys.lastCurrentLocationLabel],
            lastCurrentLocationAtMillis = preferences[Keys.lastCurrentLocationAtMillis] ?: 0L,
            launcherAppSlots = launcherAppSlots,
        ).sanitizePersistedValues()
    }

    fun settingsFlowForWidget(appWidgetId: Int): Flow<WidgetSettings> = dataStore.data.map { preferences ->
        val common = decodeCommonSettings(preferences)
        val instanceRead = decodeWidgetInstanceConfig(preferences[Keys.widgetInstanceConfig], json)
        val record = instanceRead.envelope.records.firstOrNull { it.appWidgetId == appWidgetId }
        val personalized = record?.enabled == true
        val userConfig = record?.toUserWidgetConfig()?.takeIf { personalized }
        val selectedCategories = userConfig?.selectedCategories ?: common.selectedCategories
        val rawCategoryCache = preferences[Keys.newsCategoryCache]
        val categoryCache = decodeNewsCategoryCache(
            raw = rawCategoryCache,
            legacyNews = common.news,
            json = json,
        )
        val scopedNews = projectNewsForCategories(
            categories = selectedCategories,
            envelope = categoryCache.envelope,
            legacyNews = common.news,
            includeUncategorizedLegacy = !personalized,
        )
        val selectedRecords = categoryCache.envelope.records.filter { it.categoryName in selectedCategories.map { category -> category.name } }
        val hasCategoryScopedData = !rawCategoryCache.isNullOrBlank() || categoryCache.envelope.records.isNotEmpty()
        val categoryUpdatedAt = selectedRecords.map { it.successAtMillis }.filter { it > 0L }.minOrNull()
        val categoryError = selectedRecords.firstNotNullOfOrNull { it.lastError }
        common.copy(
            category = selectedCategories.firstOrNull() ?: NewsCategory.Top,
            selectedCategories = selectedCategories,
            displayCount = userConfig?.displayCount ?: common.displayCount,
            displayStyle = userConfig?.displayStyle ?: common.displayStyle,
            launcherAppSlots = userConfig?.launcherAppSlots ?: common.launcherAppSlots,
            news = scopedNews,
            newsUpdatedAtMillis = categoryUpdatedAt ?: if (personalized || hasCategoryScopedData) 0L else common.newsUpdatedAtMillis,
            lastNewsError = categoryError ?: if (personalized || hasCategoryScopedData) null else common.lastNewsError,
            personalizationEnabled = personalized,
            widgetInstanceId = appWidgetId.takeIf { it > 0 },
            widgetInstanceIncarnation = record?.incarnation,
            widgetConfigRevision = record?.revision ?: 0L,
        )
    }

    suspend fun currentSettings(): WidgetSettings = settingsFlow.first()

    suspend fun currentSettingsForWidget(appWidgetId: Int): WidgetSettings =
        settingsFlowForWidget(appWidgetId).first()

    suspend fun currentNewsCategoryCache(): NewsCategoryCacheRead {
        val preferences = dataStore.data.first()
        val common = decodeCommonSettings(preferences)
        return decodeNewsCategoryCache(preferences[Keys.newsCategoryCache], common.news, json)
    }

    suspend fun saveNewsCategoryResults(
        updates: List<NewsCategoryFetchUpdate>,
        expectedGeneration: Long,
    ): Boolean {
        var saved = false
        dataStore.edit { preferences ->
            if (!generationMatches(preferences, expectedGeneration)) return@edit
            val common = decodeCommonSettings(preferences)
            val read = decodeNewsCategoryCache(preferences[Keys.newsCategoryCache], common.news, json)
            if (!read.writable) return@edit
            val byName = read.envelope.records.associateBy { it.categoryName }.toMutableMap()
            updates.forEach { update ->
                val name = update.category.name
                val previous = byName[name]
                val incoming = update.items?.let(::sanitizeNewsItems)
                byName[name] = NewsCategoryCacheRecord(
                    categoryName = name,
                    items = incoming?.takeIf { it.isNotEmpty() }?.map { it.copy(sourceCategoryName = name) }
                        ?: previous?.items.orEmpty(),
                    successAtMillis = if (incoming?.isNotEmpty() == true) update.updatedAtMillis else previous?.successAtMillis ?: 0L,
                    lastError = if (incoming?.isNotEmpty() == true) null else NEWS_CATEGORY_ERROR_MESSAGE,
                    retryPending = update.retryPending,
                    unresolvedFailure = update.unresolvedFailure,
                )
            }
            val envelope = boundNewsCategoryCache(NewsCategoryCacheEnvelope(records = byName.values.toList()))
            val encoded = encodeNewsCategoryCache(envelope, json) ?: return@edit
            val projection = (envelope.records.flatMap { it.items } + common.news.filter { it.sourceCategoryName == null })
                .distinctBy { it.url }
            val legacy = preparePersistedNewsCache(projection, json) ?: return@edit
            preferences[Keys.newsCategoryCache] = encoded
            preferences[Keys.newsJson] = legacy.encodedJson
            val newest = envelope.records.maxOfOrNull { it.successAtMillis } ?: 0L
            preferences[Keys.newsUpdatedAtMillis] = newest
            preferences[Keys.newsRefreshing] = false
            val hasError = envelope.records.any { it.lastError != null }
            if (hasError) preferences[Keys.lastNewsError] = NEWS_CATEGORY_ERROR_MESSAGE
            else preferences.remove(Keys.lastNewsError)
            val retries = envelope.records.filter { it.retryPending }.mapNotNullTo(mutableSetOf()) { NewsCategory.fromName(it.categoryName) }
            val unresolved = envelope.records.filter { it.unresolvedFailure }.mapNotNullTo(mutableSetOf()) { NewsCategory.fromName(it.categoryName) }
            updateRefreshRetryTargets(preferences, newsCategories = retries, unresolvedNewsCategories = unresolved)
            saved = true
        }
        return saved
    }

    suspend fun widgetNewsProfiles(appWidgetIds: IntArray): List<WidgetNewsProfile> {
        if (appWidgetIds.isEmpty()) return emptyList()
        val preferences = dataStore.data.first()
        val common = decodeCommonSettings(preferences)
        val records = decodeWidgetInstanceConfig(preferences[Keys.widgetInstanceConfig], json).envelope.records.associateBy { it.appWidgetId }
        return appWidgetIds.distinct().filter { it > 0 }.map { id ->
            val record = records[id]
            if (record?.enabled == true) {
                WidgetNewsProfile(id, personalized = true, categories = record.toUserWidgetConfig().selectedCategories)
            } else {
                WidgetNewsProfile(id, personalized = false, categories = common.selectedCategories)
            }
        }
    }

    suspend fun pruneWidgetInstanceConfigs(liveAppWidgetIds: IntArray) {
        val live = liveAppWidgetIds.filter { it > 0 }.toSet()
        dataStore.edit { preferences ->
            val read = decodeWidgetInstanceConfig(preferences[Keys.widgetInstanceConfig], json)
            if (!read.writable) return@edit
            val retained = read.envelope.records.filter { it.appWidgetId in live }
            if (retained.size == read.envelope.records.size) return@edit
            val encoded = encodeWidgetInstanceConfig(read.envelope.copy(records = retained), json) ?: return@edit
            preferences[Keys.widgetInstanceConfig] = encoded
        }
    }

    suspend fun setWidgetPersonalizationEnabled(
        appWidgetId: Int,
        enabled: Boolean,
        expectedIncarnation: String? = null,
        expectedRevision: Long? = null,
    ): WidgetConfigMutationResult {
        if (appWidgetId <= 0) return WidgetConfigMutationResult.InvalidWidgetId
        var result: WidgetConfigMutationResult = WidgetConfigMutationResult.InvalidOrUnknownStore
        dataStore.edit { preferences ->
            val read = decodeWidgetInstanceConfig(preferences[Keys.widgetInstanceConfig], json)
            if (!read.writable) return@edit
            val existing = read.envelope.records.firstOrNull { it.appWidgetId == appWidgetId }
            val updated = if (existing == null) {
                if (!enabled) return@edit
                if (read.envelope.records.size >= MAX_WIDGET_INSTANCE_RECORDS) {
                    result = WidgetConfigMutationResult.CapacityExceeded
                    return@edit
                }
                val common = commonUserWidgetConfig(preferences)
                WidgetInstanceConfigRecord(
                    appWidgetId = appWidgetId,
                    incarnation = UUID.randomUUID().toString(),
                    revision = 1L,
                    enabled = true,
                    selectedCategories = orderedNewsCategories(common.selectedCategories).map { it.name },
                    displayCount = common.displayCount,
                    displayStyle = common.displayStyle.name,
                    launcherAppSlots = common.launcherAppSlots,
                )
            } else {
                if (expectedIncarnation != null && existing.incarnation != expectedIncarnation) {
                    result = WidgetConfigMutationResult.RevisionConflict
                    return@edit
                }
                if (expectedRevision != null && existing.revision != expectedRevision) {
                    result = WidgetConfigMutationResult.RevisionConflict
                    return@edit
                }
                if (existing.enabled == enabled) {
                    result = WidgetConfigMutationResult.Saved(existing)
                    return@edit
                }
                existing.copy(enabled = enabled, revision = nextWidgetConfigRevision(existing.revision))
            }
            val envelope = read.envelope.copy(records = (read.envelope.records.filterNot { it.appWidgetId == appWidgetId } + updated).sortedBy { it.appWidgetId })
            val encoded = encodeWidgetInstanceConfig(envelope, json)
            if (encoded == null) {
                result = WidgetConfigMutationResult.CapacityExceeded
                return@edit
            }
            preferences[Keys.widgetInstanceConfig] = encoded
            result = WidgetConfigMutationResult.Saved(updated)
        }
        return result
    }

    suspend fun updateInstanceUserWidgetConfig(
        appWidgetId: Int,
        expectedIncarnation: String,
        expectedRevision: Long,
        config: UserWidgetConfig,
    ): WidgetConfigMutationResult {
        if (appWidgetId <= 0) return WidgetConfigMutationResult.InvalidWidgetId
        if (!isValidUserWidgetConfig(config)) return WidgetConfigMutationResult.InvalidOrUnknownStore
        var result: WidgetConfigMutationResult = WidgetConfigMutationResult.InvalidOrUnknownStore
        dataStore.edit { preferences ->
            val read = decodeWidgetInstanceConfig(preferences[Keys.widgetInstanceConfig], json)
            if (!read.writable) return@edit
            val current = read.envelope.records.firstOrNull { it.appWidgetId == appWidgetId }
                ?: run { result = WidgetConfigMutationResult.MissingRecord; return@edit }
            if (!current.enabled) {
                result = WidgetConfigMutationResult.NotPersonalized
                return@edit
            }
            if (current.incarnation != expectedIncarnation || current.revision != expectedRevision) {
                result = WidgetConfigMutationResult.RevisionConflict
                return@edit
            }
            val updated = current.copy(
                revision = nextWidgetConfigRevision(current.revision),
                selectedCategories = orderedNewsCategories(config.selectedCategories).map { it.name },
                displayCount = config.displayCount,
                displayStyle = config.displayStyle.name,
                launcherAppSlots = normalizeLauncherAppSlots(config.launcherAppSlots),
            )
            val envelope = read.envelope.copy(records = read.envelope.records.map { if (it.appWidgetId == appWidgetId) updated else it })
            val encoded = encodeWidgetInstanceConfig(envelope, json)
            if (encoded == null) {
                result = WidgetConfigMutationResult.CapacityExceeded
                return@edit
            }
            preferences[Keys.widgetInstanceConfig] = encoded
            result = WidgetConfigMutationResult.Saved(updated)
        }
        return result
    }

    suspend fun updateCommonUserWidgetConfig(config: UserWidgetConfig) {
        require(isValidUserWidgetConfig(config))
        val encodedLauncherSlots = preparePersistedLauncherSlots(config.launcherAppSlots, json) ?: error("Invalid launcher slots")
        val encodedCategories = orderedNewsCategories(config.selectedCategories).joinToString(",") { it.name }
        dataStore.edit { preferences ->
            val categoriesChanged = preferences[Keys.selectedCategories] != encodedCategories
            preferences[Keys.selectedCategories] = encodedCategories
            preferences[Keys.category] = orderedNewsCategories(config.selectedCategories).first().name
            preferences[Keys.displayCount] = config.displayCount
            preferences[Keys.displayStyle] = config.displayStyle.name
            preferences[Keys.launcherAppSlotsJson] = encodedLauncherSlots
            preferences.remove(Keys.launcherAppsJson)
            if (categoriesChanged) {
                invalidateRefreshGeneration(preferences)
                clearNewsCache(preferences)
            }
        }
    }

    suspend fun updateCategory(category: NewsCategory) {
        dataStore.edit { it[Keys.category] = category.name }
    }

    suspend fun updateSelectedCategories(categories: Set<NewsCategory>) {
        val safeCategories = orderedCategories(categories).ifEmpty { listOf(NewsCategory.Top) }
        val encoded = safeCategories.joinToString(",") { category -> category.name }
        dataStore.edit {
            val changed = it[Keys.selectedCategories] != encoded
            it[Keys.selectedCategories] = encoded
            it[Keys.category] = safeCategories.first().name
            if (changed) {
                invalidateRefreshGeneration(it)
                clearNewsCache(it)
            }
        }
    }

    suspend fun updateDisplayCount(count: Int) {
        dataStore.edit { it[Keys.displayCount] = count.coerceIn(3, 8) }
    }

    suspend fun updateDisplayStyle(style: DisplayStyle) {
        dataStore.edit { it[Keys.displayStyle] = style.name }
    }

    suspend fun updateInterval(minutes: Long) {
        dataStore.edit { it[Keys.updateIntervalMinutes] = normalizeUpdateIntervalMinutes(minutes) }
    }

    suspend fun updateWeatherEnabled(enabled: Boolean) {
        dataStore.edit {
            it[Keys.weatherEnabled] = enabled
            if (!enabled) clearRainAlertCache(it)
        }
    }

    suspend fun updateRainAlertEnabled(enabled: Boolean) {
        dataStore.edit {
            val changed = (it[Keys.rainAlertEnabled] ?: false) != enabled
            it[Keys.rainAlertEnabled] = enabled
            if (changed) {
                invalidateRainAlertGeneration(it)
                clearRainAlertCache(it)
            }
        }
    }

    suspend fun updateWeatherLocationMode(mode: WeatherLocationMode) {
        dataStore.edit {
            val changed = it[Keys.weatherLocationMode] != mode.name
            it[Keys.weatherLocationMode] = mode.name
            it[Keys.weatherEnabled] = mode != WeatherLocationMode.Disabled
            if (changed) {
                invalidateRefreshGeneration(it)
                invalidateRainAlertGeneration(it)
                clearWeatherCache(it)
                clearRainAlertCache(it)
            }
            if (mode == WeatherLocationMode.Disabled) {
                it.remove(Keys.lastWeatherError)
            }
        }
    }

    suspend fun updateFixedLocationQuery(query: String) {
        val normalized = query.trim()
        dataStore.edit {
            val changed = it[Keys.fixedLocationQuery].orEmpty() != normalized
            if (!changed) return@edit
            it[Keys.fixedLocationQuery] = normalized
            it.remove(Keys.fixedLatitude)
            it.remove(Keys.fixedLongitude)
            if (changed) {
                invalidateRefreshGeneration(it)
                invalidateRainAlertGeneration(it)
                clearWeatherCache(it)
                clearRainAlertCache(it)
            }
        }
    }

    suspend fun saveFixedLocation(
        query: String,
        latitude: Double,
        longitude: Double,
        label: String,
        expectedGeneration: Long? = null,
    ) {
        dataStore.edit {
            if (!generationMatches(it, expectedGeneration)) return@edit
            it[Keys.fixedLocationQuery] = query.trim()
            it[Keys.fixedLatitude] = latitude
            it[Keys.fixedLongitude] = longitude
            it[Keys.locationLabel] = label
            it[Keys.weatherLocationMode] = WeatherLocationMode.Fixed.name
            it[Keys.weatherEnabled] = true
            it.remove(Keys.lastWeatherError)
        }
    }

    suspend fun saveNews(
        news: List<NewsItem>,
        updatedAtMillis: Long,
        replaceCategories: Set<NewsCategory>? = null,
        requestedCategories: Set<NewsCategory>? = null,
        warningMessage: String? = null,
        expectedGeneration: Long? = null,
        retryNewsCategories: Set<NewsCategory>? = null,
        unresolvedNewsCategories: Set<NewsCategory>? = null,
    ): Boolean {
        val cache = preparePersistedNewsCache(news, json) ?: return false
        var saved = false
        dataStore.edit {
            if (!generationMatches(it, expectedGeneration)) return@edit
            val mergedNews = if (replaceCategories == null) {
                cache.items
            } else {
                val previous = decodePersistedNewsCache(it[Keys.newsJson].orEmpty(), json).orEmpty()
                val incomingUrls = cache.items.mapTo(mutableSetOf()) { item -> item.url }
                val allRequestedSucceeded = requestedCategories?.isNotEmpty() == true &&
                    requestedCategories.all { it in replaceCategories }
                val retained = if (allRequestedSucceeded) emptyList() else previous.filter { item ->
                    val categoryIsReplaced = item.sourceCategoryName?.let { name ->
                        NewsCategory.entries.any { it in replaceCategories && it.name == name }
                    } == true
                    !categoryIsReplaced && item.url !in incomingUrls
                }
                val bounded = preparePersistedNewsCache((cache.items + retained).distinctBy { it.url }, json)
                    ?: return@edit
                val categoryOrder = NewsCategory.entries.withIndex().associate { it.value.name to it.index }
                bounded.items.sortedBy { item ->
                    item.sourceCategoryName?.let { categoryOrder[it] } ?: Int.MAX_VALUE
                }
            }
            val mergedCache = preparePersistedNewsCache(mergedNews.distinctBy { it.url }, json) ?: return@edit
            it[Keys.newsJson] = mergedCache.encodedJson
            it[Keys.newsUpdatedAtMillis] = updatedAtMillis
            it[Keys.newsRefreshing] = false
            if (warningMessage == null) {
                it.remove(Keys.lastNewsError)
            } else {
                it[Keys.lastNewsError] = safeStoredNewsError(warningMessage)!!
            }
            updateRefreshRetryTargets(
                preferences = it,
                newsCategories = retryNewsCategories,
                unresolvedNewsCategories = unresolvedNewsCategories,
            )
            saved = true
        }
        return saved
    }

    suspend fun saveNewsError(
        message: String,
        expectedGeneration: Long? = null,
        retryNewsCategories: Set<NewsCategory>? = null,
        unresolvedNewsCategories: Set<NewsCategory>? = null,
    ) {
        dataStore.edit {
            if (!generationMatches(it, expectedGeneration)) return@edit
            it[Keys.lastNewsError] = safeStoredNewsError(message)!!
            it[Keys.newsRefreshing] = false
            updateRefreshRetryTargets(
                preferences = it,
                newsCategories = retryNewsCategories,
                unresolvedNewsCategories = unresolvedNewsCategories,
            )
        }
    }

    suspend fun updateNewsRefreshing(refreshing: Boolean, expectedGeneration: Long? = null) {
        dataStore.edit {
            if (!generationMatches(it, expectedGeneration)) return@edit
            it[Keys.newsRefreshing] = refreshing
            if (refreshing) it[Keys.refreshQueued] = false
        }
    }

    suspend fun updateRefreshQueued(queued: Boolean, clearPreviousRetryTargets: Boolean = false): Long {
        var generation = 0L
        dataStore.edit {
            generation = it[Keys.refreshGeneration] ?: 0L
            it[Keys.refreshQueued] = queued
            if (queued) {
                generation = nextGeneration(generation)
                it[Keys.refreshGeneration] = generation
                if (clearPreviousRetryTargets) it.remove(Keys.refreshRetryTargets)
                it[Keys.newsRefreshing] = false
                it[Keys.weatherRefreshing] = false
                it[Keys.refreshStartedAtMillis] = 0L
                it[Keys.refreshQueuedAtMillis] = System.currentTimeMillis()
            } else {
                it[Keys.refreshQueuedAtMillis] = 0L
            }
        }
        return generation
    }

    suspend fun updateFixedLocationSettings(query: String): Boolean {
        val normalized = query.trim()
        if (normalized.isBlank()) return false
        dataStore.edit {
            val queryChanged = it[Keys.fixedLocationQuery].orEmpty() != normalized
            val modeChanged = it[Keys.weatherLocationMode] != WeatherLocationMode.Fixed.name
            it[Keys.fixedLocationQuery] = normalized
            it[Keys.weatherLocationMode] = WeatherLocationMode.Fixed.name
            it[Keys.weatherEnabled] = true
            if (queryChanged) {
                it.remove(Keys.fixedLatitude)
                it.remove(Keys.fixedLongitude)
            }
            if (queryChanged || modeChanged) {
                invalidateRefreshGeneration(it)
                invalidateRainAlertGeneration(it)
                clearWeatherCache(it)
                clearRainAlertCache(it)
            }
        }
        return true
    }

    suspend fun clearRefreshQueuedIfGeneration(expectedGeneration: Long): Boolean {
        var cleared = false
        dataStore.edit {
            if (!generationMatches(it, expectedGeneration) || it[Keys.refreshQueued] != true) return@edit
            it[Keys.refreshQueued] = false
            it[Keys.refreshQueuedAtMillis] = 0L
            cleared = true
        }
        return cleared
    }

    suspend fun saveRefreshRetryTargets(
        newsCategories: Set<NewsCategory>,
        weather: Boolean,
        expectedGeneration: Long,
        unresolvedNewsCategories: Set<NewsCategory> = emptySet(),
    ): Boolean {
        var saved = false
        val encoded = encodeRefreshRetryTargets(
            RefreshRetryTargets(
                newsCategories = newsCategories,
                weather = weather,
                unresolvedNewsCategories = unresolvedNewsCategories,
            ),
        )
        dataStore.edit {
            if (!generationMatches(it, expectedGeneration)) return@edit
            if (encoded == null) it.remove(Keys.refreshRetryTargets) else it[Keys.refreshRetryTargets] = encoded
            saved = true
        }
        return saved
    }

    private fun updateRefreshRetryTargets(
        preferences: androidx.datastore.preferences.core.MutablePreferences,
        newsCategories: Set<NewsCategory>? = null,
        weather: Boolean? = null,
        unresolvedNewsCategories: Set<NewsCategory>? = null,
    ) {
        if (newsCategories == null && weather == null && unresolvedNewsCategories == null) return
        val current = decodeRefreshRetryTargets(preferences[Keys.refreshRetryTargets])
        val updated = current.copy(
            newsCategories = newsCategories ?: current.newsCategories,
            weather = weather ?: current.weather,
            unresolvedNewsCategories = unresolvedNewsCategories ?: current.unresolvedNewsCategories,
        )
        val encoded = encodeRefreshRetryTargets(updated)
        if (encoded == null) preferences.remove(Keys.refreshRetryTargets)
        else preferences[Keys.refreshRetryTargets] = encoded
    }

    suspend fun markRefreshRunning(
        expectedGeneration: Long,
        startedAtMillis: Long = System.currentTimeMillis(),
        newsRequested: Boolean = true,
        weatherRequested: Boolean = false,
    ): Boolean {
        var started = false
        dataStore.edit {
            if (!generationMatches(it, expectedGeneration)) return@edit
            started = true
            it[Keys.refreshQueued] = false
            it[Keys.refreshQueuedAtMillis] = 0L
            it[Keys.newsRefreshing] = newsRequested
            it[Keys.weatherRefreshing] = weatherRequested
            it[Keys.refreshStartedAtMillis] = startedAtMillis
            it[Keys.lastRefreshStartedAtMillis] = startedAtMillis
            it.remove(Keys.lastRefreshFinishedAtMillis)
            it.remove(Keys.lastRefreshResult)
            it[Keys.lastRefreshMessage] = "更新中"
        }
        return started
    }

    suspend fun finishRefresh(
        result: RefreshResult,
        message: String,
        finishedAtMillis: Long = System.currentTimeMillis(),
        queuedForRetry: Boolean = false,
    ) {
        dataStore.edit { finishRefreshEdit(it, result, message, finishedAtMillis, queuedForRetry) }
    }

    suspend fun finishRefreshIfGeneration(
        expectedGeneration: Long,
        result: RefreshResult,
        message: String,
        finishedAtMillis: Long = System.currentTimeMillis(),
        queuedForRetry: Boolean = false,
    ): Boolean {
        var finished = false
        dataStore.edit {
            if (!generationMatches(it, expectedGeneration)) return@edit
            finished = true
            finishRefreshEdit(it, result, message, finishedAtMillis, queuedForRetry)
        }
        return finished
    }

    suspend fun markRefreshStale(message: String = "前回更新が中断されました") {
        finishRefresh(RefreshResult.Stale, message)
    }

    suspend fun markRefreshStaleIfGeneration(
        expectedGeneration: Long,
        message: String = "前回更新が中断されました",
    ): Boolean {
        return finishRefreshIfGeneration(expectedGeneration, RefreshResult.Stale, message)
    }

    suspend fun saveWidgetUpdateSuccess(updatedAtMillis: Long = System.currentTimeMillis()) {
        dataStore.edit {
            it[Keys.lastWidgetUpdatedAtMillis] = updatedAtMillis
            it.remove(Keys.lastWidgetUpdateError)
        }
    }

    suspend fun saveWidgetUpdateError(message: String) {
        dataStore.edit { it[Keys.lastWidgetUpdateError] = safeStoredWidgetUpdateError(message)!! }
    }

    suspend fun saveCurrentLocation(
        latitude: Double,
        longitude: Double,
        label: String?,
        locationAtMillis: Long = System.currentTimeMillis(),
        expectedGeneration: Long? = null,
    ) {
        dataStore.edit {
            if (!generationMatches(it, expectedGeneration)) return@edit
            it[Keys.lastCurrentLatitude] = latitude
            it[Keys.lastCurrentLongitude] = longitude
            it[Keys.lastCurrentLocationAtMillis] = locationAtMillis
            if (label.isNullOrBlank()) {
                it.remove(Keys.lastCurrentLocationLabel)
            } else {
                it[Keys.lastCurrentLocationLabel] = label
            }
        }
    }

    suspend fun saveRainCurrentLocationIfGeneration(
        latitude: Double,
        longitude: Double,
        locationAtMillis: Long,
        expectedGeneration: Long,
    ): RainAlertWriteGuard? {
        var guard: RainAlertWriteGuard? = null
        dataStore.edit {
            if ((it[Keys.rainAlertGeneration] ?: 0L) != expectedGeneration) return@edit
            if (!(it[Keys.rainAlertEnabled] ?: false)) return@edit
            val storedAt = it[Keys.lastCurrentLocationAtMillis] ?: 0L
            if (storedAt > locationAtMillis) return@edit
            it[Keys.lastCurrentLatitude] = latitude
            it[Keys.lastCurrentLongitude] = longitude
            it[Keys.lastCurrentLocationAtMillis] = locationAtMillis
            guard = RainAlertWriteGuard(
                expectedRainGeneration = expectedGeneration,
                expectedCurrentLatitude = latitude,
                expectedCurrentLongitude = longitude,
                expectedCurrentLocationAtMillis = locationAtMillis,
            )
        }
        return guard
    }

    suspend fun saveWeather(
        code: Int,
        temperatureCelsius: Double,
        locationLabel: String?,
        updatedAtMillis: Long,
        expectedGeneration: Long? = null,
        retryWeather: Boolean? = null,
    ) {
        dataStore.edit {
            if (!generationMatches(it, expectedGeneration)) return@edit
            it[Keys.weatherCode] = code
            it[Keys.temperatureCelsius] = temperatureCelsius
            if (locationLabel.isNullOrBlank()) {
                it.remove(Keys.locationLabel)
            } else {
                it[Keys.locationLabel] = locationLabel
            }
            it[Keys.weatherUpdatedAtMillis] = updatedAtMillis
            it[Keys.weatherRefreshing] = false
            it.remove(Keys.lastWeatherError)
            updateRefreshRetryTargets(preferences = it, weather = retryWeather)
        }
    }

    suspend fun saveWeatherError(
        message: String,
        expectedGeneration: Long? = null,
        retryWeather: Boolean? = null,
    ) {
        dataStore.edit {
            if (!generationMatches(it, expectedGeneration)) return@edit
            it[Keys.lastWeatherError] = safeStoredWeatherError(message)!!
            it[Keys.weatherRefreshing] = false
            updateRefreshRetryTargets(preferences = it, weather = retryWeather)
        }
    }

    suspend fun updateWeatherRefreshing(refreshing: Boolean, expectedGeneration: Long? = null) {
        dataStore.edit {
            if (!generationMatches(it, expectedGeneration)) return@edit
            it[Keys.weatherRefreshing] = refreshing
            if (refreshing) it[Keys.refreshQueued] = false
        }
    }

    suspend fun saveRainAlert(
        state: RainAlertState,
        guard: RainAlertWriteGuard? = null,
    ): Boolean {
        var saved = false
        dataStore.edit {
            if (guard != null && !rainGuardMatches(it, guard)) return@edit
            if (guard != null && !(it[Keys.rainAlertEnabled] ?: false)) return@edit
            saved = true
            it[Keys.rainAlertLevel] = state.level.name
            state.minutesUntilRain?.let { minutes ->
                it[Keys.rainAlertMinutesUntilRain] = minutes
            } ?: it.remove(Keys.rainAlertMinutesUntilRain)
            state.rainAtMillis?.let { rainAt ->
                it[Keys.rainAlertRainAtMillis] = rainAt
            } ?: it.remove(Keys.rainAlertRainAtMillis)
            state.rainfallMmPerHour?.let { rainfall ->
                it[Keys.rainAlertRainfallMmPerHour] = rainfall
            } ?: it.remove(Keys.rainAlertRainfallMmPerHour)
            it[Keys.rainAlertNearbyOnly] = state.nearbyOnly
            it[Keys.rainAlertUpdatedAtMillis] = state.updatedAtMillis
            it.remove(Keys.lastRainAlertError)
        }
        return saved
    }

    suspend fun saveRainAlertError(
        message: String,
        guard: RainAlertWriteGuard? = null,
    ): Boolean {
        var saved = false
        dataStore.edit {
            if (guard != null && !rainGuardMatches(it, guard)) return@edit
            if (guard != null && !(it[Keys.rainAlertEnabled] ?: false)) return@edit
            saved = true
            it[Keys.lastRainAlertError] = safeStoredRainAlertError(message)!!
        }
        return saved
    }

    suspend fun clearRainAlert(message: String? = null) {
        dataStore.edit {
            clearRainAlertCache(it)
            if (message.isNullOrBlank()) {
                it.remove(Keys.lastRainAlertError)
            } else {
                it[Keys.lastRainAlertError] = safeStoredRainAlertError(message)!!
            }
        }
    }

    suspend fun clearRainAlertIfGuard(
        guard: RainAlertWriteGuard,
        message: String? = null,
    ): Boolean {
        var cleared = false
        dataStore.edit {
            if (!rainGuardMatches(it, guard)) return@edit
            cleared = true
            clearRainAlertCache(it)
            if (message.isNullOrBlank()) {
                it.remove(Keys.lastRainAlertError)
            } else {
                it[Keys.lastRainAlertError] = safeStoredRainAlertError(message)!!
            }
        }
        return cleared
    }

    suspend fun clearRefreshState() {
        dataStore.edit {
            invalidateRefreshGeneration(it)
            it.remove(Keys.lastRefreshFinishedAtMillis)
            it.remove(Keys.lastRefreshResult)
            it[Keys.lastRefreshMessage] = "状態をリセットしました"
        }
    }

    suspend fun updateLauncherAppSlots(slots: List<LauncherAppSlot>): Boolean {
        val encoded = preparePersistedLauncherSlots(slots, json) ?: return false
        dataStore.edit {
            it[Keys.launcherAppSlotsJson] = encoded
            it.remove(Keys.launcherAppsJson)
        }
        return true
    }

    private fun decodeCategories(value: String?, fallback: NewsCategory): Set<NewsCategory> {
        val categories = value
            ?.split(",")
            ?.mapNotNull { name -> NewsCategory.entries.firstOrNull { it.name == name } }
            ?.toSet()
            .orEmpty()
        return orderedCategories(categories).ifEmpty { listOf(fallback) }.toSet()
    }

    private fun commonUserWidgetConfig(preferences: Preferences): UserWidgetConfig {
        val common = decodeCommonSettings(preferences)
        return UserWidgetConfig(common.selectedCategories, common.displayCount, common.displayStyle, common.launcherAppSlots)
    }

    private fun orderedCategories(categories: Set<NewsCategory>): List<NewsCategory> {
        return NewsCategory.entries.filter { it in categories }
    }

    private fun decodeLauncherAppSlots(
        slotsJson: String?,
        legacyAppsJson: String?,
    ): List<LauncherAppSlot> {
        val slots = runCatching {
            if (slotsJson.isNullOrBlank() || slotsJson.length > MAX_PERSISTED_LAUNCHER_JSON_CHARS) {
                emptyList()
            } else {
                json.decodeFromString<List<LauncherAppSlot>>(slotsJson)
            }
        }.getOrDefault(emptyList())
        if (slots.isNotEmpty()) return normalizeLauncherAppSlots(slots)

        val legacyApps = runCatching {
            if (legacyAppsJson.isNullOrBlank() || legacyAppsJson.length > MAX_PERSISTED_LAUNCHER_JSON_CHARS) {
                emptyList()
            } else {
                json.decodeFromString<List<LauncherAppShortcut>>(legacyAppsJson)
            }
        }.getOrDefault(emptyList())

        return normalizeLauncherAppSlots(
            legacyApps
                .filter { it.displayName.isNotBlank() && it.packageName.isNotBlank() }
                .distinctBy { it.packageName }
                .take(3)
                .mapIndexed { index, app -> LauncherAppSlot(slotIndex = index, app = app) },
        )
    }

    private fun generationMatches(preferences: Preferences, expectedGeneration: Long?): Boolean {
        if (expectedGeneration == null) return true
        return refreshGenerationMatches(
            currentGeneration = preferences[Keys.refreshGeneration] ?: 0L,
            expectedGeneration = expectedGeneration,
        )
    }

    private fun rainGuardMatches(preferences: Preferences, guard: RainAlertWriteGuard): Boolean {
        if (!(preferences[Keys.rainAlertEnabled] ?: false)) return false
        return rainAlertWriteGuardMatches(
            currentRainGeneration = preferences[Keys.rainAlertGeneration] ?: 0L,
            currentLatitude = preferences[Keys.lastCurrentLatitude],
            currentLongitude = preferences[Keys.lastCurrentLongitude],
            currentLocationAtMillis = preferences[Keys.lastCurrentLocationAtMillis] ?: 0L,
            guard = guard,
        )
    }

    private fun invalidateRefreshGeneration(preferences: androidx.datastore.preferences.core.MutablePreferences) {
        val next = nextGeneration(preferences[Keys.refreshGeneration] ?: 0L)
        preferences[Keys.refreshGeneration] = next
        preferences[Keys.refreshQueued] = false
        preferences[Keys.refreshQueuedAtMillis] = 0L
        preferences[Keys.newsRefreshing] = false
        preferences[Keys.weatherRefreshing] = false
        preferences[Keys.refreshStartedAtMillis] = 0L
        preferences.remove(Keys.refreshRetryTargets)
    }

    private fun invalidateRainAlertGeneration(preferences: androidx.datastore.preferences.core.MutablePreferences) {
        preferences[Keys.rainAlertGeneration] = nextGeneration(preferences[Keys.rainAlertGeneration] ?: 0L)
    }

    private fun clearNewsCache(preferences: androidx.datastore.preferences.core.MutablePreferences) {
        preferences.remove(Keys.newsJson)
        preferences.remove(Keys.newsUpdatedAtMillis)
        preferences.remove(Keys.lastNewsError)
    }

    private fun clearWeatherCache(preferences: androidx.datastore.preferences.core.MutablePreferences) {
        preferences.remove(Keys.weatherCode)
        preferences.remove(Keys.temperatureCelsius)
        preferences.remove(Keys.weatherUpdatedAtMillis)
        preferences.remove(Keys.locationLabel)
        preferences.remove(Keys.lastWeatherError)
    }

    private fun clearRainAlertCache(preferences: androidx.datastore.preferences.core.MutablePreferences) {
        preferences.remove(Keys.rainAlertLevel)
        preferences.remove(Keys.rainAlertMinutesUntilRain)
        preferences.remove(Keys.rainAlertRainAtMillis)
        preferences.remove(Keys.rainAlertRainfallMmPerHour)
        preferences.remove(Keys.rainAlertNearbyOnly)
        preferences.remove(Keys.rainAlertUpdatedAtMillis)
        preferences.remove(Keys.lastRainAlertError)
    }

    private fun finishRefreshEdit(
        preferences: androidx.datastore.preferences.core.MutablePreferences,
        result: RefreshResult,
        message: String,
        finishedAtMillis: Long,
        queuedForRetry: Boolean,
    ) {
        preferences[Keys.refreshQueued] = queuedForRetry
        preferences[Keys.refreshQueuedAtMillis] = if (queuedForRetry) finishedAtMillis else 0L
        preferences[Keys.newsRefreshing] = false
        preferences[Keys.weatherRefreshing] = false
        preferences[Keys.refreshStartedAtMillis] = 0L
        preferences[Keys.lastRefreshFinishedAtMillis] = finishedAtMillis
        preferences[Keys.lastRefreshResult] = result.name
        preferences[Keys.lastRefreshMessage] = message
    }

    private fun nextGeneration(current: Long): Long {
        return if (current == Long.MAX_VALUE) 1L else current + 1L
    }

    private object Keys {
        val category = stringPreferencesKey("category")
        val selectedCategories = stringPreferencesKey("selected_categories")
        val displayCount = intPreferencesKey("display_count")
        val displayStyle = stringPreferencesKey("display_style")
        val updateIntervalMinutes = longPreferencesKey("update_interval_minutes")
        val newsJson = stringPreferencesKey("news_json")
        val newsUpdatedAtMillis = longPreferencesKey("news_updated_at_millis")
        val newsRefreshing = booleanPreferencesKey("news_refreshing")
        val refreshQueued = booleanPreferencesKey("refresh_queued")
        val refreshQueuedAtMillis = longPreferencesKey("refresh_queued_at_millis")
        val refreshStartedAtMillis = longPreferencesKey("refresh_started_at_millis")
        val refreshGeneration = longPreferencesKey("refresh_generation")
        val refreshRetryTargets = stringPreferencesKey(REFRESH_RETRY_TARGETS_KEY)
        val weatherEnabled = booleanPreferencesKey("weather_enabled")
        val weatherLocationMode = stringPreferencesKey("weather_location_mode")
        val locationLabel = stringPreferencesKey("location_label")
        val fixedLocationQuery = stringPreferencesKey("fixed_location_query")
        val fixedLatitude = doublePreferencesKey("fixed_latitude")
        val fixedLongitude = doublePreferencesKey("fixed_longitude")
        val weatherCode = intPreferencesKey("weather_code")
        val temperatureCelsius = doublePreferencesKey("temperature_celsius")
        val weatherUpdatedAtMillis = longPreferencesKey("weather_updated_at_millis")
        val weatherRefreshing = booleanPreferencesKey("weather_refreshing")
        val rainAlertEnabled = booleanPreferencesKey("rain_alert_enabled")
        val rainAlertGeneration = longPreferencesKey("rain_alert_generation")
        val rainAlertLevel = stringPreferencesKey("rain_alert_level")
        val rainAlertMinutesUntilRain = intPreferencesKey("rain_alert_minutes_until_rain")
        val rainAlertRainAtMillis = longPreferencesKey("rain_alert_rain_at_millis")
        val rainAlertRainfallMmPerHour = doublePreferencesKey("rain_alert_rainfall_mm_per_hour")
        val rainAlertNearbyOnly = booleanPreferencesKey("rain_alert_nearby_only")
        val rainAlertUpdatedAtMillis = longPreferencesKey("rain_alert_updated_at_millis")
        val lastRainAlertError = stringPreferencesKey("last_rain_alert_error")
        val lastNewsError = stringPreferencesKey("last_news_error")
        val lastWeatherError = stringPreferencesKey("last_weather_error")
        val lastRefreshStartedAtMillis = longPreferencesKey("last_refresh_started_at_millis")
        val lastRefreshFinishedAtMillis = longPreferencesKey("last_refresh_finished_at_millis")
        val lastRefreshResult = stringPreferencesKey("last_refresh_result")
        val lastRefreshMessage = stringPreferencesKey("last_refresh_message")
        val lastWidgetUpdatedAtMillis = longPreferencesKey("last_widget_updated_at_millis")
        val lastWidgetUpdateError = stringPreferencesKey("last_widget_update_error")
        val lastCurrentLatitude = doublePreferencesKey("last_current_latitude")
        val lastCurrentLongitude = doublePreferencesKey("last_current_longitude")
        val lastCurrentLocationLabel = stringPreferencesKey("last_current_location_label")
        val lastCurrentLocationAtMillis = longPreferencesKey("last_current_location_at_millis")
        val launcherAppSlotsJson = stringPreferencesKey("launcher_app_slots_json")
        val launcherAppsJson = stringPreferencesKey("launcher_apps_json")
        val widgetInstanceConfig = stringPreferencesKey("widget_instance_config_json")
        val newsCategoryCache = stringPreferencesKey("news_category_cache_json")
    }
}
