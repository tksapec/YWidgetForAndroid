package com.tksapec.ywidget.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetPreferencesTest {
    @Test
    fun widgetInstanceConfigAndCategoryCacheDriveWidgetProjection() = withPreferences { preferences ->
        preferences.updateSelectedCategories(setOf(NewsCategory.Top, NewsCategory.World))
        val candidate = WidgetInstanceConfigEnvelope(records = listOf(WidgetInstanceConfigRecord(42, "12345678-1234-1234-1234-123456789012", 1, true, listOf("Top", "World"), 4, "Standard", emptyLauncherAppSlots())))
        assertTrue(isValidWidgetInstanceConfig(candidate))
        val candidateJson = kotlinx.serialization.json.Json { encodeDefaults = true }
        assertNotNull("${runCatching { candidateJson.encodeToString(candidate) }.exceptionOrNull()}", encodeWidgetInstanceConfig(candidate, candidateJson))
        val enabled = preferences.setWidgetPersonalizationEnabled(42, true)
        assertTrue("$enabled", enabled is WidgetConfigMutationResult.Saved)
        val record = (enabled as WidgetConfigMutationResult.Saved).record
        val updated = preferences.updateInstanceUserWidgetConfig(
            42,
            record.incarnation,
            record.revision,
            UserWidgetConfig(
                selectedCategories = setOf(NewsCategory.World),
                displayCount = 6,
                displayStyle = DisplayStyle.Compact,
                launcherAppSlots = emptyLauncherAppSlots(),
            ),
        )
        assertTrue(updated is WidgetConfigMutationResult.Saved)
        assertEquals(setOf(NewsCategory.Top, NewsCategory.World), preferences.currentSettings().selectedCategories)
        preferences.saveNewsCategoryResults(
            listOf(
                NewsCategoryFetchUpdate(NewsCategory.Top, listOf(NewsItem("top", "https://example.test/top", "Top")), 10_000L, false, false),
                NewsCategoryFetchUpdate(NewsCategory.World, listOf(NewsItem("world", "https://example.test/world", "World")), 11_000L, false, false),
            ),
            expectedGeneration = preferences.currentSettings().refreshGeneration,
        )
        val personal = preferences.currentSettingsForWidget(42)
        assertEquals(setOf(NewsCategory.World), personal.selectedCategories)
        assertEquals(listOf("world"), personal.news.map { it.title })
        assertEquals(6, personal.displayCount)
        assertEquals(DisplayStyle.Compact, personal.displayStyle)
        val shared = preferences.currentSettingsForWidget(43)
        assertEquals(setOf(NewsCategory.Top, NewsCategory.World), shared.selectedCategories)
        assertEquals(listOf("top", "world"), shared.news.map { it.title })
    }

    @Test
    fun personalWidgetDoesNotInheritCommonNewsTimestampOrErrorForOtherCategories() = withPreferences { preferences ->
        preferences.saveNews(listOf(NewsItem("top", "https://example.test/top", "Top")), 99_000L)
        preferences.saveNewsError("ニュース取得失敗")
        val enabled = preferences.setWidgetPersonalizationEnabled(88, true) as WidgetConfigMutationResult.Saved
        val saved = preferences.updateInstanceUserWidgetConfig(
            88,
            enabled.record.incarnation,
            enabled.record.revision,
            UserWidgetConfig(setOf(NewsCategory.World), 4, DisplayStyle.Standard, emptyLauncherAppSlots()),
        )
        assertTrue(saved is WidgetConfigMutationResult.Saved)
        val settings = preferences.currentSettingsForWidget(88)
        assertEquals(0L, settings.newsUpdatedAtMillis)
        assertNull(settings.lastNewsError)
    }

    @Test
    fun commonWidgetDoesNotProjectOrInheritStateFromPersonalCategoryCache() = withPreferences { preferences ->
        preferences.updateSelectedCategories(setOf(NewsCategory.Top))
        val enabled = preferences.setWidgetPersonalizationEnabled(89, true) as WidgetConfigMutationResult.Saved
        val saved = preferences.updateInstanceUserWidgetConfig(
            89,
            enabled.record.incarnation,
            enabled.record.revision,
            UserWidgetConfig(setOf(NewsCategory.Sports), 4, DisplayStyle.Standard, emptyLauncherAppSlots()),
        )
        assertTrue(saved is WidgetConfigMutationResult.Saved)
        preferences.saveNewsCategoryResults(
            listOf(NewsCategoryFetchUpdate(NewsCategory.Sports, listOf(NewsItem("sports", "https://example.test/sports", "Sports")), 50_000L, false, false)),
            expectedGeneration = preferences.currentSettings().refreshGeneration,
        )
        val common = preferences.currentSettingsForWidget(90)
        assertTrue(common.news.isEmpty())
        assertEquals(0L, common.newsUpdatedAtMillis)
        assertNull(common.lastNewsError)
    }

    @Test
    fun invalidNewsWriteCannotReplacePreviouslyValidCache() = withPreferences { preferences ->
        assertTrue(
            preferences.saveNews(
                news = listOf(NewsItem("previous", "https://example.test/previous")),
                updatedAtMillis = 1_000L,
            ),
        )

        assertFalse(
            preferences.saveNews(
                news = listOf(NewsItem("unsafe", "file:///private/article")),
                updatedAtMillis = 2_000L,
            ),
        )
        val settings = preferences.currentSettings()
        assertEquals(listOf(NewsItem("previous", "https://example.test/previous")), settings.news)
        assertEquals(1_000L, settings.newsUpdatedAtMillis)
    }

    @Test
    fun retryNewsWriteReplacesOnlySuccessfulCategoryAndKeepsItsOrder() = withPreferences { preferences ->
        preferences.saveNews(
            news = listOf(
                NewsItem("top old", "https://example.test/top", NewsCategory.Top.name),
                NewsItem("world old", "https://example.test/world", NewsCategory.World.name),
            ),
            updatedAtMillis = 1_000L,
        )

        assertTrue(
            preferences.saveNews(
                news = listOf(NewsItem("world new", "https://example.test/world-new", NewsCategory.World.name)),
                updatedAtMillis = 2_000L,
                replaceCategories = setOf(NewsCategory.World),
            ),
        )

        assertEquals(
            listOf(
                NewsItem("top old", "https://example.test/top", NewsCategory.Top.name),
                NewsItem("world new", "https://example.test/world-new", NewsCategory.World.name),
            ),
            preferences.currentSettings().news,
        )
    }

    @Test
    fun byteLimitKeepsNewSuccessfulArticleAndDropsOldTail() = withPreferences { preferences ->
        val oldTop = (1..MAX_PERSISTED_NEWS_ITEMS).map { index ->
            NewsItem("雨".repeat(8_700), "https://example.test/top-$index", NewsCategory.Top.name)
        }
        assertTrue(preferences.saveNews(oldTop, updatedAtMillis = 1_000L))
        assertEquals(MAX_PERSISTED_NEWS_ITEMS, preferences.currentSettings().news.size)

        val latest = NewsItem("新".repeat(16_000), "https://example.test/world-new", NewsCategory.World.name)
        assertTrue(
            preferences.saveNews(
                news = listOf(latest),
                updatedAtMillis = 2_000L,
                replaceCategories = setOf(NewsCategory.World),
                requestedCategories = setOf(NewsCategory.Top, NewsCategory.World),
                warningMessage = PARTIAL_NEWS_ERROR_MESSAGE,
            ),
        )

        val saved = preferences.currentSettings().news
        assertTrue(saved.any { it.url == latest.url })
        assertTrue(saved.size <= MAX_PERSISTED_NEWS_ITEMS)
        val prepared = preparePersistedNewsCache(saved, kotlinx.serialization.json.Json { encodeDefaults = true })!!
        assertEquals(saved, prepared.items)
        assertTrue(prepared.encodedJson.toByteArray(Charsets.UTF_8).size <= MAX_PERSISTED_NEWS_JSON_BYTES)
    }

    @Test
    fun successfulRefreshReplacesLegacyCategorylessCache() = withPreferences { preferences ->
        val oldNews = (1..MAX_PERSISTED_NEWS_ITEMS).map { index ->
            NewsItem("legacy $index", "https://example.test/legacy-$index")
        }
        assertTrue(preferences.saveNews(oldNews, updatedAtMillis = 1_000L))

        assertTrue(
            preferences.saveNews(
                news = listOf(NewsItem("new headline", "https://example.test/new", NewsCategory.Top.name)),
                updatedAtMillis = 2_000L,
                replaceCategories = setOf(NewsCategory.Top),
                requestedCategories = setOf(NewsCategory.Top),
            ),
        )

        val settings = preferences.currentSettings()
        assertEquals(listOf(NewsItem("new headline", "https://example.test/new", NewsCategory.Top.name)), settings.news)
        assertEquals(2_000L, settings.newsUpdatedAtMillis)
    }

    @Test
    fun partialRefreshKeepsNewArticlesAheadOfLegacyCacheUnderItemLimit() = withPreferences { preferences ->
        val oldNews = (1..MAX_PERSISTED_NEWS_ITEMS).map { index ->
            NewsItem("legacy $index", "https://example.test/legacy-$index")
        }
        assertTrue(preferences.saveNews(oldNews, updatedAtMillis = 1_000L))

        assertTrue(
            preferences.saveNews(
                news = listOf(NewsItem("new headline", "https://example.test/new", NewsCategory.Top.name)),
                updatedAtMillis = 2_000L,
                replaceCategories = setOf(NewsCategory.Top),
                requestedCategories = setOf(NewsCategory.Top, NewsCategory.World),
                warningMessage = PARTIAL_NEWS_ERROR_MESSAGE,
            ),
        )

        val settings = preferences.currentSettings()
        assertEquals("new headline", settings.news.first().title)
        assertTrue(settings.news.any { it.title == "new headline" })
        assertTrue(settings.news.size <= MAX_PERSISTED_NEWS_ITEMS)
    }

    @Test
    fun successfulRetryRemainsAfterCategoryOrderingAndCacheLimit() = withPreferences { preferences ->
        val oldTop = (1..MAX_PERSISTED_NEWS_ITEMS).map { index ->
            NewsItem("top $index", "https://example.test/top-$index", NewsCategory.Top.name)
        }
        assertTrue(preferences.saveNews(oldTop, updatedAtMillis = 1_000L))

        assertTrue(
            preferences.saveNews(
                news = listOf(NewsItem("world new", "https://example.test/world-new", NewsCategory.World.name)),
                updatedAtMillis = 2_000L,
                replaceCategories = setOf(NewsCategory.World),
                requestedCategories = setOf(NewsCategory.Top, NewsCategory.World),
                warningMessage = PARTIAL_NEWS_ERROR_MESSAGE,
            ),
        )

        val cache = preferences.currentSettings().news
        assertEquals("top 1", cache.first().title)
        assertEquals(MAX_PERSISTED_NEWS_ITEMS, cache.size)
        assertTrue(cache.any { it.title == "world new" })
        assertEquals(cache.size, cache.map { it.url }.toSet().size)
    }

    @Test
    fun fixedLocationAndIntervalUpdatesAreIdempotentAndStayWithinUiChoices() = withPreferences { preferences ->
        preferences.updateWeatherLocationMode(WeatherLocationMode.Fixed)
        preferences.updateFixedLocationQuery("大阪市")
        preferences.saveFixedLocation("大阪市", 34.7, 135.5, "大阪市")
        val generation = preferences.currentSettings().refreshGeneration

        preferences.updateFixedLocationQuery(" 大阪市 ")
        preferences.updateInterval(11L)

        val settings = preferences.currentSettings()
        assertEquals(generation, settings.refreshGeneration)
        assertEquals(34.7, settings.fixedLatitude!!, 0.0)
        assertEquals(10L, settings.updateIntervalMinutes)
    }

    @Test
    fun oversizedPersistedNewsAndLauncherJsonAreNotParsedOrMarkedFresh() = withDataStore { preferences, dataStore ->
        dataStore.edit {
            it[stringPreferencesKey("news_json")] = " ".repeat(MAX_PERSISTED_NEWS_JSON_BYTES + 1)
            it[longPreferencesKey("news_updated_at_millis")] = 20_000L
            it[stringPreferencesKey("launcher_app_slots_json")] = "[".repeat(MAX_PERSISTED_LAUNCHER_JSON_CHARS + 1)
            it[stringPreferencesKey("launcher_apps_json")] = "[".repeat(MAX_PERSISTED_LAUNCHER_JSON_CHARS + 1)
        }

        val settings = preferences.currentSettings()
        assertTrue(settings.news.isEmpty())
        assertEquals(0L, settings.newsUpdatedAtMillis)
        assertEquals(emptyLauncherAppSlots(), settings.launcherAppSlots)
    }

    @Test
    fun oversizedLauncherSlotWriteIsRejectedAndPreservesExistingValue() = withPreferences { preferences ->
        val original = listOf(
            LauncherAppSlot(0, LauncherAppShortcut("Maps", "com.example.maps")),
        )
        assertTrue(preferences.updateLauncherAppSlots(original))

        assertFalse(
            preferences.updateLauncherAppSlots(
                listOf(LauncherAppSlot(0, LauncherAppShortcut("x".repeat(257), "com.example.other"))),
            ),
        )

        assertEquals(
            listOf(
                LauncherAppSlot(0, LauncherAppShortcut("Maps", "com.example.maps")),
                LauncherAppSlot(1, null),
                LauncherAppSlot(2, null),
            ),
            preferences.currentSettings().launcherAppSlots,
        )
    }

    @Test
    fun refreshRetryTargetsPersistAcrossWorkManagerAttemptsAndAreGenerationGuarded() = withPreferences { preferences ->
        val generation = preferences.updateRefreshQueued(true)

        assertTrue(
            preferences.saveRefreshRetryTargets(
                newsCategories = setOf(NewsCategory.World),
                weather = true,
                expectedGeneration = generation,
                unresolvedNewsCategories = setOf(NewsCategory.World, NewsCategory.Sports),
            ),
        )
        assertFalse(
            preferences.saveRefreshRetryTargets(
                newsCategories = setOf(NewsCategory.Top),
                weather = false,
                expectedGeneration = generation + 1L,
                unresolvedNewsCategories = setOf(NewsCategory.Top),
            ),
        )
        assertEquals(setOf(NewsCategory.World), preferences.currentSettings().pendingNewsRetryCategories)
        assertEquals(setOf(NewsCategory.World, NewsCategory.Sports), preferences.currentSettings().pendingNewsFailureCategories)
        assertTrue(preferences.currentSettings().pendingWeatherRetry)

        assertTrue(preferences.saveRefreshRetryTargets(emptySet(), false, generation))
        assertTrue(preferences.currentSettings().pendingNewsRetryCategories.isEmpty())
        assertTrue(preferences.currentSettings().pendingNewsFailureCategories.isEmpty())
        assertFalse(preferences.currentSettings().pendingWeatherRetry)
    }

    @Test
    fun newUserRefreshClearsPreviousRetryTargetsWithItsNewGeneration() = withPreferences { preferences ->
        val firstGeneration = preferences.updateRefreshQueued(true)
        preferences.saveRefreshRetryTargets(setOf(NewsCategory.World), weather = true, expectedGeneration = firstGeneration)

        val nextGeneration = preferences.updateRefreshQueued(true, clearPreviousRetryTargets = true)
        val settings = preferences.currentSettings()
        assertTrue(nextGeneration > firstGeneration)
        assertTrue(settings.pendingNewsRetryCategories.isEmpty())
        assertFalse(settings.pendingWeatherRetry)
    }

    @Test
    fun serviceResultAndItsRetryTargetsAreCommittedTogether() = withPreferences { preferences ->
        val generation = preferences.updateRefreshQueued(true)
        preferences.saveRefreshRetryTargets(setOf(NewsCategory.Top), weather = true, expectedGeneration = generation)
        preferences.markRefreshRunning(generation, startedAtMillis = 1_000L, newsRequested = true, weatherRequested = true)

        preferences.saveNews(
            news = listOf(NewsItem("ok", "https://example.test/ok", NewsCategory.Top.name)),
            updatedAtMillis = 2_000L,
            replaceCategories = setOf(NewsCategory.Top),
            expectedGeneration = generation,
            retryNewsCategories = emptySet(),
            unresolvedNewsCategories = emptySet(),
        )
        var settings = preferences.currentSettings()
        assertFalse(settings.newsRefreshing)
        assertTrue(settings.pendingWeatherRetry)
        assertTrue(settings.pendingNewsRetryCategories.isEmpty())

        preferences.saveWeatherError("temporary", expectedGeneration = generation, retryWeather = true)
        settings = preferences.currentSettings()
        assertFalse(settings.weatherRefreshing)
        assertTrue(settings.pendingWeatherRetry)
    }

    @Test
    fun fixedLocationSettingsSaveQueryAndModeAtomically() = withPreferences { preferences ->
        assertFalse(preferences.updateFixedLocationSettings("  "))
        assertTrue(preferences.updateFixedLocationSettings("  東京都新宿区  "))
        val settings = preferences.currentSettings()
        assertEquals("東京都新宿区", settings.fixedLocationQuery)
        assertEquals(WeatherLocationMode.Fixed, settings.weatherLocationMode)
        assertTrue(settings.weatherEnabled)
    }

    @Test
    fun refreshStartFlagsOnlyTheRequestedServices() = withPreferences { preferences ->
        val generation = preferences.updateRefreshQueued(true)

        assertTrue(
            preferences.markRefreshRunning(
                expectedGeneration = generation,
                startedAtMillis = 1_000L,
                newsRequested = false,
                weatherRequested = true,
            ),
        )

        val settings = preferences.currentSettings()
        assertFalse(settings.newsRefreshing)
        assertTrue(settings.weatherRefreshing)
    }

    @Test
    fun missingWorkRecoveryClearsOnlyQueuedFlagAndPreservesLastResult() = withPreferences { preferences ->
        preferences.finishRefresh(RefreshResult.PartialSuccess, "一部成功", finishedAtMillis = 4_000L)
        val generation = preferences.updateRefreshQueued(true)

        assertTrue(preferences.clearRefreshQueuedIfGeneration(generation))
        val settings = preferences.currentSettings()
        assertFalse(settings.refreshQueued)
        assertEquals(RefreshResult.PartialSuccess, settings.lastRefreshResult)
        assertEquals(4_000L, settings.lastRefreshFinishedAtMillis)
    }

    @Test
    fun enqueueMarkerPreservesPreviousCompletionUntilWorkActuallyStarts() = withPreferences { preferences ->
        preferences.finishRefresh(
            result = RefreshResult.Success,
            message = "更新完了",
            finishedAtMillis = 4_000L,
        )

        preferences.updateRefreshQueued(true)

        val settings = preferences.currentSettings()
        assertTrue(settings.refreshQueued)
        assertEquals(RefreshResult.Success, settings.lastRefreshResult)
        assertEquals(4_000L, settings.lastRefreshFinishedAtMillis)
    }

    @Test
    fun corruptPersistedCacheValuesAreSafelyOmittedWithoutClearingPreferences() = withPreferences { preferences ->
        preferences.updateWeatherLocationMode(WeatherLocationMode.Fixed)
        preferences.saveNews(
            news = listOf(
                NewsItem("valid", "https://example.com/valid"),
                NewsItem("invalid", "file:///private/path"),
            ),
            updatedAtMillis = 2_000L,
        )
        preferences.saveWeather(
            code = 1,
            temperatureCelsius = Double.NaN,
            locationLabel = "東京",
            updatedAtMillis = 2_000L,
        )
        preferences.saveCurrentLocation(
            latitude = 95.0,
            longitude = Double.POSITIVE_INFINITY,
            label = "invalid",
            locationAtMillis = 2_000L,
        )
        preferences.saveRainAlert(
            RainAlertState(
                level = RainAlertLevel.Raining,
                rainfallMmPerHour = Double.NaN,
                updatedAtMillis = 2_000L,
            ),
        )

        val settings = preferences.currentSettings()

        assertEquals(listOf(NewsItem("valid", "https://example.com/valid")), settings.news)
        assertEquals(2_000L, settings.newsUpdatedAtMillis)
        assertNull(settings.temperatureCelsius)
        assertEquals(1, settings.weatherCode)
        assertEquals(0L, settings.weatherUpdatedAtMillis)
        assertNull(settings.lastCurrentLatitude)
        assertNull(settings.lastCurrentLongitude)
        assertNull(settings.rainAlertRainfallMmPerHour)
        assertEquals(RainAlertLevel.None, settings.rainAlertLevel)
        assertEquals(0L, settings.rainAlertUpdatedAtMillis)
    }

    @Test
    fun finishRefreshClearsAllActiveFlagsAndStoresCompletion() = withPreferences { preferences ->
        val generation = preferences.updateRefreshQueued(true)
        assertTrue(preferences.markRefreshRunning(generation, startedAtMillis = 1_000L))
        preferences.updateWeatherRefreshing(true, generation)

        preferences.finishRefresh(
            result = RefreshResult.Success,
            message = "更新完了",
            finishedAtMillis = 2_000L,
        )

        val settings = preferences.currentSettings()
        assertFalse(settings.newsRefreshing)
        assertFalse(settings.weatherRefreshing)
        assertFalse(settings.refreshQueued)
        assertEquals(0L, settings.refreshStartedAtMillis)
        assertEquals(2_000L, settings.lastRefreshFinishedAtMillis)
        assertEquals(RefreshResult.Success, settings.lastRefreshResult)
        assertNotNull(settings.lastRefreshMessage)
    }

    @Test
    fun oldWorkerCannotFinishNewQueuedGeneration() = withPreferences { preferences ->
        val oldGeneration = preferences.updateRefreshQueued(true)
        assertTrue(preferences.markRefreshRunning(oldGeneration, startedAtMillis = 1_000L))
        val newGeneration = preferences.updateRefreshQueued(true)

        val finished = preferences.finishRefreshIfGeneration(
            expectedGeneration = oldGeneration,
            result = RefreshResult.Cancelled,
            message = "old worker cancelled",
            finishedAtMillis = 2_000L,
        )

        val settings = preferences.currentSettings()
        assertFalse(finished)
        assertEquals(newGeneration, settings.refreshGeneration)
        assertTrue(settings.refreshQueued)
        assertNull(settings.lastRefreshResult)
    }

    @Test
    fun oldWorkerCannotSaveNewsIntoNewGeneration() = withPreferences { preferences ->
        val oldGeneration = preferences.updateRefreshQueued(true)
        assertTrue(preferences.markRefreshRunning(oldGeneration, startedAtMillis = 1_000L))
        val newGeneration = preferences.updateRefreshQueued(true)

        preferences.saveNews(
            news = listOf(NewsItem("old", "https://example.com/old")),
            updatedAtMillis = 2_000L,
            expectedGeneration = oldGeneration,
        )

        val settings = preferences.currentSettings()
        assertEquals(newGeneration, settings.refreshGeneration)
        assertTrue(settings.news.isEmpty())
        assertEquals(0L, settings.newsUpdatedAtMillis)
    }

    @Test
    fun resetInvalidatesQueuedAndRunningWorkers() = withPreferences { preferences ->
        val oldGeneration = preferences.updateRefreshQueued(true)
        assertTrue(preferences.markRefreshRunning(oldGeneration, startedAtMillis = 1_000L))

        preferences.clearRefreshState()

        val settings = preferences.currentSettings()
        assertTrue(settings.refreshGeneration != oldGeneration)
        assertFalse(settings.refreshQueued)
        assertFalse(settings.newsRefreshing)
        assertFalse(settings.weatherRefreshing)
        assertEquals(0L, settings.refreshStartedAtMillis)
        assertFalse(preferences.markRefreshRunning(oldGeneration, startedAtMillis = 2_000L))
    }

    @Test
    fun changingCategoriesClearsMismatchedNewsCache() = withPreferences { preferences ->
        preferences.saveNews(
            news = listOf(NewsItem("top", "https://example.com/top")),
            updatedAtMillis = 1_000L,
        )

        preferences.updateSelectedCategories(setOf(NewsCategory.Sports))

        val settings = preferences.currentSettings()
        assertEquals(setOf(NewsCategory.Sports), settings.selectedCategories)
        assertTrue(settings.news.isEmpty())
        assertEquals(0L, settings.newsUpdatedAtMillis)
    }

    @Test
    fun changingWeatherModeClearsMismatchedWeatherAndRainCache() = withPreferences { preferences ->
        preferences.updateWeatherLocationMode(WeatherLocationMode.Fixed)
        preferences.saveWeather(
            code = 1,
            temperatureCelsius = 24.0,
            locationLabel = "東京",
            updatedAtMillis = 1_000L,
        )
        preferences.saveRainAlert(
            RainAlertState(
                level = RainAlertLevel.Soon,
                minutesUntilRain = 20,
                rainAtMillis = 21 * 60_000L,
                rainfallMmPerHour = 1.2,
                updatedAtMillis = 1_000L,
            ),
        )

        preferences.updateWeatherLocationMode(WeatherLocationMode.Current)

        val settings = preferences.currentSettings()
        assertNull(settings.weatherCode)
        assertNull(settings.temperatureCelsius)
        assertNull(settings.locationLabel)
        assertEquals(0L, settings.weatherUpdatedAtMillis)
        assertEquals(RainAlertLevel.None, settings.rainAlertLevel)
        assertNull(settings.rainAlertRainAtMillis)
        assertEquals(0L, settings.rainAlertUpdatedAtMillis)
    }

    @Test
    fun nullWeatherLabelRemovesPreviousLocationLabel() = withPreferences { preferences ->
        preferences.saveWeather(
            code = 1,
            temperatureCelsius = 24.0,
            locationLabel = "東京",
            updatedAtMillis = 1_000L,
        )
        preferences.saveWeather(
            code = 2,
            temperatureCelsius = 25.0,
            locationLabel = null,
            updatedAtMillis = 2_000L,
        )

        assertNull(preferences.currentSettings().locationLabel)
    }

    @Test
    fun rainAlertDefaultsToOptOutAndUsesIndependentGeneration() = withPreferences { preferences ->
        val before = preferences.currentSettings()
        assertFalse(before.rainAlertEnabled)

        preferences.updateRainAlertEnabled(true)
        val enabled = preferences.currentSettings()
        assertTrue(enabled.rainAlertEnabled)
        assertEquals(before.refreshGeneration, enabled.refreshGeneration)
        assertTrue(enabled.rainAlertGeneration != before.rainAlertGeneration)

        val enabledRainGeneration = enabled.rainAlertGeneration
        preferences.updateRainAlertEnabled(false)
        val disabled = preferences.currentSettings()
        assertFalse(disabled.rainAlertEnabled)
        assertEquals(before.refreshGeneration, disabled.refreshGeneration)
        assertTrue(disabled.rainAlertGeneration != enabledRainGeneration)
    }

    @Test
    fun normalNewsRefreshDoesNotInvalidateRainGeneration() = withPreferences { preferences ->
        preferences.updateWeatherLocationMode(WeatherLocationMode.Fixed)
        preferences.updateRainAlertEnabled(true)
        val before = preferences.currentSettings()

        preferences.updateRefreshQueued(true)
        val after = preferences.currentSettings()

        assertTrue(after.refreshGeneration != before.refreshGeneration)
        assertEquals(before.rainAlertGeneration, after.rainAlertGeneration)
    }

    @Test
    fun saveRainAlertPersistsAbsoluteRainTimeAndClearsError() = withPreferences { preferences ->
        preferences.saveRainAlertError("temporary")

        preferences.saveRainAlert(
            RainAlertState(
                level = RainAlertLevel.Imminent,
                minutesUntilRain = 10,
                rainAtMillis = 605_000L,
                rainfallMmPerHour = 2.5,
                nearbyOnly = true,
                updatedAtMillis = 5_000L,
            ),
        )

        val settings = preferences.currentSettings()
        assertEquals(RainAlertLevel.Imminent, settings.rainAlertLevel)
        assertEquals(10, settings.rainAlertMinutesUntilRain)
        assertEquals(605_000L, settings.rainAlertRainAtMillis!!)
        assertEquals(2.5, settings.rainAlertRainfallMmPerHour!!, 0.0001)
        assertTrue(settings.rainAlertNearbyOnly)
        assertEquals(5_000L, settings.rainAlertUpdatedAtMillis)
        assertNull(settings.lastRainAlertError)
    }

    @Test
    fun fixedRainResultCannotSaveAfterRegionChanges() = withPreferences { preferences ->
        preferences.updateWeatherLocationMode(WeatherLocationMode.Fixed)
        preferences.updateFixedLocationQuery("大阪市")
        preferences.updateRainAlertEnabled(true)
        val oldRainGeneration = preferences.currentSettings().rainAlertGeneration
        val oldGuard = RainAlertWriteGuard(oldRainGeneration)

        preferences.updateFixedLocationQuery("神戸市")
        val saved = preferences.saveRainAlert(
            RainAlertState(
                level = RainAlertLevel.Soon,
                minutesUntilRain = 20,
                rainAtMillis = 1_200_000L,
                rainfallMmPerHour = 2.0,
                updatedAtMillis = 10_000L,
            ),
            oldGuard,
        )

        assertFalse(saved)
        assertEquals(RainAlertLevel.None, preferences.currentSettings().rainAlertLevel)
    }

    @Test
    fun currentRainResultCannotSaveAfterNewerLocationReplacesSnapshot() = withPreferences { preferences ->
        preferences.updateWeatherLocationMode(WeatherLocationMode.Current)
        preferences.updateRainAlertEnabled(true)
        val settings = preferences.currentSettings()
        val normalGeneration = settings.refreshGeneration
        val rainGeneration = settings.rainAlertGeneration
        preferences.saveCurrentLocation(
            latitude = 34.6937,
            longitude = 135.5023,
            label = "大阪",
            locationAtMillis = 1_000L,
            expectedGeneration = normalGeneration,
        )
        val guard = RainAlertWriteGuard(
            expectedRainGeneration = rainGeneration,
            expectedCurrentLatitude = 34.6937,
            expectedCurrentLongitude = 135.5023,
            expectedCurrentLocationAtMillis = 1_000L,
        )

        preferences.saveCurrentLocation(
            latitude = 34.6900,
            longitude = 135.5100,
            label = "大阪",
            locationAtMillis = 2_000L,
            expectedGeneration = normalGeneration,
        )
        val saved = preferences.saveRainAlert(
            RainAlertState(
                level = RainAlertLevel.Imminent,
                minutesUntilRain = 10,
                rainAtMillis = 600_000L,
                rainfallMmPerHour = 1.5,
                updatedAtMillis = 3_000L,
            ),
            guard,
        )

        assertFalse(saved)
        assertEquals(RainAlertLevel.None, preferences.currentSettings().rainAlertLevel)
    }

    @Test
    fun rainLocationSnapshotPreservesExistingReverseGeocodeLabel() = withPreferences { preferences ->
        preferences.updateWeatherLocationMode(WeatherLocationMode.Current)
        preferences.updateRainAlertEnabled(true)
        val settings = preferences.currentSettings()
        preferences.saveCurrentLocation(
            latitude = 34.6937,
            longitude = 135.5023,
            label = "大阪市",
            locationAtMillis = 1_000L,
            expectedGeneration = settings.refreshGeneration,
        )

        val guard = preferences.saveRainCurrentLocationIfGeneration(
            latitude = 34.6940,
            longitude = 135.5030,
            locationAtMillis = 2_000L,
            expectedGeneration = settings.rainAlertGeneration,
        )

        assertNotNull(guard)
        val after = preferences.currentSettings()
        assertEquals("大阪市", after.lastCurrentLocationLabel)
        assertEquals(34.6940, after.lastCurrentLatitude!!, 0.0001)
        assertEquals(2_000L, after.lastCurrentLocationAtMillis)
    }

    @Test
    fun rainGuardRejectsWritesAfterOptOut() = withPreferences { preferences ->
        preferences.updateWeatherLocationMode(WeatherLocationMode.Fixed)
        preferences.updateRainAlertEnabled(true)
        val guard = RainAlertWriteGuard(preferences.currentSettings().rainAlertGeneration)

        preferences.updateRainAlertEnabled(false)
        val saved = preferences.saveRainAlert(
            RainAlertState(
                level = RainAlertLevel.Raining,
                minutesUntilRain = 0,
                rainAtMillis = 5_000L,
                rainfallMmPerHour = 3.0,
                updatedAtMillis = 5_000L,
            ),
            guard,
        )

        assertFalse(saved)
        assertEquals(RainAlertLevel.None, preferences.currentSettings().rainAlertLevel)
    }

    @Test
    fun saveRainAlertErrorKeepsFreshAlertForTemporaryFailure() = withPreferences { preferences ->
        preferences.saveRainAlert(
            RainAlertState(
                level = RainAlertLevel.Watch,
                minutesUntilRain = 50,
                rainAtMillis = 3_005_000L,
                rainfallMmPerHour = 0.8,
                updatedAtMillis = 5_000L,
            ),
        )

        preferences.saveRainAlertError("network")

        val settings = preferences.currentSettings()
        assertEquals(RainAlertLevel.Watch, settings.rainAlertLevel)
        assertEquals(5_000L, settings.rainAlertUpdatedAtMillis)
        assertEquals("雨予報取得失敗", settings.lastRainAlertError)
    }

    @Test
    fun clearRainAlertRemovesWarningButCanStoreDiagnostic() = withPreferences { preferences ->
        preferences.saveRainAlert(
            RainAlertState(
                level = RainAlertLevel.Raining,
                minutesUntilRain = 0,
                rainAtMillis = 5_000L,
                rainfallMmPerHour = 3.0,
                updatedAtMillis = 5_000L,
            ),
        )

        preferences.clearRainAlert("location unavailable")

        val settings = preferences.currentSettings()
        assertEquals(RainAlertLevel.None, settings.rainAlertLevel)
        assertNull(settings.rainAlertMinutesUntilRain)
        assertNull(settings.rainAlertRainAtMillis)
        assertNull(settings.rainAlertRainfallMmPerHour)
        assertFalse(settings.rainAlertNearbyOnly)
        assertEquals(0L, settings.rainAlertUpdatedAtMillis)
        assertEquals("雨予報取得失敗", settings.lastRainAlertError)
    }

    private fun withPreferences(block: suspend (WidgetPreferences) -> Unit) = withDataStore { preferences, _ ->
        block(preferences)
    }

    private fun withDataStore(block: suspend (WidgetPreferences, DataStore<Preferences>) -> Unit) = runBlocking {
        val directory = Files.createTempDirectory("ywidget-preferences-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                directory.resolve("widget.preferences_pb")
            }
            block(WidgetPreferences(dataStore), dataStore)
        } finally {
            scope.cancel()
            directory.deleteRecursively()
        }
    }
}
