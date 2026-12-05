package com.tksapec.ywidget.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.MutablePreferences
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

private fun hasRunnableManualIntent(request: ManualRefreshRequest): Boolean =
    request.categoryNames.isNotEmpty() || request.weather || request.rainAlert && !request.rainAlertScheduled

class WidgetPreferences internal constructor(private val dataStore: DataStore<Preferences>) {
    constructor(context: Context) : this(context.widgetDataStore)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    // Keep common settings on the same shared-cache projection path as widgets.
    val settingsFlow: Flow<WidgetSettings> = settingsFlowForWidget(0)

    fun effectiveCommonBindingRevision(common: WidgetSettings): Long = effectiveCommonRainRevision(common)

    fun effectiveCommonWeatherRevision(common: WidgetSettings): Long = fingerprintRevision(effectiveWeatherSettingsFingerprint(common))

    fun effectiveCommonRainRevision(common: WidgetSettings): Long = fingerprintRevision(effectiveRainSettingsFingerprint(common))

    fun effectiveRainBindingRevision(settings: WidgetSettings): Long = fingerprintRevision(effectiveRainSettingsFingerprint(settings))

    fun effectiveRainBindingRevision(common: WidgetSettings, personalized: Boolean, config: UserWidgetConfig?): Long =
        fingerprintRevision(effectiveRainSettingsFingerprint(common, personalized, config))

    fun effectiveWeatherSettingsFingerprint(settings: WidgetSettings): String =
        com.tksapec.ywidget.data.effectiveWeatherSettingsFingerprint(settings)

    fun effectiveRainSettingsFingerprint(settings: WidgetSettings): String =
        com.tksapec.ywidget.data.effectiveRainSettingsFingerprint(settings)

    fun effectiveWeatherSettingsFingerprint(common: WidgetSettings, personalized: Boolean, config: UserWidgetConfig?): String =
        com.tksapec.ywidget.data.effectiveWeatherSettingsFingerprint(common, personalized, config)

    fun effectiveRainSettingsFingerprint(common: WidgetSettings, personalized: Boolean, config: UserWidgetConfig?): String =
        com.tksapec.ywidget.data.effectiveRainSettingsFingerprint(common, personalized, config)

    private fun effectiveCommonBindingRevisionForSettings(common: WidgetSettings): Long {
        return fingerprintRevision(effectiveRainSettingsFingerprint(common))
    }

    private fun fingerprintRevision(fingerprint: String): Long {
        val bytes = java.security.MessageDigest.getInstance("SHA-256").digest(fingerprint.toByteArray(Charsets.UTF_8))
        return java.nio.ByteBuffer.wrap(bytes, 0, Long.SIZE_BYTES).long and Long.MAX_VALUE
    }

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
            economyModeEnabled = preferences[Keys.economyModeEnabled] ?: false,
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
            weatherForecastEnabled = preferences[Keys.weatherForecastEnabled] ?: false,
            newsManagementEnabled = preferences[Keys.newsManagementEnabled] ?: false,
            newsUnreadOnly = preferences[Keys.newsUnreadOnly] ?: false,
            newsIncludeKeywords = preferences[Keys.newsIncludeKeywords].orEmpty(),
            newsExcludeKeywords = preferences[Keys.newsExcludeKeywords].orEmpty(),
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
        val effectiveMode = userConfig?.weatherLocationModeOverride ?: common.weatherLocationMode
        val fixedQuery = userConfig?.fixedLocationQueryOverride ?: common.fixedLocationQuery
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
        val managementRead = decodeNewsManagement(preferences[Keys.newsManagement], json)
        val management = managementRead.envelope
        val managementEnabled = userConfig?.newsManagementEnabledOverride ?: common.newsManagementEnabled
        val unreadOnly = userConfig?.newsUnreadOnlyOverride ?: common.newsUnreadOnly
        val includeKeywords = userConfig?.newsIncludeKeywordsOverride ?: common.newsIncludeKeywords
        val excludeKeywords = userConfig?.newsExcludeKeywordsOverride ?: common.newsExcludeKeywords
        val managedNews = if (managementEnabled) projectManagedNews(scopedNews, management, unreadOnly, includeKeywords, excludeKeywords) else scopedNews
        val categoryStatus = projectNewsStatusForCategories(
            categories = selectedCategories,
            envelope = categoryCache.envelope,
            legacyRetryCategories = common.pendingNewsRetryCategories,
            legacyFailureCategories = common.pendingNewsFailureCategories,
            legacyRefreshing = common.newsRefreshing,
        )
        val weatherCache = decodeSharedWeatherCache(preferences[Keys.sharedWeatherCache])
        val commonWeatherOwner = !personalized || effectiveWeatherSettingsFingerprint(common, personalized, userConfig) ==
            effectiveWeatherSettingsFingerprint(common)
        val commonRainOwner = !personalized || effectiveRainSettingsFingerprint(common, true, userConfig) ==
            effectiveRainSettingsFingerprint(common)
        val commonWeatherRevision = effectiveCommonWeatherRevision(common)
        val commonRainRevision = effectiveCommonRainRevision(common)
        val weatherFingerprint = effectiveWeatherSettingsFingerprint(common, personalized, userConfig)
        val rainFingerprint = effectiveRainSettingsFingerprint(common, personalized, userConfig)
        val scopedWeather = projectSharedWeather(
            envelope = weatherCache.envelope,
            appWidgetId = appWidgetId.takeIf { personalized && !commonWeatherOwner },
            incarnation = record?.incarnation.takeIf { personalized && !commonWeatherOwner },
            revision = if (personalized && !commonWeatherOwner) record?.revision ?: 0L else commonWeatherRevision,
            effectiveSettingsFingerprint = weatherFingerprint,
        )
        val rainCache = decodeSharedRainCache(preferences[Keys.sharedRainCache])
        val scopedRain = projectSharedRain(
            envelope = rainCache.envelope,
            appWidgetId = appWidgetId.takeIf { personalized && !commonRainOwner },
            incarnation = record?.incarnation.takeIf { personalized && !commonRainOwner },
            revision = if (personalized && !commonRainOwner) record?.revision ?: 0L else commonRainRevision,
            effectiveSettingsFingerprint = rainFingerprint,
        )
        val individualWeatherOverride = personalized && !commonWeatherOwner
        val individualRainOverride = personalized && effectiveRainSettingsFingerprint(common, true, userConfig) !=
            effectiveRainSettingsFingerprint(common)
        val hasCategoryScopedData = !rawCategoryCache.isNullOrBlank() || categoryCache.envelope.records.isNotEmpty()
        common.copy(
            category = selectedCategories.firstOrNull() ?: NewsCategory.Top,
            selectedCategories = selectedCategories,
            displayCount = userConfig?.displayCount ?: common.displayCount,
            displayStyle = userConfig?.displayStyle ?: common.displayStyle,
            launcherAppSlots = userConfig?.launcherAppSlots ?: common.launcherAppSlots,
            updateIntervalMinutes = userConfig?.updateIntervalMinutesOverride ?: common.updateIntervalMinutes,
            weatherForecastEnabled = userConfig?.weatherForecastEnabledOverride ?: common.weatherForecastEnabled,
            weatherForecastEnabledOverride = userConfig?.weatherForecastEnabledOverride,
            newsManagementEnabled = managementEnabled,
            newsManagementEnabledOverride = userConfig?.newsManagementEnabledOverride,
            newsUnreadOnly = unreadOnly,
            newsUnreadOnlyOverride = userConfig?.newsUnreadOnlyOverride,
            newsIncludeKeywords = includeKeywords,
            newsIncludeKeywordsOverride = userConfig?.newsIncludeKeywordsOverride,
            newsExcludeKeywords = excludeKeywords,
            newsExcludeKeywordsOverride = userConfig?.newsExcludeKeywordsOverride,
            newsManagementRecords = management.records.sortedWith(compareByDescending<ManagedNewsArticle> { it.isNew && !it.isRead }.thenByDescending { it.isSaved }.thenByDescending { it.lastSeenAtMillis }),
            newsManagementStoreAvailable = managementRead.writable && preferences[Keys.newsManagementStorageError] != true,
            newsNewUrls = if (managementEnabled) management.records.filter { it.isNew && !it.isRead }.mapTo(mutableSetOf()) { it.url } else emptySet(),
            newsFilteredEmpty = managementEnabled && scopedNews.isNotEmpty() && managedNews.isEmpty(),
            weatherForecast = scopedWeather?.forecast,
            weatherAttemptAtMillis = scopedWeather?.lastAttemptAtMillis ?: 0L,
            weatherForecastError = scopedWeather?.forecastError,
            weatherForecastAttemptAtMillis = scopedWeather?.forecastAttemptAtMillis ?: 0L,
            weatherForecastRetryPending = scopedWeather?.forecastRetryPending ?: false,
            weatherLocationMode = effectiveMode,
            weatherEnabled = effectiveMode != WeatherLocationMode.Disabled,
            fixedLocationQuery = fixedQuery,
            fixedLatitude = common.fixedLatitude.takeIf {
                effectiveMode == common.weatherLocationMode && fixedQuery.trim() == common.fixedLocationQuery.trim()
            },
            fixedLongitude = common.fixedLongitude.takeIf {
                effectiveMode == common.weatherLocationMode && fixedQuery.trim() == common.fixedLocationQuery.trim()
            },
            locationLabel = scopedWeather?.locationLabel ?: common.locationLabel.takeUnless { individualWeatherOverride || scopedWeather != null },
            rainAlertEnabled = userConfig?.rainAlertEnabledOverride ?: common.rainAlertEnabled,
            rainAlertLevel = scopedRain?.level ?: common.rainAlertLevel.takeUnless { individualRainOverride } ?: RainAlertLevel.None,
            rainAlertMinutesUntilRain = scopedRain?.minutesUntilRain ?: common.rainAlertMinutesUntilRain.takeUnless { individualRainOverride || scopedRain != null },
            rainAlertRainAtMillis = scopedRain?.rainAtMillis ?: common.rainAlertRainAtMillis.takeUnless { individualRainOverride || scopedRain != null },
            rainAlertRainfallMmPerHour = scopedRain?.rainfallMmPerHour ?: common.rainAlertRainfallMmPerHour.takeUnless { individualRainOverride || scopedRain != null },
            rainTimeline = scopedRain?.timeline.orEmpty(),
            rainPredictedStartAtMillis = scopedRain?.predictedStartAtMillis,
            rainPredictedEndAtMillis = scopedRain?.predictedEndAtMillis,
            rainAlertNearbyOnly = scopedRain?.nearbyOnly ?: (common.rainAlertNearbyOnly && !individualRainOverride),
            rainNearbyForecast = scopedRain?.nearbyRainForecast ?: if (individualRainOverride || scopedRain != null) null else common.rainNearbyForecast,
            rainAlertUpdatedAtMillis = scopedRain?.updatedAtMillis?.takeIf { it > 0L }
                ?: common.rainAlertUpdatedAtMillis.takeUnless { individualRainOverride || scopedRain != null } ?: 0L,
            lastRainAlertError = scopedRain?.lastError ?: common.lastRainAlertError.takeUnless { individualRainOverride || scopedRain != null },
            rainAlertRetryPending = scopedRain?.retryPending ?: false,
            rainAlertRefreshing = scopedRain?.refreshing ?: false,
            weatherCode = scopedWeather?.weatherCode ?: common.weatherCode.takeUnless { individualWeatherOverride || scopedWeather != null },
            temperatureCelsius = scopedWeather?.temperatureCelsius ?: common.temperatureCelsius.takeUnless { individualWeatherOverride || scopedWeather != null },
            weatherUpdatedAtMillis = scopedWeather?.updatedAtMillis?.takeIf { it > 0L }
                ?: common.weatherUpdatedAtMillis.takeUnless { individualWeatherOverride || scopedWeather != null } ?: 0L,
            weatherRefreshing = scopedWeather?.refreshing ?: (common.weatherRefreshing && !individualWeatherOverride),
            pendingWeatherRetry = scopedWeather?.retryPending ?: (common.pendingWeatherRetry && !individualWeatherOverride),
            lastWeatherError = scopedWeather?.lastError ?: common.lastWeatherError.takeUnless { individualWeatherOverride || scopedWeather != null },
            news = managedNews,
            newsUpdatedAtMillis = categoryStatus.updatedAtMillis.takeIf { it > 0L }
                ?: if (personalized || hasCategoryScopedData) 0L else common.newsUpdatedAtMillis,
            newsRefreshing = categoryStatus.refreshing,
            refreshQueued = false,
            pendingNewsRetryCategories = categoryStatus.retryCategories,
            pendingNewsFailureCategories = categoryStatus.failureCategories,
            lastNewsError = categoryStatus.lastError ?: if (personalized || hasCategoryScopedData) null else common.lastNewsError,
            lastRefreshResult = if (categoryStatus.failureCategories.isNotEmpty()) RefreshResult.Failed
                else if (categoryStatus.allSelectedFresh) RefreshResult.Success else null,
            lastRefreshMessage = null,
            personalizationEnabled = personalized,
            widgetInstanceId = appWidgetId.takeIf { it > 0 },
            widgetInstanceIncarnation = record?.incarnation,
            widgetConfigRevision = record?.revision ?: 0L,
            weatherLocationModeOverride = userConfig?.weatherLocationModeOverride,
            fixedLocationQueryOverride = userConfig?.fixedLocationQueryOverride,
            rainAlertEnabledOverride = userConfig?.rainAlertEnabledOverride,
            updateIntervalMinutesOverride = userConfig?.updateIntervalMinutesOverride,
        )
    }

    // Worker persistence must start from the raw common preference snapshot;
    // UI consumers use settingsFlow, which adds scoped shared-cache projection.
    suspend fun currentSettings(): WidgetSettings = decodeCommonSettings(dataStore.data.first())

    suspend fun currentSettingsForWidget(appWidgetId: Int): WidgetSettings =
        settingsFlowForWidget(appWidgetId).first()

    suspend fun currentNewsCategoryCache(): NewsCategoryCacheRead {
        val preferences = dataStore.data.first()
        val common = decodeCommonSettings(preferences)
        return decodeNewsCategoryCache(preferences[Keys.newsCategoryCache], common.news, json)
    }

    suspend fun currentSharedWeatherCache(): SharedWeatherCacheRead {
        val preferences = dataStore.data.first()
        return decodeSharedWeatherCache(preferences[Keys.sharedWeatherCache])
    }

    suspend fun currentSharedRainCache(): SharedRainCacheRead =
        decodeSharedRainCache(dataStore.data.first()[Keys.sharedRainCache])

    suspend fun saveSharedRainCache(
        records: List<SharedRainRecord>,
        bindings: List<SharedRainBinding>,
        expectedGeneration: Long,
    ): Boolean {
        var saved = false
        dataStore.edit { preferences ->
            if ((preferences[Keys.rainAlertGeneration] ?: 0L) != expectedGeneration) return@edit
            val read = decodeSharedRainCache(preferences[Keys.sharedRainCache])
            if (!read.writable) return@edit
            val currentCommonSettings = decodeCommonSettings(preferences)
            val configRead = decodeWidgetInstanceConfig(preferences[Keys.widgetInstanceConfig], json)
            if (!configRead.writable) return@edit
            val liveConfig = configRead.envelope.records.associateBy { it.appWidgetId }
            fun currentBinding(binding: SharedRainBinding): Boolean {
                val id = binding.appWidgetId ?: return binding.effectiveSettingsFingerprint?.let {
                    it == effectiveRainSettingsFingerprint(currentCommonSettings)
                } ?: (binding.configRevision == effectiveCommonRainRevision(currentCommonSettings))
                val record = liveConfig[id]?.takeIf { it.enabled && it.incarnation == binding.incarnation } ?: return false
                val fingerprint = effectiveRainSettingsFingerprint(currentCommonSettings, true, record.toUserWidgetConfig())
                return binding.effectiveSettingsFingerprint?.let { it == fingerprint } ?: (binding.configRevision == record.revision)
            }
            if (records.isNotEmpty() && bindings.any { !currentBinding(it) }) return@edit
            val recordMap = read.envelope.records.filter { !it.refreshing || it.refreshGeneration == expectedGeneration }
                .associateBy { it.requestKey }.toMutableMap()
            records.forEach { recordMap[it.requestKey] = it }
            val bindingMap = read.envelope.bindings.filter(::currentBinding)
                .filter { !it.refreshing || it.refreshGeneration == expectedGeneration }
                .associateBy { Triple(it.appWidgetId, it.incarnation, it.configRevision) }.toMutableMap()
            bindings.forEach { binding ->
                if (!currentBinding(binding)) return@forEach
                bindingMap.entries.removeAll { (key, old) ->
                    key.first == binding.appWidgetId && key.second == binding.incarnation &&
                        (binding.effectiveSettingsFingerprint?.let { it == old.effectiveSettingsFingerprint }
                            ?: (binding.configRevision == old.configRevision))
                }
                bindingMap[Triple(binding.appWidgetId, binding.incarnation, binding.configRevision)] = binding
            }
            val next = boundSharedRainCache(SharedRainCacheEnvelope(records = recordMap.values.toList(), bindings = bindingMap.values.toList()))
            val retainedKeys = next.records.mapTo(mutableSetOf()) { it.requestKey }
            if (records.any { it.requestKey !in retainedKeys } || bindings.any { it.requestKey != null && it.requestKey !in retainedKeys }) return@edit
            preferences[Keys.sharedRainCache] = encodeSharedRainCache(next) ?: return@edit
            val currentCommon = decodeCommonSettings(preferences)
            val common = next.bindings.firstOrNull {
                it.appWidgetId == null && (it.configRevision == effectiveCommonRainRevision(currentCommon) ||
                    it.effectiveSettingsFingerprint == effectiveRainSettingsFingerprint(currentCommon))
            }
            val unrelatedPersonalWrite = common == null && bindings.none { it.appWidgetId == null }
            if (bindings.none { it.appWidgetId == null } && !unrelatedPersonalWrite) clearRainAlertCache(preferences)
            if (common != null && (common.configRevision == effectiveCommonRainRevision(decodeCommonSettings(preferences)) ||
                    common.effectiveSettingsFingerprint == effectiveRainSettingsFingerprint(decodeCommonSettings(preferences)))) {
                val record = common.requestKey?.let { key -> next.records.firstOrNull { it.requestKey == key } }
                if (record != null) {
                    preferences[Keys.rainAlertLevel] = record.level
                    record.minutesUntilRain?.let { preferences[Keys.rainAlertMinutesUntilRain] = it } ?: preferences.remove(Keys.rainAlertMinutesUntilRain)
                    record.rainAtMillis?.let { preferences[Keys.rainAlertRainAtMillis] = it } ?: preferences.remove(Keys.rainAlertRainAtMillis)
                    record.rainfallMmPerHour?.let { preferences[Keys.rainAlertRainfallMmPerHour] = it } ?: preferences.remove(Keys.rainAlertRainfallMmPerHour)
                    preferences[Keys.rainAlertNearbyOnly] = record.nearbyOnly
                    preferences[Keys.rainAlertUpdatedAtMillis] = record.updatedAtMillis
                    if (common.unresolvedError != null || record.lastError != null) preferences[Keys.lastRainAlertError] = common.unresolvedError ?: record.lastError!! else preferences.remove(Keys.lastRainAlertError)
                } else if (common.requestKey == null || common.unresolvedError != null) {
                    clearRainAlertCache(preferences)
                    common.unresolvedError?.let { preferences[Keys.lastRainAlertError] = it }
                }
            } else if (!unrelatedPersonalWrite && bindings.any { it.appWidgetId == null }) {
                clearRainAlertCache(preferences)
            }
            saved = true
        }
        return saved
    }

    suspend fun clearSharedRainRefreshing(expectedGeneration: Long): Boolean {
        var saved = false
        dataStore.edit { preferences ->
            if ((preferences[Keys.rainAlertGeneration] ?: 0L) != expectedGeneration) return@edit
            val read = decodeSharedRainCache(preferences[Keys.sharedRainCache])
            if (!read.writable) return@edit
            val next = read.envelope.copy(
                records = read.envelope.records.map { record -> if (record.refreshing && record.refreshGeneration == expectedGeneration) record.copy(refreshing = false, refreshGeneration = null) else record },
                bindings = read.envelope.bindings.map { binding -> if (binding.refreshing && binding.refreshGeneration == expectedGeneration) binding.copy(refreshing = false, refreshGeneration = null) else binding },
            )
            preferences[Keys.sharedRainCache] = encodeSharedRainCache(boundSharedRainCache(next)) ?: return@edit
            saved = true
        }
        return saved
    }

    suspend fun saveSharedWeatherCache(
        results: List<SharedWeatherResultRecord>,
        bindings: List<SharedWeatherBinding>,
        expectedGeneration: Long,
    ): Boolean {
        var saved = false
        dataStore.edit { preferences ->
            if (!generationMatches(preferences, expectedGeneration)) return@edit
            val read = decodeSharedWeatherCache(preferences[Keys.sharedWeatherCache])
            if (!read.writable) return@edit
            val currentCommonSettings = decodeCommonSettings(preferences)
            val configRead = decodeWidgetInstanceConfig(preferences[Keys.widgetInstanceConfig], json)
            if (!configRead.writable) return@edit
            val liveConfig = configRead.envelope.records.associateBy { it.appWidgetId }
            fun currentBinding(binding: SharedWeatherBinding): Boolean {
                val id = binding.appWidgetId ?: return binding.effectiveSettingsFingerprint?.let {
                    it == effectiveWeatherSettingsFingerprint(currentCommonSettings)
                } ?: (binding.configRevision == effectiveCommonWeatherRevision(currentCommonSettings))
                val record = liveConfig[id]?.takeIf { it.enabled && it.incarnation == binding.incarnation } ?: return false
                val fingerprint = effectiveWeatherSettingsFingerprint(currentCommonSettings, true, record.toUserWidgetConfig())
                return binding.effectiveSettingsFingerprint?.let { it == fingerprint } ?: (binding.configRevision == record.revision)
            }
            if (results.isNotEmpty() && bindings.any { !currentBinding(it) }) return@edit
            val resultMap = read.envelope.results.associateBy { it.requestKey }.toMutableMap()
            results.forEach { resultMap[it.requestKey] = it }
            val bindingMap = read.envelope.bindings.filter(::currentBinding)
                .associateBy { Triple(it.appWidgetId, it.incarnation, it.configRevision) }.toMutableMap()
            bindings.forEach { binding ->
                if (!currentBinding(binding)) return@forEach
                bindingMap.entries.removeAll { (key, old) ->
                    key.first == binding.appWidgetId && key.second == binding.incarnation &&
                        (binding.effectiveSettingsFingerprint?.let { it == old.effectiveSettingsFingerprint }
                            ?: (binding.configRevision == old.configRevision))
                }
                bindingMap[Triple(binding.appWidgetId, binding.incarnation, binding.configRevision)] = binding
            }
            val next = boundSharedWeatherCache(
                SharedWeatherCacheEnvelope(results = resultMap.values.toList(), bindings = bindingMap.values.toList()),
            )
            val retainedKeys = next.results.mapTo(mutableSetOf()) { it.requestKey }
            if (results.any { it.requestKey !in retainedKeys }) return@edit
            val encoded = encodeSharedWeatherCache(next) ?: return@edit
            preferences[Keys.sharedWeatherCache] = encoded
            val currentCommon = decodeCommonSettings(preferences)
            val commonBinding = next.bindings.firstOrNull {
                it.appWidgetId == null && (it.configRevision == effectiveCommonWeatherRevision(currentCommon) ||
                    it.effectiveSettingsFingerprint == effectiveWeatherSettingsFingerprint(currentCommon))
            }
            if (commonBinding == null && bindings.none { it.appWidgetId == null }) {
                // Personal/shared-cache writes must not clear legacy common compatibility values.
            } else if (commonBinding != null) {
                val result = commonBinding.requestKey?.let { key -> next.results.firstOrNull { it.requestKey == key } }
                preferences[Keys.weatherRefreshing] = commonBinding.refreshing || result?.refreshing == true
                if (result?.code != null && result.temperatureCelsius != null) {
                    preferences[Keys.weatherCode] = result.code
                    preferences[Keys.temperatureCelsius] = result.temperatureCelsius
                    preferences[Keys.weatherUpdatedAtMillis] = result.fetchedAtMillis
                    commonBinding.locationLabel?.let { preferences[Keys.locationLabel] = it }
                    if (commonBinding.unresolvedError != null || result.lastError != null) {
                        preferences[Keys.lastWeatherError] = commonBinding.unresolvedError ?: result.lastError!!
                    } else preferences.remove(Keys.lastWeatherError)
                    updateRefreshRetryTargets(preferences, weather = commonBinding.retryPending || result.retryPending)
                } else if (commonBinding.unresolvedError != null) {
                    preferences.remove(Keys.weatherCode)
                    preferences.remove(Keys.temperatureCelsius)
                    preferences[Keys.weatherUpdatedAtMillis] = 0L
                    preferences[Keys.lastWeatherError] = commonBinding.unresolvedError
                    preferences[Keys.weatherRefreshing] = commonBinding.refreshing
                    updateRefreshRetryTargets(preferences, weather = commonBinding.retryPending)
                } else if (commonBinding.requestKey == null && bindings.any { it.appWidgetId == null }) {
                    preferences.remove(Keys.weatherCode)
                    preferences.remove(Keys.temperatureCelsius)
                    preferences[Keys.weatherUpdatedAtMillis] = 0L
                    preferences.remove(Keys.lastWeatherError)
                    updateRefreshRetryTargets(preferences, weather = false)
                }
            } else if (bindings.any { it.appWidgetId == null }) {
                clearWeatherCache(preferences)
            }
            saved = true
        }
        return saved
    }

    suspend fun clearSharedWeatherRefreshing(expectedGeneration: Long): Boolean {
        var saved = false
        dataStore.edit { preferences ->
            if (!generationMatches(preferences, expectedGeneration)) return@edit
            val read = decodeSharedWeatherCache(preferences[Keys.sharedWeatherCache])
            if (!read.writable) return@edit
            val next = read.envelope.copy(
                results = read.envelope.results.map { record ->
                    if (record.refreshing && record.refreshGeneration == expectedGeneration) record.copy(refreshing = false, refreshGeneration = null)
                    else record
                },
                bindings = read.envelope.bindings.map { binding ->
                    if (binding.refreshing && binding.refreshGeneration == expectedGeneration) binding.copy(refreshing = false, refreshGeneration = null)
                    else binding
                },
            )
            val encoded = encodeSharedWeatherCache(boundSharedWeatherCache(next)) ?: return@edit
            preferences[Keys.sharedWeatherCache] = encoded
            saved = true
        }
        return saved
    }

    suspend fun enqueueManualRefreshRequest(
        appWidgetId: Int?,
        expectedIncarnation: String?,
        expectedRevision: Long,
        categoryNames: List<String>,
        weather: Boolean,
        rainAlert: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
    ): Long? {
        var generation: Long? = null
        dataStore.edit { preferences ->
            val common = decodeCommonSettings(preferences)
            val config = decodeWidgetInstanceConfig(preferences[Keys.widgetInstanceConfig], json)
            val currentRecord = appWidgetId?.let { id -> config.envelope.records.firstOrNull { it.appWidgetId == id } }
            if (appWidgetId != null && (currentRecord?.incarnation != expectedIncarnation || (currentRecord?.revision ?: 0L) != expectedRevision)) return@edit
            val currentUserConfig = currentRecord?.toUserWidgetConfig()
            val commonRainFingerprint = effectiveRainSettingsFingerprint(common)
            val effectiveRainFingerprint = effectiveRainSettingsFingerprint(common, currentRecord?.enabled == true, currentUserConfig)
            val rainScopeToken = if (!rainAlert) null else if (
                appWidgetId == null || currentRecord?.enabled != true || effectiveRainFingerprint == commonRainFingerprint
            ) {
                "common|${effectiveCommonBindingRevision(common)}"
            } else {
                "$appWidgetId|$expectedIncarnation|${effectiveRainBindingRevision(common, true, currentUserConfig)}"
            }
            val request = ManualRefreshRequest(
                requestId = UUID.randomUUID().toString(),
                appWidgetId = appWidgetId,
                incarnation = expectedIncarnation,
                configRevision = expectedRevision,
                categoryNames = categoryNames.distinct().sorted(),
                weather = weather,
                rainAlert = rainAlert,
                force = true,
                createdAtMillis = nowMillis,
                rainScopeToken = rainScopeToken,
                weatherSettingsFingerprint = if (weather) effectiveWeatherSettingsFingerprint(
                    common, currentRecord?.enabled == true, currentUserConfig,
                ) else null,
            )
            val read = decodeManualRefreshRequests(preferences[Keys.pendingManualRefreshRequests])
            if (!read.writable) return@edit
            val existingIndex = read.envelope.requests.indexOfFirst { queued ->
                !queued.rainAlertScheduled &&
                queued.appWidgetId == request.appWidgetId && queued.incarnation == request.incarnation &&
                queued.configRevision == request.configRevision && queued.categoryNames == request.categoryNames &&
                    queued.weather == request.weather && queued.rainAlert == request.rainAlert && queued.force == request.force &&
                    queued.rainScopeToken == request.rainScopeToken
            }
            val requests = read.envelope.requests.toMutableList()
            if (existingIndex < 0) {
                if (requests.size >= MAX_MANUAL_REFRESH_REQUESTS) return@edit
                requests += request
            }
            val encoded = encodeManualRefreshRequests(ManualRefreshRequestEnvelope(requests = requests)) ?: return@edit
            val oldGeneration = preferences[Keys.refreshGeneration] ?: 0L
            val active = preferences[Keys.refreshQueued] == true || preferences[Keys.newsRefreshing] == true ||
                preferences[Keys.weatherRefreshing] == true
            val next = if (active) oldGeneration else nextGeneration(oldGeneration)
            if (!active) {
                preferences[Keys.refreshGeneration] = next
                clearStaleNewsRefreshingMarkers(preferences, next)
                clearStaleSharedWeatherMarkers(preferences, next)
                preferences[Keys.refreshStartedAtMillis] = 0L
                preferences[Keys.newsRefreshing] = false
                preferences[Keys.weatherRefreshing] = false
            }
            preferences[Keys.pendingManualRefreshRequests] = encoded
            preferences[Keys.refreshQueued] = true
            preferences[Keys.refreshQueuedAtMillis] = nowMillis
            generation = next
        }
        return generation
    }

    suspend fun claimPendingManualRefreshRequests(expectedGeneration: Long, liveWidgetIds: Set<Int>): List<ManualRefreshRequest> {
        var claimed = emptyList<ManualRefreshRequest>()
        dataStore.edit { preferences ->
            if (!generationMatches(preferences, expectedGeneration)) return@edit
            val read = decodeManualRefreshRequests(preferences[Keys.pendingManualRefreshRequests])
            if (!read.writable) return@edit
            val config = decodeWidgetInstanceConfig(preferences[Keys.widgetInstanceConfig], json)
            val common = decodeCommonSettings(preferences)
            val valid = read.envelope.requests.mapNotNull { request ->
                val id = request.appWidgetId
                val record = id?.let { config.envelope.records.firstOrNull { row -> row.appWidgetId == it } }
                if (id != null && (id !in liveWidgetIds || record?.incarnation != request.incarnation)) return@mapNotNull null
                val currentRainFingerprint = effectiveRainSettingsFingerprint(common, record?.enabled == true, record?.toUserWidgetConfig())
                val expectedRainScope = if (!request.rainAlert) null else if (
                    id == null || record?.enabled != true || currentRainFingerprint == effectiveRainSettingsFingerprint(common)
                ) {
                    "common|${effectiveCommonBindingRevision(common)}"
                } else {
                    "$id|${record.incarnation}|${effectiveRainBindingRevision(common, true, record.toUserWidgetConfig())}"
                }
                val storedRainScope = if (!request.rainAlert) null else request.rainScopeToken ?: if (id == null) {
                    "common|${request.configRevision}"
                } else {
                    "$id|${request.incarnation}|${request.configRevision}"
                }
                val currentCategories = if (record?.enabled == true) record.selectedCategories.toSet() else common.selectedCategories.map { it.name }.toSet()
                val retainedCategories = request.categoryNames.filter { it in currentCategories }
                val currentWeatherFingerprint = effectiveWeatherSettingsFingerprint(common, record?.enabled == true, record?.toUserWidgetConfig())
                val weatherStillMatches = request.weather &&
                    request.weatherSettingsFingerprint?.let { it == currentWeatherFingerprint } ?: true
                val rainStillMatches = request.rainAlert && (storedRainScope == expectedRainScope ||
                    request.rainScopeToken == null && (id == null || request.configRevision == (record?.revision ?: 0L)))
                request.copy(
                    configRevision = record?.revision ?: 0L,
                    categoryNames = retainedCategories,
                    weather = weatherStillMatches,
                    rainAlert = rainStillMatches,
                    rainAlertScheduled = request.rainAlertScheduled && rainStillMatches,
                    rainScopeToken = expectedRainScope.takeIf { rainStillMatches },
                    weatherSettingsFingerprint = currentWeatherFingerprint.takeIf { weatherStillMatches },
                ).takeIf { it.categoryNames.isNotEmpty() || it.weather || it.rainAlert }
            }
            val claimable = valid.filter(::hasRunnableManualIntent)
            val claimedIds = claimable.filter { it.claimedGeneration == null || it.claimedGeneration != expectedGeneration }
                .mapTo(mutableSetOf()) { it.requestId }
            val updated = valid.map { request ->
                when {
                    request.requestId in claimedIds -> request.copy(claimedGeneration = expectedGeneration)
                    !hasRunnableManualIntent(request) -> request.copy(claimedGeneration = null)
                    else -> request
                }
            }
            val encoded = encodeManualRefreshRequests(ManualRefreshRequestEnvelope(requests = updated)) ?: return@edit
            preferences[Keys.pendingManualRefreshRequests] = encoded
            claimed = updated.filter { it.claimedGeneration == expectedGeneration && hasRunnableManualIntent(it) }
        }
        return claimed
    }

    suspend fun hasPendingManualRefreshRequests(): Boolean {
        val raw = dataStore.data.first()[Keys.pendingManualRefreshRequests]
        val read = decodeManualRefreshRequests(raw)
        return read.writable && read.envelope.requests.any(::hasRunnableManualIntent)
    }

    suspend fun currentManualRefreshRequests(): ManualRefreshRequestRead =
        decodeManualRefreshRequests(dataStore.data.first()[Keys.pendingManualRefreshRequests])

    suspend fun releaseManualRefreshRequests(requestIds: Set<String>, expectedGeneration: Long) {
        if (requestIds.isEmpty()) return
        dataStore.edit { preferences ->
            if (!generationMatches(preferences, expectedGeneration)) return@edit
            val read = decodeManualRefreshRequests(preferences[Keys.pendingManualRefreshRequests])
            if (!read.writable) return@edit
            val updated = read.envelope.requests.map { request ->
                if (request.requestId in requestIds && request.claimedGeneration == expectedGeneration) {
                    request.copy(claimedGeneration = null)
                } else request
            }
            encodeManualRefreshRequests(ManualRefreshRequestEnvelope(requests = updated))
                ?.let { preferences[Keys.pendingManualRefreshRequests] = it }
        }
    }

    suspend fun acknowledgeManualRefreshRequests(requestIds: Set<String>, expectedGeneration: Long): Boolean {
        if (requestIds.isEmpty()) return true
        var saved = false
        dataStore.edit { preferences ->
            if (!generationMatches(preferences, expectedGeneration)) return@edit
            val read = decodeManualRefreshRequests(preferences[Keys.pendingManualRefreshRequests])
            if (!read.writable) return@edit
            val updated = read.envelope.requests.filterNot { request ->
                request.requestId in requestIds && request.claimedGeneration == expectedGeneration
            }
            val encoded = encodeManualRefreshRequests(ManualRefreshRequestEnvelope(requests = updated)) ?: return@edit
            preferences[Keys.pendingManualRefreshRequests] = encoded
            saved = true
        }
        return saved
    }

    suspend fun settleManualRefreshRequests(requestIds: Set<String>, expectedGeneration: Long): Boolean {
        if (requestIds.isEmpty()) return true
        var saved = false
        dataStore.edit { preferences ->
            if (!generationMatches(preferences, expectedGeneration)) return@edit
            val read = decodeManualRefreshRequests(preferences[Keys.pendingManualRefreshRequests])
            if (!read.writable) return@edit
            val updated = read.envelope.requests.mapNotNull { request ->
                if (request.requestId !in requestIds || request.claimedGeneration != expectedGeneration) request
                else if (request.categoryNames.isEmpty() && !request.weather && !request.rainAlert) null
                else request.copy(claimedGeneration = null)
            }
            preferences[Keys.pendingManualRefreshRequests] = encodeManualRefreshRequests(
                ManualRefreshRequestEnvelope(requests = updated),
            ) ?: return@edit
            saved = true
        }
        return saved
    }

    suspend fun markManualRainRequestsScheduled(
        requestIds: Set<String>,
        expectedGeneration: Long?,
        scheduled: Boolean = true,
    ): Boolean {
        if (requestIds.isEmpty()) return true
        var saved = false
        dataStore.edit { preferences ->
            if (expectedGeneration != null && !generationMatches(preferences, expectedGeneration)) return@edit
            val read = decodeManualRefreshRequests(preferences[Keys.pendingManualRefreshRequests])
            if (!read.writable) return@edit
            val next = read.envelope.copy(requests = read.envelope.requests.map { request ->
                if (request.requestId in requestIds && (expectedGeneration == null || request.claimedGeneration == expectedGeneration)) {
                    request.copy(rainAlertScheduled = scheduled)
                } else request
            })
            preferences[Keys.pendingManualRefreshRequests] = encodeManualRefreshRequests(next) ?: return@edit
            saved = true
        }
        return saved
    }

    suspend fun completeManualRainRequests(requestIds: Set<String>): Boolean {
        if (requestIds.isEmpty()) return true
        var saved = false
        dataStore.edit { preferences ->
            val read = decodeManualRefreshRequests(preferences[Keys.pendingManualRefreshRequests])
            if (!read.writable) return@edit
            val updated = read.envelope.requests.mapNotNull { request ->
                if (request.requestId !in requestIds) request
                else request.copy(rainAlert = false, rainAlertScheduled = false, rainScopeToken = null)
                    .takeIf { it.categoryNames.isNotEmpty() || it.weather }
            }
            preferences[Keys.pendingManualRefreshRequests] = encodeManualRefreshRequests(
                ManualRefreshRequestEnvelope(requests = updated),
            ) ?: return@edit
            saved = true
        }
        return saved
    }

    suspend fun resetScheduledManualRainRequests() {
        dataStore.edit { preferences ->
            val read = decodeManualRefreshRequests(preferences[Keys.pendingManualRefreshRequests])
            if (!read.writable) return@edit
            val updated = read.envelope.requests.map { request ->
                if (request.rainAlertScheduled) request.copy(rainAlertScheduled = false) else request
            }
            encodeManualRefreshRequests(ManualRefreshRequestEnvelope(requests = updated))
                ?.let { preferences[Keys.pendingManualRefreshRequests] = it }
        }
    }

    suspend fun completeManualRefreshProgress(
        requestIds: Set<String>,
        expectedGeneration: Long,
        completedCategories: Set<NewsCategory> = emptySet(),
        completedWeatherRequestIds: Set<String> = emptySet(),
    ): Boolean {
        if (requestIds.isEmpty()) return true
        var saved = false
        dataStore.edit { preferences ->
            if (!generationMatches(preferences, expectedGeneration)) return@edit
            val read = decodeManualRefreshRequests(preferences[Keys.pendingManualRefreshRequests])
            if (!read.writable) return@edit
            val updated = read.envelope.requests.mapNotNull { request ->
                if (request.requestId !in requestIds || request.claimedGeneration != expectedGeneration) request
                else {
                    val remainingCategories = request.categoryNames.filterNot { name ->
                        NewsCategory.fromName(name)?.let { it in completedCategories } == true
                    }
                    val next = request.copy(
                        categoryNames = remainingCategories,
                        weather = request.weather && request.requestId !in completedWeatherRequestIds,
                        weatherSettingsFingerprint = request.weatherSettingsFingerprint
                            .takeIf { request.weather && request.requestId !in completedWeatherRequestIds },
                    )
                    next.takeIf { it.categoryNames.isNotEmpty() || it.weather || it.rainAlert }
                }
            }
            preferences[Keys.pendingManualRefreshRequests] = encodeManualRefreshRequests(
                ManualRefreshRequestEnvelope(requests = updated),
            ) ?: return@edit
            saved = true
        }
        return saved
    }

    suspend fun discardManualRefreshRequestsIfNoWidgets(expectedGeneration: Long) {
        dataStore.edit { preferences ->
            if (!generationMatches(preferences, expectedGeneration)) return@edit
            preferences.remove(Keys.pendingManualRefreshRequests)
        }
    }

    suspend fun updateNewsCategoriesRefreshing(categories: Set<NewsCategory>, refreshing: Boolean, expectedGeneration: Long): Boolean {
        if (categories.isEmpty()) return true
        var saved = false
        dataStore.edit { preferences ->
            if (!generationMatches(preferences, expectedGeneration)) return@edit
            val common = decodeCommonSettings(preferences)
            val read = decodeNewsCategoryCache(preferences[Keys.newsCategoryCache], common.news, json)
            if (!read.writable) return@edit
            val byName = read.envelope.records.associateBy { it.categoryName }.toMutableMap()
            categories.forEach { category ->
                val previous = byName[category.name] ?: NewsCategoryCacheRecord(category.name, emptyList())
                if (refreshing) {
                    byName[category.name] = previous.copy(refreshing = true, refreshGeneration = expectedGeneration)
                } else if (previous.refreshGeneration == expectedGeneration) {
                    byName[category.name] = previous.copy(refreshing = false, refreshGeneration = null)
                }
            }
            val encoded = encodeNewsCategoryCache(boundNewsCategoryCache(NewsCategoryCacheEnvelope(records = byName.values.toList())), json)
                ?: return@edit
            preferences[Keys.newsCategoryCache] = encoded
            saved = true
        }
        return saved
    }

    suspend fun saveNewsCategoryResults(
        updates: List<NewsCategoryFetchUpdate>,
        expectedGeneration: Long,
        activeWidgetIds: Set<Int>? = null,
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
                    lastAttemptAtMillis = update.updatedAtMillis,
                    lastError = if (incoming?.isNotEmpty() == true) null else NEWS_CATEGORY_ERROR_MESSAGE,
                    retryPending = update.retryPending,
                    unresolvedFailure = update.unresolvedFailure,
                    refreshing = false,
                )
            }
            val envelope = boundNewsCategoryCache(NewsCategoryCacheEnvelope(records = byName.values.toList()))
            val encoded = encodeNewsCategoryCache(envelope, json) ?: return@edit
            val configRead = decodeWidgetInstanceConfig(preferences[Keys.widgetInstanceConfig], json)
            if (!configRead.writable) return@edit
            val managementCategories = if (activeWidgetIds == null) {
                buildSet {
                    if (common.newsManagementEnabled) addAll(common.selectedCategories)
                    configRead.envelope.records.filter { it.enabled && it.newsManagementEnabledOverride == true }
                        .forEach { addAll(it.selectedCategories.mapNotNull(NewsCategory::fromName)) }
                }
            } else managedNewsCategoriesForLiveWidgets(
                common.selectedCategories,
                common.newsManagementEnabled,
                configRead.envelope.records,
                activeWidgetIds,
            )
            if (managementCategories.isNotEmpty()) {
                val oldManagement = decodeNewsManagement(preferences[Keys.newsManagement], json)
                if (!oldManagement.writable) {
                    preferences[Keys.newsManagementStorageError] = true
                } else {
                    val allArticles = envelope.records.filter { NewsCategory.fromName(it.categoryName) in managementCategories }
                        .flatMap { it.items }.distinctBy { it.url }
                    val successfulArticles = updates.flatMap { update ->
                        update.items?.takeIf { it.isNotEmpty() && update.category in managementCategories }
                            ?.let(::sanitizeNewsItems).orEmpty()
                    }.distinctBy { it.url }
                    val articlesToIngest = if (oldManagement.envelope.initialized) successfulArticles else allArticles
                    val nextManagement = ingestManagedNews(
                        oldManagement.envelope,
                        articlesToIngest,
                        updates.maxOfOrNull { it.updatedAtMillis } ?: System.currentTimeMillis(),
                    )
                    val encodedManagement = encodeNewsManagement(nextManagement, json)
                    if (encodedManagement == null) preferences[Keys.newsManagementStorageError] = true
                    else {
                        preferences[Keys.newsManagement] = encodedManagement
                        preferences.remove(Keys.newsManagementStorageError)
                    }
                }
            }
            val commonCategories = common.selectedCategories
            val commonUpdates = updates.filter { it.category in commonCategories }
            val commonSucceeded = commonUpdates.filter { it.items?.isNotEmpty() == true }.map { it.category }.toSet()
            val allCommonSucceeded = commonCategories.isNotEmpty() && commonSucceeded.containsAll(commonCategories)
            val projection = projectNewsForCategories(
                categories = commonCategories,
                envelope = envelope,
                legacyNews = common.news,
                includeUncategorizedLegacy = !allCommonSucceeded,
            )
            val legacy = preparePersistedNewsCache(projection, json)
            preferences[Keys.newsCategoryCache] = encoded
            if (legacy != null) preferences[Keys.newsJson] = legacy.encodedJson
            else if (allCommonSucceeded) preferences.remove(Keys.newsJson)
            val commonRecords = envelope.records.filter { it.categoryName in commonCategories.map(NewsCategory::name) }
            val newest = commonRecords.map { it.successAtMillis }.filter { it > 0L }.minOrNull() ?: 0L
            preferences[Keys.newsUpdatedAtMillis] = newest
            preferences[Keys.newsRefreshing] = false
            val hasError = commonRecords.any { it.lastError != null }
            if (hasError) preferences[Keys.lastNewsError] = NEWS_CATEGORY_ERROR_MESSAGE
            else preferences.remove(Keys.lastNewsError)
            val retries = commonRecords.filter { it.retryPending }.mapNotNullTo(mutableSetOf()) { NewsCategory.fromName(it.categoryName) }
            val unresolved = commonRecords.filter { it.unresolvedFailure }.mapNotNullTo(mutableSetOf()) { NewsCategory.fromName(it.categoryName) }
            updateRefreshRetryTargets(preferences, newsCategories = retries, unresolvedNewsCategories = unresolved)
            saved = true
        }
        return saved
    }

    suspend fun updateNewsManagementOptions(
        appWidgetId: Int,
        expectedIncarnation: String?,
        expectedRevision: Long,
        enabled: Boolean,
        unreadOnly: Boolean,
        includeKeywords: String,
        excludeKeywords: String,
        useCommon: Boolean = false,
        activeWidgetIds: Set<Int>? = null,
    ): Boolean {
        if (!isValidNewsKeywordList(includeKeywords) || !isValidNewsKeywordList(excludeKeywords)) return false
        var saved = false
        dataStore.edit { preferences ->
            val common = decodeCommonSettings(preferences)
            val configRead = decodeWidgetInstanceConfig(preferences[Keys.widgetInstanceConfig], json)
            if (!configRead.writable) return@edit
            val instanceRead = if (appWidgetId > 0) {
                val read = configRead
                val current = read.envelope.records.firstOrNull { it.appWidgetId == appWidgetId && it.enabled }
                if (current == null || current.incarnation != expectedIncarnation ||
                    current.revision != expectedRevision) return@edit
                read
            } else null
            val cacheRead = decodeNewsCategoryCache(preferences[Keys.newsCategoryCache], common.news, json)
            val managementRead = decodeNewsManagement(preferences[Keys.newsManagement], json)
            if (enabled && !cacheRead.writable) {
                preferences[Keys.newsManagementStorageError] = true
                return@edit
            }
            val currentRecords = configRead.envelope.records
            val prospectiveRecords = if (appWidgetId <= 0) currentRecords else currentRecords.map { record ->
                if (record.appWidgetId != appWidgetId) record
                else record.copy(newsManagementEnabledOverride = if (useCommon) null else enabled)
            }
            val prospectiveCommonEnabled = if (appWidgetId <= 0) enabled else common.newsManagementEnabled
            val consumers = (activeWidgetIds ?: buildSet {
                if (appWidgetId > 0) add(appWidgetId)
                if (prospectiveCommonEnabled) addAll(currentRecords.filter { it.enabled }.map { it.appWidgetId })
            }).toSet()
            val categoriesToBaseline = if (activeWidgetIds == null && appWidgetId <= 0 && prospectiveCommonEnabled) {
                common.selectedCategories + prospectiveRecords.filter { it.enabled && it.newsManagementEnabledOverride == true }
                    .flatMap { it.selectedCategories.mapNotNull(NewsCategory::fromName) }
            } else managedNewsCategoriesForLiveWidgets(
                common.selectedCategories,
                prospectiveCommonEnabled,
                prospectiveRecords,
                consumers,
            )
            var management = managementRead.envelope
            if (enabled && managementRead.writable && categoriesToBaseline.isNotEmpty()) {
                val articles = cacheRead.envelope.records
                    .filter { NewsCategory.fromName(it.categoryName) in categoriesToBaseline }
                    .flatMap { it.items }.distinctBy { it.url }
                management = ensureManagedNewsBaseline(management, articles, System.currentTimeMillis().coerceAtLeast(1L))
            }
            val stateEncoded = if (managementRead.writable) encodeNewsManagement(management, json) else null
            if (enabled && stateEncoded == null) {
                preferences[Keys.newsManagementStorageError] = true
                return@edit
            }
            if (!managementRead.writable || stateEncoded == null) preferences[Keys.newsManagementStorageError] = true
            if (appWidgetId <= 0) {
                val commonBackupFieldsChanged = common.newsManagementEnabled != enabled ||
                    common.newsUnreadOnly != unreadOnly || common.newsIncludeKeywords != includeKeywords ||
                    common.newsExcludeKeywords != excludeKeywords
                preferences[Keys.newsManagementEnabled] = enabled
                preferences[Keys.newsUnreadOnly] = unreadOnly
                preferences[Keys.newsIncludeKeywords] = includeKeywords
                preferences[Keys.newsExcludeKeywords] = excludeKeywords
                if (commonBackupFieldsChanged) incrementSettingsBackupRevision(preferences)
            } else {
                val read = instanceRead ?: return@edit
                val record = read.envelope.records.firstOrNull { it.appWidgetId == appWidgetId && it.enabled } ?: return@edit
                val updated = record.copy(
                    revision = nextWidgetConfigRevision(record.revision),
                    newsManagementEnabledOverride = if (useCommon) null else enabled,
                    newsUnreadOnlyOverride = if (useCommon) null else unreadOnly,
                    newsIncludeKeywordsOverride = if (useCommon) null else includeKeywords,
                    newsExcludeKeywordsOverride = if (useCommon) null else excludeKeywords,
                )
                val encoded = encodeWidgetInstanceConfig(read.envelope.copy(records = read.envelope.records.map {
                    if (it.appWidgetId == appWidgetId) updated else it
                }), json) ?: return@edit
                preferences[Keys.widgetInstanceConfig] = encoded
            }
            if (stateEncoded != null) {
                preferences[Keys.newsManagement] = stateEncoded
                preferences.remove(Keys.newsManagementStorageError)
            }
            saved = true
        }
        return saved
    }

    suspend fun setManagedNewsState(url: String, readState: Boolean? = null, savedState: Boolean? = null): Boolean {
        if (!isAllowedExternalUrl(url)) return false
        var saved = false
        dataStore.edit { preferences ->
            val current = decodeNewsManagement(preferences[Keys.newsManagement], json)
            if (!current.writable) {
                preferences[Keys.newsManagementStorageError] = true
                return@edit
            }
            val next = mutateManagedNews(current.envelope, url, readState, savedState) ?: return@edit
            if (next.records.count { it.isSaved } > MAX_MANAGED_NEWS_RECORDS) return@edit
            val encoded = encodeNewsManagement(next, json)
            if (encoded == null) {
                preferences[Keys.newsManagementStorageError] = true
                return@edit
            }
            preferences[Keys.newsManagement] = encoded
            preferences.remove(Keys.newsManagementStorageError)
            saved = true
        }
        return saved
    }

    suspend fun encodeSettingsBackup(liveWidgetIds: IntArray): String? {
        val stored = dataStore.data.first()
        val common = decodeCommonSettings(stored)
        val configRead = decodeWidgetInstanceConfig(stored[Keys.widgetInstanceConfig], json)
        if (!configRead.writable) return null
        val records = configRead.envelope.records.associateBy { it.appWidgetId }
        val profiles = liveWidgetIds.distinct().filter { it > 0 }.mapNotNull { id ->
            val record = records[id] ?: return@mapNotNull null
            settingsBackupProfileForRecord(common, record)
        }
        return com.tksapec.ywidget.data.encodeSettingsBackup(
            SettingsBackupDocument(common = toSettingsBackupProfile(common), personalProfiles = profiles),
        )
    }

    suspend fun currentSettingsBackupProfile(): SettingsBackupProfile =
        toSettingsBackupProfile(currentSettings())

    suspend fun currentWidgetSettingsBackupProfile(appWidgetId: Int): SettingsBackupProfile? {
        val settings = currentSettingsForWidget(appWidgetId)
        return if (settings.personalizationEnabled) toSettingsBackupProfile(settings) else currentSettingsBackupProfile()
    }

    suspend fun currentWidgetBackupSnapshot(appWidgetId: Int): Pair<SettingsBackupExpectedScope, SettingsBackupProfile> {
        val snapshot = currentSettingsBackupPreviewSnapshot(setOf(appWidgetId))
        val widget = snapshot.widgets[appWidgetId]
            ?: SettingsBackupWidgetSnapshot(SettingsBackupExpectedScope(null, 0L), snapshot.common.profile)
        return widget.scope to widget.profile
    }

    suspend fun currentSettingsBackupPreviewSnapshot(liveWidgetIds: Set<Int>): SettingsBackupPreviewSnapshot {
        val stored = dataStore.data.first()
        val common = decodeCommonSettings(stored)
        val configRead = decodeWidgetInstanceConfig(stored[Keys.widgetInstanceConfig], json)
        if (!configRead.writable) error("Widget settings store is not writable")
        val records = configRead.envelope.records.associateBy { it.appWidgetId }
        val liveIds = liveWidgetIds.filter { it > 0 }.toSet()
        val widgets = liveIds.associateWith { id ->
            val record = records[id]
            val profile = if (record?.enabled == true) settingsBackupProfileForRecord(common, record)
                else toSettingsBackupProfile(common)
            SettingsBackupWidgetSnapshot(
                SettingsBackupExpectedScope(record?.incarnation, record?.revision ?: 0L),
                profile,
            )
        }
        return SettingsBackupPreviewSnapshot(
            liveWidgetIds = liveIds,
            common = SettingsBackupCommonSnapshot(
                revision = stored[Keys.settingsBackupRevision] ?: 0L,
                profile = toSettingsBackupProfile(common),
            ),
            widgets = widgets,
        )
    }

    suspend fun applySettingsBackup(
        backup: SettingsBackupDocument,
        profileAssignments: Map<Int, Int>,
        expectedScopes: Map<Int, SettingsBackupExpectedScope>,
        liveWidgetIds: Set<Int>,
        expectedCommon: SettingsBackupCommonSnapshot,
    ): Boolean {
        if (!validateSettingsBackup(backup) ||
            profileAssignments.size > backup.personalProfiles.size ||
            profileAssignments.values.any { it !in backup.personalProfiles.indices } ||
            profileAssignments.keys.any { it <= 0 } ||
            profileAssignments.values.distinct().size != profileAssignments.size ||
            !liveWidgetIds.containsAll(profileAssignments.keys) ||
            profileAssignments.keys.size != expectedScopes.size ||
            expectedScopes.keys != profileAssignments.keys) return false
        var applied = false
        dataStore.edit { preferences ->
            if ((preferences[Keys.settingsBackupRevision] ?: 0L) != expectedCommon.revision ||
                toSettingsBackupProfile(decodeCommonSettings(preferences)) != expectedCommon.profile) return@edit
            val instanceRead = decodeWidgetInstanceConfig(preferences[Keys.widgetInstanceConfig], json)
            if (!instanceRead.writable) return@edit
            profileAssignments.forEach { (id, _) ->
                val record = instanceRead.envelope.records.firstOrNull { it.appWidgetId == id }
                val expected = expectedScopes[id] ?: return@edit
                if (expected.incarnation == null) {
                    if (expected.revision != 0L || record != null) return@edit
                } else if (record == null || record.incarnation != expected.incarnation || record.revision != expected.revision) {
                    return@edit
                }
            }
            val originalById = instanceRead.envelope.records.associateBy { it.appWidgetId }
            val updatedRecords = instanceRead.envelope.records.toMutableList()
            for ((id, profileIndex) in profileAssignments) {
                val profile = backup.personalProfiles[profileIndex]
                val overrides = profile.overrides ?: legacyExplicitOverrides(profile)
                val original = originalById[id]
                val updated = (original ?: WidgetInstanceConfigRecord(
                    appWidgetId = id,
                    incarnation = UUID.randomUUID().toString(),
                    revision = 0L,
                    enabled = false,
                    selectedCategories = profile.selectedCategories,
                    displayCount = profile.displayCount,
                    displayStyle = profile.displayStyle,
                    launcherAppSlots = profile.launcherAppSlots,
                )).copy(
                    revision = if (original == null) 1L else nextWidgetConfigRevision(original.revision),
                    enabled = true,
                    selectedCategories = profile.selectedCategories,
                    displayCount = profile.displayCount,
                    displayStyle = profile.displayStyle,
                    launcherAppSlots = normalizeLauncherAppSlots(profile.launcherAppSlots),
                    weatherLocationModeOverride = overrides.weatherLocationMode,
                    fixedLocationQueryOverride = overrides.fixedLocationQuery,
                    rainAlertEnabledOverride = overrides.rainAlertEnabled,
                    updateIntervalMinutesOverride = overrides.updateIntervalMinutes,
                    weatherForecastEnabledOverride = overrides.weatherForecastEnabled,
                    newsManagementEnabledOverride = overrides.newsManagementEnabled,
                    newsUnreadOnlyOverride = overrides.newsUnreadOnly,
                    newsIncludeKeywordsOverride = overrides.newsIncludeKeywords,
                    newsExcludeKeywordsOverride = overrides.newsExcludeKeywords,
                )
                if (original == null) updatedRecords += updated else {
                    val index = updatedRecords.indexOfFirst { it.appWidgetId == id }
                    updatedRecords[index] = updated
                }
            }
            val encodedInstances = encodeWidgetInstanceConfig(instanceRead.envelope.copy(records = updatedRecords), json)
                ?: return@edit
            val common = backup.common
            val previousMode = WeatherLocationMode.fromName(preferences[Keys.weatherLocationMode] ?: WeatherLocationMode.Disabled.name)
            val previousQuery = preferences[Keys.fixedLocationQuery].orEmpty()
            val previousRainEnabled = preferences[Keys.rainAlertEnabled] ?: false
            val previousForecastEnabled = preferences[Keys.weatherForecastEnabled] ?: false
            val previousCategories = decodeCategories(preferences[Keys.selectedCategories], NewsCategory.Top)
            var personalWeatherChanged = false
            var personalRainChanged = false
            for ((id, profileIndex) in profileAssignments) {
                val profile = backup.personalProfiles[profileIndex]
                val overrides = profile.overrides ?: legacyExplicitOverrides(profile)
                val oldRecord = originalById[id]
                personalWeatherChanged = personalWeatherChanged || oldRecord == null ||
                    oldRecord.weatherLocationModeOverride != overrides.weatherLocationMode ||
                    oldRecord.fixedLocationQueryOverride != overrides.fixedLocationQuery ||
                    oldRecord.weatherForecastEnabledOverride != overrides.weatherForecastEnabled
                personalRainChanged = personalRainChanged || oldRecord == null ||
                    oldRecord.weatherLocationModeOverride != overrides.weatherLocationMode ||
                    oldRecord.fixedLocationQueryOverride != overrides.fixedLocationQuery ||
                    oldRecord.rainAlertEnabledOverride != overrides.rainAlertEnabled
            }
            val categories = common.selectedCategories.mapNotNull { name -> NewsCategory.entries.firstOrNull { it.name == name } }
            preferences[Keys.selectedCategories] = categories.joinToString(",") { it.name }
            preferences[Keys.category] = orderedCategories(categories.toSet()).first().name
            preferences[Keys.displayCount] = common.displayCount
            preferences[Keys.displayStyle] = common.displayStyle
            preferences[Keys.updateIntervalMinutes] = common.updateIntervalMinutes
            preferences[Keys.weatherLocationMode] = common.weatherLocationMode
            preferences[Keys.weatherEnabled] = common.weatherLocationMode != WeatherLocationMode.Disabled.name
            preferences[Keys.fixedLocationQuery] = common.fixedLocationQuery.trim()
            preferences[Keys.weatherForecastEnabled] = common.weatherForecastEnabled
            preferences[Keys.rainAlertEnabled] = common.rainAlertEnabled
            preferences[Keys.newsManagementEnabled] = common.newsManagementEnabled
            preferences[Keys.newsUnreadOnly] = common.newsUnreadOnly
            preferences[Keys.newsIncludeKeywords] = common.newsIncludeKeywords
            preferences[Keys.newsExcludeKeywords] = common.newsExcludeKeywords
            preferences[Keys.economyModeEnabled] = common.economyModeEnabled
            preferences[Keys.launcherAppSlotsJson] = json.encodeToString(normalizeLauncherAppSlots(common.launcherAppSlots))
            preferences.remove(Keys.launcherAppsJson)
            preferences[Keys.widgetInstanceConfig] = encodedInstances
            if (previousMode != WeatherLocationMode.fromName(common.weatherLocationMode) ||
                previousQuery != common.fixedLocationQuery) {
                invalidateRefreshGeneration(preferences)
                clearWeatherCache(preferences)
                clearRainAlertCache(preferences)
                preferences.remove(Keys.fixedLatitude)
                preferences.remove(Keys.fixedLongitude)
                preferences.remove(Keys.locationLabel)
            }
            if (previousCategories != categories.toSet()) {
                invalidateRefreshGeneration(preferences)
                clearNewsCache(preferences)
            }
            if (previousForecastEnabled != common.weatherForecastEnabled) invalidateRefreshGeneration(preferences)
            if (personalWeatherChanged) invalidateRefreshGeneration(preferences)
            if (personalRainChanged) invalidateRainAlertGeneration(preferences)
            if (previousRainEnabled != common.rainAlertEnabled) {
                invalidateRainAlertGeneration(preferences)
                clearRainAlertCache(preferences)
            }
            val postRestoreManagementEnabled = managedNewsCategoriesForLiveWidgets(
                categories.toSet(),
                common.newsManagementEnabled,
                updatedRecords,
                liveWidgetIds,
            ).isNotEmpty()
            if (postRestoreManagementEnabled) {
                val cacheRead = decodeNewsCategoryCache(preferences[Keys.newsCategoryCache], decodeCommonSettings(preferences).news, json)
                val managementRead = decodeNewsManagement(preferences[Keys.newsManagement], json)
                if (!managementRead.writable) {
                    preferences[Keys.newsManagementStorageError] = true
                } else if (cacheRead.writable) {
                    val optedCategories = managedNewsCategoriesForLiveWidgets(
                        categories.toSet(), common.newsManagementEnabled, updatedRecords, liveWidgetIds,
                    )
                    val cachedArticles = cacheRead.envelope.records
                        .filter { NewsCategory.fromName(it.categoryName) in optedCategories }
                        .flatMap { it.items }.distinctBy { it.url }
                    val seeded = ensureManagedNewsBaseline(
                        managementRead.envelope,
                        cachedArticles,
                        System.currentTimeMillis().coerceAtLeast(1L),
                    )
                    encodeNewsManagement(seeded, json)?.let { preferences[Keys.newsManagement] = it }
                        ?: run { preferences[Keys.newsManagementStorageError] = true }
                }
            }
            incrementSettingsBackupRevision(preferences)
            applied = true
        }
        return applied
    }

    private fun toSettingsBackupProfile(settings: WidgetSettings): SettingsBackupProfile = SettingsBackupProfile(
        selectedCategories = orderedCategories(settings.selectedCategories).map { it.name },
        displayCount = settings.displayCount,
        displayStyle = settings.displayStyle.name,
        launcherAppSlots = normalizeLauncherAppSlots(settings.launcherAppSlots),
        updateIntervalMinutes = normalizeUpdateIntervalMinutes(settings.updateIntervalMinutes),
        weatherLocationMode = settings.weatherLocationMode.name,
        fixedLocationQuery = settings.fixedLocationQuery,
        weatherForecastEnabled = settings.weatherForecastEnabled,
        rainAlertEnabled = settings.rainAlertEnabled,
        newsManagementEnabled = settings.newsManagementEnabled,
        newsUnreadOnly = settings.newsUnreadOnly,
        newsIncludeKeywords = settings.newsIncludeKeywords,
        newsExcludeKeywords = settings.newsExcludeKeywords,
        economyModeEnabled = settings.economyModeEnabled,
    )

    private fun settingsBackupProfileForRecord(
        common: WidgetSettings,
        record: WidgetInstanceConfigRecord,
    ): SettingsBackupProfile {
        val overrides = SettingsBackupOverrides(
            updateIntervalMinutes = record.updateIntervalMinutesOverride,
            weatherLocationMode = record.weatherLocationModeOverride,
            fixedLocationQuery = record.fixedLocationQueryOverride,
            weatherForecastEnabled = record.weatherForecastEnabledOverride,
            rainAlertEnabled = record.rainAlertEnabledOverride,
            newsManagementEnabled = record.newsManagementEnabledOverride,
            newsUnreadOnly = record.newsUnreadOnlyOverride,
            newsIncludeKeywords = record.newsIncludeKeywordsOverride,
            newsExcludeKeywords = record.newsExcludeKeywordsOverride,
        )
        return toSettingsBackupProfile(common).copy(
            selectedCategories = orderedCategories(record.selectedCategories.mapNotNull(NewsCategory::fromName).toSet())
                .map { it.name },
            displayCount = record.displayCount,
            displayStyle = DisplayStyle.fromName(record.displayStyle).name,
            launcherAppSlots = normalizeLauncherAppSlots(record.launcherAppSlots),
            updateIntervalMinutes = overrides.updateIntervalMinutes ?: common.updateIntervalMinutes,
            weatherLocationMode = overrides.weatherLocationMode ?: common.weatherLocationMode.name,
            fixedLocationQuery = overrides.fixedLocationQuery ?: common.fixedLocationQuery,
            weatherForecastEnabled = overrides.weatherForecastEnabled ?: common.weatherForecastEnabled,
            rainAlertEnabled = overrides.rainAlertEnabled ?: common.rainAlertEnabled,
            newsManagementEnabled = overrides.newsManagementEnabled ?: common.newsManagementEnabled,
            newsUnreadOnly = overrides.newsUnreadOnly ?: common.newsUnreadOnly,
            newsIncludeKeywords = overrides.newsIncludeKeywords ?: common.newsIncludeKeywords,
            newsExcludeKeywords = overrides.newsExcludeKeywords ?: common.newsExcludeKeywords,
            overrides = overrides,
        )
    }

    private fun legacyExplicitOverrides(profile: SettingsBackupProfile) = SettingsBackupOverrides(
        updateIntervalMinutes = profile.updateIntervalMinutes,
        weatherLocationMode = profile.weatherLocationMode,
        fixedLocationQuery = profile.fixedLocationQuery,
        weatherForecastEnabled = profile.weatherForecastEnabled,
        rainAlertEnabled = profile.rainAlertEnabled,
        newsManagementEnabled = profile.newsManagementEnabled,
        newsUnreadOnly = profile.newsUnreadOnly,
        newsIncludeKeywords = profile.newsIncludeKeywords,
        newsExcludeKeywords = profile.newsExcludeKeywords,
    )

    suspend fun widgetNewsProfiles(appWidgetIds: IntArray): List<WidgetNewsProfile> {
        if (appWidgetIds.isEmpty()) return emptyList()
        val preferences = dataStore.data.first()
        val common = decodeCommonSettings(preferences)
        val records = decodeWidgetInstanceConfig(preferences[Keys.widgetInstanceConfig], json).envelope.records.associateBy { it.appWidgetId }
        return appWidgetIds.distinct().filter { it > 0 }.map { id ->
            val record = records[id]
            if (record?.enabled == true) {
                val config = record.toUserWidgetConfig()
                WidgetNewsProfile(
                    id,
                    personalized = true,
                    categories = config.selectedCategories,
                    intervalMinutes = config.updateIntervalMinutesOverride ?: common.updateIntervalMinutes,
                    economyModeEnabled = common.economyModeEnabled,
                )
            } else {
                WidgetNewsProfile(
                    id, personalized = false, categories = common.selectedCategories,
                    intervalMinutes = common.updateIntervalMinutes, economyModeEnabled = common.economyModeEnabled,
                )
            }
        }
    }

    suspend fun pruneWidgetInstanceConfigs(liveAppWidgetIds: IntArray) {
        val live = liveAppWidgetIds.filter { it > 0 }.toSet()
        dataStore.edit { preferences ->
            val read = decodeWidgetInstanceConfig(preferences[Keys.widgetInstanceConfig], json)
            if (!read.writable) return@edit
            val retained = read.envelope.records.filter { it.appWidgetId in live }
            if (retained.size != read.envelope.records.size) {
                val encoded = encodeWidgetInstanceConfig(read.envelope.copy(records = retained), json) ?: return@edit
                preferences[Keys.widgetInstanceConfig] = encoded
            }
            val byId = retained.associateBy { it.appWidgetId }
            val commonSettings = decodeCommonSettings(preferences)
            val weather = decodeSharedWeatherCache(preferences[Keys.sharedWeatherCache])
            if (weather.writable) {
                val bindings = weather.envelope.bindings.filter { binding ->
                    val id = binding.appWidgetId ?: return@filter binding.effectiveSettingsFingerprint?.let {
                        it == effectiveWeatherSettingsFingerprint(commonSettings)
                    } ?: (binding.configRevision == effectiveCommonWeatherRevision(commonSettings))
                    if (id !in live) return@filter false
                    val record = byId[id]?.takeIf { it.enabled && it.incarnation == binding.incarnation } ?: return@filter false
                    binding.effectiveSettingsFingerprint?.let {
                        it == effectiveWeatherSettingsFingerprint(commonSettings, true, record.toUserWidgetConfig())
                    } ?: (binding.configRevision == record.revision)
                }
                val keys = bindings.flatMapTo(mutableSetOf()) { listOfNotNull(it.requestKey, it.forecastRequestKey) }
                val next = boundSharedWeatherCache(weather.envelope.copy(
                    bindings = bindings,
                    results = weather.envelope.results.filter { it.requestKey in keys },
                ))
                encodeSharedWeatherCache(next)?.let { preferences[Keys.sharedWeatherCache] = it }
            }
            val rain = decodeSharedRainCache(preferences[Keys.sharedRainCache])
            if (rain.writable) {
                val bindings = rain.envelope.bindings.filter { binding ->
                    val id = binding.appWidgetId ?: return@filter binding.effectiveSettingsFingerprint?.let {
                        it == effectiveRainSettingsFingerprint(commonSettings)
                    } ?: (binding.configRevision == effectiveCommonRainRevision(commonSettings))
                    if (id !in live) return@filter false
                    val record = byId[id]?.takeIf { it.enabled && it.incarnation == binding.incarnation } ?: return@filter false
                    binding.effectiveSettingsFingerprint?.let {
                        it == effectiveRainSettingsFingerprint(commonSettings, true, record.toUserWidgetConfig())
                    } ?: (binding.configRevision == record.revision)
                }
                val keys = bindings.mapNotNullTo(mutableSetOf()) { it.requestKey }
                val next = boundSharedRainCache(rain.envelope.copy(
                    bindings = bindings,
                    records = rain.envelope.records.filter { it.requestKey in keys },
                ))
                encodeSharedRainCache(next)?.let { preferences[Keys.sharedRainCache] = it }
            }
            val requests = decodeManualRefreshRequests(preferences[Keys.pendingManualRefreshRequests])
            if (requests.writable) {
                val pending = requests.envelope.requests.filter { request ->
                    val id = request.appWidgetId ?: return@filter true
                    id in live && byId[id]?.let { it.incarnation == request.incarnation } == true
                }
                encodeManualRefreshRequests(ManualRefreshRequestEnvelope(requests = pending))
                    ?.let { preferences[Keys.pendingManualRefreshRequests] = it }
            }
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
                val commonSettings = decodeCommonSettings(preferences)
                WidgetInstanceConfigRecord(
                    appWidgetId = appWidgetId,
                    incarnation = UUID.randomUUID().toString(),
                    revision = 1L,
                    enabled = true,
                    selectedCategories = orderedNewsCategories(common.selectedCategories).map { it.name },
                    displayCount = common.displayCount,
                    displayStyle = common.displayStyle.name,
                    launcherAppSlots = common.launcherAppSlots,
                    weatherLocationModeOverride = commonSettings.weatherLocationMode.name,
                    fixedLocationQueryOverride = commonSettings.fixedLocationQuery.takeIf {
                        commonSettings.weatherLocationMode == WeatherLocationMode.Fixed
                    },
                    rainAlertEnabledOverride = commonSettings.rainAlertEnabled,
                    updateIntervalMinutesOverride = commonSettings.updateIntervalMinutes,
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
                weatherLocationModeOverride = config.weatherLocationModeOverride?.name,
                fixedLocationQueryOverride = config.fixedLocationQueryOverride,
                rainAlertEnabledOverride = config.rainAlertEnabledOverride,
                updateIntervalMinutesOverride = config.updateIntervalMinutesOverride,
                weatherForecastEnabledOverride = config.weatherForecastEnabledOverride,
                newsManagementEnabledOverride = config.newsManagementEnabledOverride,
                newsUnreadOnlyOverride = config.newsUnreadOnlyOverride,
                newsIncludeKeywordsOverride = config.newsIncludeKeywordsOverride,
                newsExcludeKeywordsOverride = config.newsExcludeKeywordsOverride,
            )
            val envelope = read.envelope.copy(records = read.envelope.records.map { if (it.appWidgetId == appWidgetId) updated else it })
            val encoded = encodeWidgetInstanceConfig(envelope, json)
            if (encoded == null) {
                result = WidgetConfigMutationResult.CapacityExceeded
                return@edit
            }
            preferences[Keys.widgetInstanceConfig] = encoded
            val weatherLocationChanged = current.weatherLocationModeOverride != updated.weatherLocationModeOverride ||
                current.fixedLocationQueryOverride != updated.fixedLocationQueryOverride
            val forecastChanged = current.weatherForecastEnabledOverride != updated.weatherForecastEnabledOverride
            val weatherChanged = weatherLocationChanged || forecastChanged
            val rainChanged = weatherLocationChanged || current.rainAlertEnabledOverride != updated.rainAlertEnabledOverride
            if (weatherChanged) invalidateRefreshGeneration(preferences)
            if (rainChanged) invalidateRainAlertGeneration(preferences)
            result = WidgetConfigMutationResult.Saved(updated)
        }
        return result
    }

    suspend fun updateCommonUserWidgetConfig(config: UserWidgetConfig) {
        require(isValidUserWidgetConfig(config))
        val encodedLauncherSlots = preparePersistedLauncherSlots(config.launcherAppSlots, json) ?: error("Invalid launcher slots")
        val encodedCategories = orderedNewsCategories(config.selectedCategories).joinToString(",") { it.name }
        dataStore.edit { preferences ->
            val backupBefore = toSettingsBackupProfile(decodeCommonSettings(preferences))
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
            incrementSettingsBackupRevisionIfChanged(preferences, backupBefore)
        }
    }

    suspend fun updateCategory(category: NewsCategory) {
        dataStore.edit { it[Keys.category] = category.name }
    }

    suspend fun updateSelectedCategories(categories: Set<NewsCategory>) {
        val safeCategories = orderedCategories(categories).ifEmpty { listOf(NewsCategory.Top) }
        val encoded = safeCategories.joinToString(",") { category -> category.name }
        dataStore.edit {
            val backupBefore = toSettingsBackupProfile(decodeCommonSettings(it))
            val changed = it[Keys.selectedCategories] != encoded
            it[Keys.selectedCategories] = encoded
            it[Keys.category] = safeCategories.first().name
            if (changed) {
                invalidateRefreshGeneration(it)
                clearNewsCache(it)
            }
            incrementSettingsBackupRevisionIfChanged(it, backupBefore)
        }
    }

    suspend fun updateDisplayCount(count: Int) {
        dataStore.edit {
            val before = toSettingsBackupProfile(decodeCommonSettings(it))
            it[Keys.displayCount] = count.coerceIn(3, 8)
            incrementSettingsBackupRevisionIfChanged(it, before)
        }
    }

    suspend fun updateDisplayStyle(style: DisplayStyle) {
        dataStore.edit {
            val before = toSettingsBackupProfile(decodeCommonSettings(it))
            it[Keys.displayStyle] = style.name
            incrementSettingsBackupRevisionIfChanged(it, before)
        }
    }

    suspend fun updateInterval(minutes: Long) {
        dataStore.edit {
            val before = toSettingsBackupProfile(decodeCommonSettings(it))
            it[Keys.updateIntervalMinutes] = normalizeUpdateIntervalMinutes(minutes)
            incrementSettingsBackupRevisionIfChanged(it, before)
        }
    }

    suspend fun updateEconomyMode(enabled: Boolean) {
        dataStore.edit {
            val before = toSettingsBackupProfile(decodeCommonSettings(it))
            it[Keys.economyModeEnabled] = enabled
            incrementSettingsBackupRevisionIfChanged(it, before)
        }
    }

    suspend fun updateWeatherEnabled(enabled: Boolean) {
        dataStore.edit {
            it[Keys.weatherEnabled] = enabled
            if (!enabled) clearRainAlertCache(it)
        }
    }

    suspend fun updateWeatherForecastEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            val backupBefore = toSettingsBackupProfile(decodeCommonSettings(preferences))
            val changed = (preferences[Keys.weatherForecastEnabled] ?: false) != enabled
            preferences[Keys.weatherForecastEnabled] = enabled
            if (changed) invalidateRefreshGeneration(preferences)
            incrementSettingsBackupRevisionIfChanged(preferences, backupBefore)
        }
    }

    suspend fun updateRainAlertEnabled(enabled: Boolean) {
        dataStore.edit {
            val backupBefore = toSettingsBackupProfile(decodeCommonSettings(it))
            val changed = (it[Keys.rainAlertEnabled] ?: false) != enabled
            it[Keys.rainAlertEnabled] = enabled
            if (changed) {
                invalidateRainAlertGeneration(it)
                clearRainAlertCache(it)
            }
            incrementSettingsBackupRevisionIfChanged(it, backupBefore)
        }
    }

    suspend fun updateWeatherLocationMode(mode: WeatherLocationMode) {
        dataStore.edit {
            val backupBefore = toSettingsBackupProfile(decodeCommonSettings(it))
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
            incrementSettingsBackupRevisionIfChanged(it, backupBefore)
        }
    }

    suspend fun updateFixedLocationQuery(query: String) {
        val normalized = query.trim()
        dataStore.edit {
            val backupBefore = toSettingsBackupProfile(decodeCommonSettings(it))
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
            incrementSettingsBackupRevisionIfChanged(it, backupBefore)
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
            val backupBefore = toSettingsBackupProfile(decodeCommonSettings(it))
            it[Keys.fixedLocationQuery] = query.trim()
            it[Keys.fixedLatitude] = latitude
            it[Keys.fixedLongitude] = longitude
            it[Keys.locationLabel] = label
            it[Keys.weatherLocationMode] = WeatherLocationMode.Fixed.name
            it[Keys.weatherEnabled] = true
            it.remove(Keys.lastWeatherError)
            incrementSettingsBackupRevisionIfChanged(it, backupBefore)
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
                clearStaleNewsRefreshingMarkers(it, generation)
                clearStaleSharedWeatherMarkers(it, generation)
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
            val backupBefore = toSettingsBackupProfile(decodeCommonSettings(it))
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
            incrementSettingsBackupRevisionIfChanged(it, backupBefore)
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

    private fun clearStaleNewsRefreshingMarkers(
        preferences: androidx.datastore.preferences.core.MutablePreferences,
        activeGeneration: Long,
    ) {
        val common = decodeCommonSettings(preferences)
        val read = decodeNewsCategoryCache(preferences[Keys.newsCategoryCache], common.news, json)
        if (!read.writable || read.envelope.records.none { it.refreshing && it.refreshGeneration != activeGeneration }) return
        val cleared = read.envelope.copy(records = read.envelope.records.map { record ->
            if (record.refreshing && record.refreshGeneration != activeGeneration) {
                record.copy(refreshing = false, refreshGeneration = null)
            } else record
        })
        encodeNewsCategoryCache(boundNewsCategoryCache(cleared), json)?.let { preferences[Keys.newsCategoryCache] = it }
    }

    private fun clearStaleSharedWeatherMarkers(
        preferences: androidx.datastore.preferences.core.MutablePreferences,
        activeGeneration: Long,
    ) {
        val read = decodeSharedWeatherCache(preferences[Keys.sharedWeatherCache])
        if (!read.writable) return
        val cleared = read.envelope.copy(
            results = read.envelope.results.map { result ->
                if (result.refreshing && result.refreshGeneration != activeGeneration) result.copy(refreshing = false, refreshGeneration = null)
                else result
            },
            bindings = read.envelope.bindings.map { binding ->
                if (binding.refreshing && binding.refreshGeneration != activeGeneration) binding.copy(refreshing = false, refreshGeneration = null)
                else binding
            },
        )
        if (cleared != read.envelope) encodeSharedWeatherCache(boundSharedWeatherCache(cleared))
            ?.let { preferences[Keys.sharedWeatherCache] = it }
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
            val backupBefore = toSettingsBackupProfile(decodeCommonSettings(it))
            it[Keys.launcherAppSlotsJson] = encoded
            it.remove(Keys.launcherAppsJson)
            incrementSettingsBackupRevisionIfChanged(it, backupBefore)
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
        clearStaleNewsRefreshingMarkers(preferences, next)
        clearStaleSharedWeatherMarkers(preferences, next)
        preferences[Keys.refreshQueued] = false
        preferences[Keys.refreshQueuedAtMillis] = 0L
        preferences[Keys.newsRefreshing] = false
        preferences[Keys.weatherRefreshing] = false
        preferences[Keys.refreshStartedAtMillis] = 0L
        preferences.remove(Keys.refreshRetryTargets)
    }

    private fun invalidateRainAlertGeneration(preferences: androidx.datastore.preferences.core.MutablePreferences) {
        val next = nextGeneration(preferences[Keys.rainAlertGeneration] ?: 0L)
        preferences[Keys.rainAlertGeneration] = next
        clearAllSharedRainMarkers(preferences)
    }

    private fun clearAllSharedRainMarkers(preferences: androidx.datastore.preferences.core.MutablePreferences) {
        val read = decodeSharedRainCache(preferences[Keys.sharedRainCache])
        if (!read.writable) return
        val cleared = read.envelope.copy(
            records = read.envelope.records.map { record ->
                if (record.refreshing) record.copy(refreshing = false, refreshGeneration = null) else record
            },
            bindings = read.envelope.bindings.map { binding ->
                if (binding.refreshing) binding.copy(refreshing = false, refreshGeneration = null) else binding
            },
        )
        if (cleared != read.envelope) encodeSharedRainCache(boundSharedRainCache(cleared))
            ?.let { preferences[Keys.sharedRainCache] = it }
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

    private fun incrementSettingsBackupRevision(preferences: MutablePreferences) {
        preferences[Keys.settingsBackupRevision] = nextGeneration(preferences[Keys.settingsBackupRevision] ?: 0L)
    }

    private fun incrementSettingsBackupRevisionIfChanged(
        preferences: MutablePreferences,
        before: SettingsBackupProfile,
    ) {
        if (toSettingsBackupProfile(decodeCommonSettings(preferences)) != before) {
            incrementSettingsBackupRevision(preferences)
        }
    }

    private fun managedNewsCategoriesForLiveWidgets(
        commonCategories: Set<NewsCategory>,
        commonEnabled: Boolean,
        records: List<WidgetInstanceConfigRecord>,
        liveWidgetIds: Set<Int>,
    ): Set<NewsCategory> {
        val recordsById = records.associateBy { it.appWidgetId }
        return buildSet {
            liveWidgetIds.filter { it > 0 }.forEach { id ->
                val record = recordsById[id]?.takeIf { it.enabled }
                if (record == null) {
                    if (commonEnabled) addAll(commonCategories)
                } else {
                    val enabled = record.newsManagementEnabledOverride ?: commonEnabled
                    if (enabled) addAll(record.selectedCategories.mapNotNull(NewsCategory::fromName))
                }
            }
        }
    }

    private object Keys {
        val settingsBackupRevision = longPreferencesKey("settings_backup_revision")
        val category = stringPreferencesKey("category")
        val selectedCategories = stringPreferencesKey("selected_categories")
        val displayCount = intPreferencesKey("display_count")
        val displayStyle = stringPreferencesKey("display_style")
        val updateIntervalMinutes = longPreferencesKey("update_interval_minutes")
        val economyModeEnabled = booleanPreferencesKey("economy_mode_enabled")
        val newsJson = stringPreferencesKey("news_json")
        val newsUpdatedAtMillis = longPreferencesKey("news_updated_at_millis")
        val newsRefreshing = booleanPreferencesKey("news_refreshing")
        val refreshQueued = booleanPreferencesKey("refresh_queued")
        val refreshQueuedAtMillis = longPreferencesKey("refresh_queued_at_millis")
        val refreshStartedAtMillis = longPreferencesKey("refresh_started_at_millis")
        val refreshGeneration = longPreferencesKey("refresh_generation")
        val refreshRetryTargets = stringPreferencesKey(REFRESH_RETRY_TARGETS_KEY)
        val pendingManualRefreshRequests = stringPreferencesKey("pending_manual_refresh_requests")
        val sharedWeatherCache = stringPreferencesKey("shared_weather_cache")
        val weatherForecastEnabled = booleanPreferencesKey("weather_forecast_enabled")
        val sharedRainCache = stringPreferencesKey("shared_rain_cache")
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
        val newsManagement = stringPreferencesKey("news_management_json")
        val newsManagementEnabled = booleanPreferencesKey("news_management_enabled")
        val newsManagementStorageError = booleanPreferencesKey("news_management_storage_error")
        val newsUnreadOnly = booleanPreferencesKey("news_unread_only")
        val newsIncludeKeywords = stringPreferencesKey("news_include_keywords")
        val newsExcludeKeywords = stringPreferencesKey("news_exclude_keywords")
    }
}
