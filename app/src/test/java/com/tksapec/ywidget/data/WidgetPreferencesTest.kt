package com.tksapec.ywidget.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetPreferencesTest {
    @Test
    fun activeWidgetSettingsFlowReceivesWeatherSuccessAndRefreshCompletion() = withPreferences { preferences ->
        preferences.updateWeatherEnabled(true)
        preferences.updateWeatherLocationMode(WeatherLocationMode.Fixed)
        preferences.updateWeatherRefreshing(true)

        val subscribed = CompletableDeferred<Unit>()
        val activeFlow = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.currentCoroutineContext()).async(start = CoroutineStart.UNDISPATCHED) {
            preferences.settingsFlowForWidget(0).onEach { subscribed.complete(Unit) }.drop(1).first()
        }
        withTimeout(5_000L) { subscribed.await() }
        preferences.saveWeather(code = 0, temperatureCelsius = 25.0, locationLabel = "東京", updatedAtMillis = 3_000L)
        val completed = withTimeout(5_000L) { activeFlow.await() }

        assertFalse(completed.weatherRefreshing)
        assertEquals(0, completed.weatherCode)
        assertEquals(25.0, completed.temperatureCelsius!!, 0.0)
        assertEquals("東京", completed.locationLabel)
        assertEquals(3_000L, completed.weatherUpdatedAtMillis)
    }

    @Test
    fun settingsBackupRestoresAllowlistedValuesAndMapsProfileToLiveWidgetWithoutReusingIdentity() = withPreferences { preferences ->
        preferences.updateSelectedCategories(setOf(NewsCategory.Top, NewsCategory.Business))
        preferences.updateInterval(30L)
        preferences.updateEconomyMode(true)
        val source = preferences.setWidgetPersonalizationEnabled(1501, true) as WidgetConfigMutationResult.Saved
        val sourceConfig = source.record.toUserWidgetConfig().copy(
            selectedCategories = setOf(NewsCategory.Domestic),
            displayCount = 6,
            weatherLocationModeOverride = WeatherLocationMode.Fixed,
            fixedLocationQueryOverride = "Personal-region",
            updateIntervalMinutesOverride = 15L,
        )
        assertTrue(preferences.updateInstanceUserWidgetConfig(1501, source.record.incarnation, source.record.revision, sourceConfig) is WidgetConfigMutationResult.Saved)
        preferences.updateFixedLocationSettings("Private region")
        preferences.saveFixedLocation("Private region", 35.1234, 139.5678, "Private label")
        val raw = preferences.encodeSettingsBackup(intArrayOf(1501))!!
        val backup = decodeSettingsBackup(raw)!!
        assertEquals(1, backup.personalProfiles.size)
        assertNull(backup.personalProfiles.single().overrides?.newsManagementEnabled)
        assertEquals(false, backup.personalProfiles.single().overrides?.rainAlertEnabled)
        assertFalse(raw.contains("1501"))
        assertFalse(raw.contains("35.1234"))
        assertFalse(raw.contains(source.record.incarnation))

        preferences.updateSelectedCategories(setOf(NewsCategory.Top))
        preferences.updateInterval(60L)
        preferences.updateEconomyMode(false)
        val destination = preferences.setWidgetPersonalizationEnabled(1502, true) as WidgetConfigMutationResult.Saved
        val preview = preferences.currentSettingsBackupPreviewSnapshot(setOf(1502))
        val scope = preview.widgets.getValue(1502).scope
        assertNull(backup.personalProfiles.single().overrides?.newsManagementEnabled)
        assertTrue(preferences.applySettingsBackup(
            backup,
            profileAssignments = mapOf(1502 to 0),
            expectedScopes = mapOf(1502 to scope),
            liveWidgetIds = setOf(1502),
            expectedCommon = preview.common,
        ))

        val restoredCommon = preferences.currentSettings()
        val restoredPersonal = preferences.currentSettingsForWidget(1502)
        assertEquals(setOf(NewsCategory.Top, NewsCategory.Business), restoredCommon.selectedCategories)
        assertEquals(30L, restoredCommon.updateIntervalMinutes)
        assertTrue(restoredCommon.economyModeEnabled)
        assertEquals(1502, restoredPersonal.widgetInstanceId)
        assertEquals(destination.record.incarnation, restoredPersonal.widgetInstanceIncarnation)
        assertEquals(setOf(NewsCategory.Domestic), restoredPersonal.selectedCategories)
        assertEquals(15L, restoredPersonal.updateIntervalMinutes)
        assertEquals("Personal-region", restoredPersonal.fixedLocationQuery)
        assertEquals(35.1234, restoredCommon.fixedLatitude!!, 0.0001)
        assertEquals(139.5678, restoredCommon.fixedLongitude!!, 0.0001)

        preferences.updateWeatherForecastEnabled(true)
        preferences.updateRainAlertEnabled(true)
        assertTrue(preferences.currentSettingsForWidget(1502).weatherForecastEnabled)
        assertFalse(preferences.currentSettingsForWidget(1502).rainAlertEnabled)
        assertEquals(15L, preferences.currentSettingsForWidget(1502).updateIntervalMinutes)
    }

    @Test
    fun backupImportRevisionConflictLeavesEveryCommonSettingUntouched() = withPreferences { preferences ->
        preferences.updateSelectedCategories(setOf(NewsCategory.Top, NewsCategory.Business))
        val backup = decodeSettingsBackup(preferences.encodeSettingsBackup(intArrayOf())!!)!!
        val preview = preferences.currentSettingsBackupPreviewSnapshot(setOf(1503))
        preferences.updateSelectedCategories(setOf(NewsCategory.Top))
        val created = preferences.setWidgetPersonalizationEnabled(1503, true) as WidgetConfigMutationResult.Saved
        val before = preferences.currentSettings()
        val expected = SettingsBackupExpectedScope(created.record.incarnation, created.record.revision - 1)
        assertFalse(preferences.applySettingsBackup(
            backup, mapOf(1503 to 0), mapOf(1503 to expected), setOf(1503), preview.common,
        ))
        assertEquals(before.selectedCategories, preferences.currentSettings().selectedCategories)
    }

    @Test
    fun disabledPersonalProfileIsExportedAndCanBeExplicitlyMappedToAnotherLiveId() = withPreferences { preferences ->
        val original = preferences.setWidgetPersonalizationEnabled(1506, true) as WidgetConfigMutationResult.Saved
        val customized = preferences.updateInstanceUserWidgetConfig(
            1506, original.record.incarnation, original.record.revision,
            original.record.toUserWidgetConfig().copy(selectedCategories = setOf(NewsCategory.World), displayCount = 7),
        ) as WidgetConfigMutationResult.Saved
        val disabled = preferences.setWidgetPersonalizationEnabled(
            1506, false, customized.record.incarnation, customized.record.revision,
        ) as WidgetConfigMutationResult.Saved
        assertFalse(disabled.record.enabled)
        val backup = decodeSettingsBackup(preferences.encodeSettingsBackup(intArrayOf(1506))!!)!!
        assertEquals(1, backup.personalProfiles.size)
        assertEquals(listOf(NewsCategory.World.name), backup.personalProfiles.single().selectedCategories)

        val destination = preferences.setWidgetPersonalizationEnabled(1507, true) as WidgetConfigMutationResult.Saved
        val snapshot = preferences.currentSettingsBackupPreviewSnapshot(setOf(1507))
        assertTrue(preferences.applySettingsBackup(
            backup,
            mapOf(1507 to 0),
            mapOf(1507 to snapshot.widgets.getValue(1507).scope),
            setOf(1507),
            snapshot.common,
        ))
        val restored = preferences.currentSettingsForWidget(1507)
        assertTrue(restored.personalizationEnabled)
        assertEquals(setOf(NewsCategory.World), restored.selectedCategories)
        assertEquals(destination.record.incarnation, restored.widgetInstanceIncarnation)
    }

    @Test
    fun productionDataStoreBackupExportsAndRestoresAll64PersonalProfiles() = withPreferences { preferences ->
        val widgetIds = (2_100..2_163).toList()
        widgetIds.forEach { id ->
            assertTrue(preferences.setWidgetPersonalizationEnabled(id, true) is WidgetConfigMutationResult.Saved)
        }

        val raw = preferences.encodeSettingsBackup(widgetIds.toIntArray())
        assertNotNull(raw)
        val backup = decodeSettingsBackup(raw!!)
        assertNotNull(backup)
        assertEquals(MAX_SETTINGS_BACKUP_PROFILES, backup!!.personalProfiles.size)

        val snapshot = preferences.currentSettingsBackupPreviewSnapshot(widgetIds.toSet())
        val assignments = widgetIds.mapIndexed { index, id -> id to index }.toMap()
        val expected = widgetIds.associateWith { snapshot.widgets.getValue(it).scope }
        assertTrue(preferences.applySettingsBackup(
            backup,
            assignments,
            expected,
            widgetIds.toSet(),
            snapshot.common,
        ))
        assertTrue(preferences.currentSettingsForWidget(widgetIds.last()).personalizationEnabled)
        assertEquals(MAX_SETTINGS_BACKUP_PROFILES, decodeSettingsBackup(
            preferences.encodeSettingsBackup(widgetIds.toIntArray())!!,
        )!!.personalProfiles.size)
    }

    @Test
    fun backupPreviewRejectsCommonSettingsChangedAwayAndBack() = withPreferences { preferences ->
        preferences.updateInterval(30L)
        val backup = decodeSettingsBackup(preferences.encodeSettingsBackup(intArrayOf())!!)!!
        val preview = preferences.currentSettingsBackupPreviewSnapshot(setOf(1504))
        preferences.updateInterval(60L)
        preferences.updateInterval(30L)
        val created = preferences.setWidgetPersonalizationEnabled(1504, true) as WidgetConfigMutationResult.Saved
        val scope = SettingsBackupExpectedScope(created.record.incarnation, created.record.revision)
        val before = preferences.currentSettings()
        assertFalse(preferences.applySettingsBackup(
            backup, mapOf(1504 to 0), mapOf(1504 to scope), setOf(1504), preview.common,
        ))
        assertEquals(before.updateIntervalMinutes, preferences.currentSettings().updateIntervalMinutes)
    }

    @Test
    fun terminalNewsFailureAcknowledgesOnlyAfterRetryBudgetIsExhausted() = withPreferences { preferences ->
        val generation = preferences.enqueueManualRefreshRequest(
            null, null, 0L, listOf(NewsCategory.Top.name), weather = false, rainAlert = false,
        )!!
        val requestId = preferences.claimPendingManualRefreshRequests(generation, emptySet()).single().requestId
        var fetchCalls = 0
        var pending = setOf(NewsCategory.Top)
        repeat(3) { attempt ->
            val batch = com.tksapec.ywidget.work.fetchNewsBatchPreservingPartial(
                pending.toList(), categoryTimeoutMillis = 1_000L, totalTimeoutMillis = 2_000L,
            ) { fetchCalls++; throw java.io.IOException("offline") }
            val retryable = batch.zip(pending.toList()).filter { it.first.isFailure }.map { it.second }.toSet()
            val terminal = com.tksapec.ywidget.work.terminalManualNewsCategories(pending, retryable, attempt)
            assertTrue(preferences.saveNewsCategoryResults(terminal.map { category ->
                NewsCategoryFetchUpdate(category, null, 1_000L + attempt, retryPending = false, unresolvedFailure = true)
            }, generation))
            assertTrue(preferences.completeManualRefreshProgress(
                setOf(requestId), generation, completedCategories = terminal,
            ))
            pending -= terminal
            if (attempt < 2) {
                assertTrue(pending.isNotEmpty())
                preferences.releaseManualRefreshRequests(setOf(requestId), generation)
                assertEquals(requestId, preferences.claimPendingManualRefreshRequests(generation, emptySet()).single().requestId)
            }
        }
        assertEquals(3, fetchCalls)
        assertTrue(pending.isEmpty())
        assertTrue(preferences.settleManualRefreshRequests(setOf(requestId), generation))
        assertTrue(preferences.claimPendingManualRefreshRequests(generation, emptySet()).isEmpty())
    }

    @Test
    fun individualFixedOverrideDoesNotInheritResolvedCommonCoordinatesInFingerprint() = withPreferences { preferences ->
        preferences.updateFixedLocationSettings("Common A")
        preferences.saveFixedLocation("Common A", 35.0, 139.0, "A")
        val created = preferences.setWidgetPersonalizationEnabled(910, true) as WidgetConfigMutationResult.Saved
        val common = preferences.currentSettings()
        val individualized = preferences.updateInstanceUserWidgetConfig(
            910, created.record.incarnation, created.record.revision,
            created.record.toUserWidgetConfig().copy(
                weatherLocationModeOverride = WeatherLocationMode.Fixed,
                fixedLocationQueryOverride = "Individual B",
            ),
        ) as WidgetConfigMutationResult.Saved
        val effective = preferences.currentSettingsForWidget(910)

        assertEquals("Individual B", effective.fixedLocationQuery)
        assertNull(effective.fixedLatitude)
        assertNull(effective.fixedLongitude)
        assertEquals(
            preferences.effectiveWeatherSettingsFingerprint(effective),
            preferences.effectiveWeatherSettingsFingerprint(common, true, individualized.record.toUserWidgetConfig()),
        )
        assertTrue(
            preferences.effectiveWeatherSettingsFingerprint(common, true, individualized.record.toUserWidgetConfig()) !=
                preferences.effectiveWeatherSettingsFingerprint(common),
        )
    }

    @Test
    fun personalizedWeatherInheritingSameFixedLocationUsesCommonOwnerAndAcknowledgesManualRequest() = withPreferences { preferences ->
        preferences.updateFixedLocationSettings("A")
        preferences.saveFixedLocation("A", 35.0, 139.0, "A")
        val configured = preferences.setWidgetPersonalizationEnabled(911, true) as WidgetConfigMutationResult.Saved
        val common = preferences.currentSettings()
        val effective = preferences.currentSettingsForWidget(911)
        assertEquals(preferences.effectiveWeatherSettingsFingerprint(common),
            preferences.effectiveWeatherSettingsFingerprint(effective))

        val generation = preferences.enqueueManualRefreshRequest(
            911, configured.record.incarnation, configured.record.revision, emptyList(), weather = true, rainAlert = false,
        )!!
        val request = preferences.claimPendingManualRefreshRequests(generation, setOf(911)).single()
        val now = System.currentTimeMillis()
        val result = com.tksapec.ywidget.work.executeWeatherRefresh(
            preferences = preferences, liveWidgetIds = setOf(911), targetWidgetId = -1,
            manualRequests = listOf(request), manualInvocation = false, dueOnly = false,
            expectedGeneration = generation, runAttemptCount = 0, nowMillis = now,
            hasLocationPermission = { false },
            resolveTarget = { _, _ -> com.tksapec.ywidget.work.WeatherTarget(35.0, 139.0, "A") },
            fetchWeather = { _, _ -> com.tksapec.ywidget.network.CurrentWeather(1, 20.0, now) },
            isTransientFailure = { false }, fetchCompletedAtMillis = { now },
        )
        assertEquals(setOf(request.requestId), result.completedManualRequestIds)
        assertNull(preferences.currentSharedWeatherCache().envelope.bindings.single().appWidgetId)
        assertEquals(1, preferences.currentSettingsForWidget(911).weatherCode)
    }

    @Test
    fun resolvedCommonAAndIndividualFixedBProducesAcceptedBindingAndVisibleResult() = withPreferences { preferences ->
        preferences.updateFixedLocationSettings("A")
        preferences.saveFixedLocation("A", 35.0, 139.0, "A")
        val created = preferences.setWidgetPersonalizationEnabled(913, true) as WidgetConfigMutationResult.Saved
        val individualized = preferences.updateInstanceUserWidgetConfig(
            913, created.record.incarnation, created.record.revision,
            created.record.toUserWidgetConfig().copy(
                weatherLocationModeOverride = WeatherLocationMode.Fixed,
                fixedLocationQueryOverride = "B",
            ),
        ) as WidgetConfigMutationResult.Saved
        val before = preferences.currentSettingsForWidget(913)
        assertNull(before.fixedLatitude)
        assertNull(before.fixedLongitude)
        val generation = preferences.enqueueManualRefreshRequest(
            913, individualized.record.incarnation, individualized.record.revision,
            emptyList(), weather = true, rainAlert = false,
        )!!
        val request = preferences.claimPendingManualRefreshRequests(generation, setOf(913)).single()
        val now = System.currentTimeMillis()
        val result = com.tksapec.ywidget.work.executeWeatherRefresh(
            preferences, setOf(913), -1, listOf(request), false, false, generation, 0, now,
            hasLocationPermission = { false },
            resolveTarget = { settings, _ ->
                assertEquals("B", settings.fixedLocationQuery)
                com.tksapec.ywidget.work.WeatherTarget(40.0, 140.0, "B")
            },
            fetchWeather = { _, _ -> com.tksapec.ywidget.network.CurrentWeather(61, 17.0, now) },
            isTransientFailure = { false }, fetchCompletedAtMillis = { now },
        )
        assertEquals(setOf(request.requestId), result.completedManualRequestIds)
        val binding = preferences.currentSharedWeatherCache().envelope.bindings.single()
        assertEquals(913, binding.appWidgetId)
        assertEquals(preferences.effectiveWeatherSettingsFingerprint(preferences.currentSettingsForWidget(913)),
            binding.effectiveSettingsFingerprint)
        assertEquals(61, preferences.currentSettingsForWidget(913).weatherCode)

        val afterA = preferences.updateInstanceUserWidgetConfig(
            913, individualized.record.incarnation, preferences.currentSettingsForWidget(913).widgetConfigRevision,
            preferences.currentSettingsForWidget(913).let { individualized.record.toUserWidgetConfig().copy(
                weatherLocationModeOverride = WeatherLocationMode.Fixed, fixedLocationQueryOverride = "A") },
        )
        assertTrue(afterA is WidgetConfigMutationResult.Saved)
        assertEquals(preferences.effectiveWeatherSettingsFingerprint(preferences.currentSettings()),
            preferences.effectiveWeatherSettingsFingerprint(preferences.currentSettingsForWidget(913)))
    }

    @Test
    fun forecastOptInUsesWorkerPipelineCachesAndProjectsForecastAndOffAddsNoFetch() = withPreferences { preferences ->
        preferences.updateFixedLocationSettings("A")
        preferences.saveFixedLocation("A", 35.0, 139.0, "A")
        val created = preferences.setWidgetPersonalizationEnabled(912, true) as WidgetConfigMutationResult.Saved
        val configured = preferences.updateInstanceUserWidgetConfig(
            912, created.record.incarnation, created.record.revision,
            created.record.toUserWidgetConfig().copy(weatherForecastEnabledOverride = true),
        ) as WidgetConfigMutationResult.Saved
        val generation = preferences.enqueueManualRefreshRequest(
            912, configured.record.incarnation, configured.record.revision, emptyList(), weather = true, rainAlert = false,
        )!!
        val request = preferences.claimPendingManualRefreshRequests(generation, setOf(912)).single()
        val now = System.currentTimeMillis()
        var forecastCalls = 0
        val snapshot = WeatherForecastSnapshot(
            fetchedAtMillis = now, timezone = "Asia/Tokyo",
            hourly = listOf(ForecastHour(now + 60_000L, 18.0, 2, 20)),
            daily = listOf(ForecastDay(now, 10.0, 22.0, 2)),
        )
        suspend fun executeForecastAttempt(currentRequest: ManualRefreshRequest, attempt: Int) = com.tksapec.ywidget.work.executeWeatherRefresh(
            preferences, setOf(912), -1, listOf(currentRequest), false, false, generation, attempt, now + attempt,
            hasLocationPermission = { false },
            resolveTarget = { _, _ -> com.tksapec.ywidget.work.WeatherTarget(35.0, 139.0, "A") },
            fetchWeather = { _, _ -> com.tksapec.ywidget.network.CurrentWeather(1, 20.0, now + attempt) },
            isTransientFailure = { it is java.io.IOException }, fetchCompletedAtMillis = { now + attempt },
            fetchForecast = { _, _ ->
                forecastCalls++
                if (forecastCalls == 1) throw java.io.IOException("offline")
                snapshot.copy(fetchedAtMillis = now + attempt)
            },
        )
        val failedForecast = executeForecastAttempt(request, 0)
        assertTrue(failedForecast.retry)
        assertTrue(failedForecast.completedManualRequestIds.isEmpty())
        assertNotNull(preferences.currentSettingsForWidget(912).weatherForecastError)
        preferences.releaseManualRefreshRequests(setOf(request.requestId), generation)
        val retryRequest = preferences.claimPendingManualRefreshRequests(generation, setOf(912)).single()
        val result = executeForecastAttempt(retryRequest, 1)
        assertEquals(setOf(request.requestId), result.completedManualRequestIds)
        val projected = preferences.currentSettingsForWidget(912)
        assertEquals(true, projected.weatherForecastEnabled)
        assertEquals(18.0, projected.weatherForecast!!.hourly.single().temperatureCelsius!!, 0.0)
        assertEquals("Asia/Tokyo", projected.weatherForecast!!.timezone)
        assertEquals(2, forecastCalls)
        assertTrue(preferences.completeManualRefreshProgress(
            setOf(retryRequest.requestId), generation, completedWeatherRequestIds = result.completedManualRequestIds,
        ))
        assertTrue(preferences.settleManualRefreshRequests(setOf(retryRequest.requestId), generation))

        val afterDisable = preferences.updateInstanceUserWidgetConfig(
            912, configured.record.incarnation, configured.record.revision,
            configured.record.toUserWidgetConfig().copy(weatherForecastEnabledOverride = false),
        ) as WidgetConfigMutationResult.Saved
        val secondGeneration = preferences.currentSettings().refreshGeneration
        com.tksapec.ywidget.work.executeWeatherRefresh(
            preferences, setOf(912), -1, emptyList(), false, false, secondGeneration, 0, now + 60_000L,
            hasLocationPermission = { false },
            resolveTarget = { _, _ -> com.tksapec.ywidget.work.WeatherTarget(35.0, 139.0, "A") },
            fetchWeather = { _, _ -> com.tksapec.ywidget.network.CurrentWeather(1, 20.0, now + 60_000L) },
            isTransientFailure = { false }, fetchCompletedAtMillis = { now + 60_000L },
            fetchForecast = { _, _ -> forecastCalls++; snapshot },
        )
        assertEquals(2, forecastCalls)
        assertEquals(false, preferences.currentSettingsForWidget(912).weatherForecastEnabled)
        assertTrue(afterDisable.record.revision > configured.record.revision)
    }

    @Test
    fun generationReplacementClearsOldCategoryMarkerAndOldWorkerCannotClearNewOwner() = withPreferences { preferences ->
        assertTrue(preferences.updateNewsCategoriesRefreshing(setOf(NewsCategory.Top), true, expectedGeneration = 0L))
        assertTrue(preferences.currentNewsCategoryCache().envelope.records.single { it.categoryName == NewsCategory.Top.name }.refreshing)

        val newGeneration = preferences.updateRefreshQueued(true)
        assertEquals(1L, newGeneration)
        val afterReplacement = preferences.currentNewsCategoryCache().envelope.records.associateBy { it.categoryName }
        assertFalse(afterReplacement.getValue(NewsCategory.Top.name).refreshing)
        assertNull(afterReplacement.getValue(NewsCategory.Top.name).refreshGeneration)

        assertTrue(preferences.updateNewsCategoriesRefreshing(setOf(NewsCategory.World), true, newGeneration))
        assertFalse(preferences.updateNewsCategoriesRefreshing(setOf(NewsCategory.World), false, expectedGeneration = 0L))
        val afterStaleWorker = preferences.currentNewsCategoryCache().envelope.records.associateBy { it.categoryName }
        assertTrue(afterStaleWorker.getValue(NewsCategory.World.name).refreshing)
        assertEquals(newGeneration, afterStaleWorker.getValue(NewsCategory.World.name).refreshGeneration)

        preferences.updateRefreshQueued(true)
        val afterSecondReplacement = preferences.currentNewsCategoryCache().envelope.records.associateBy { it.categoryName }
        assertTrue(afterSecondReplacement.values.none { it.refreshing })
    }

    @Test
    fun manualRefreshRequestsPersistCoalesceClaimReleaseAndAcknowledge() = withPreferences { preferences ->
        val generation = preferences.enqueueManualRefreshRequest(
            appWidgetId = 42,
            expectedIncarnation = null,
            expectedRevision = 0L,
            categoryNames = listOf(NewsCategory.Top.name),
            weather = true,
            rainAlert = false,
            nowMillis = 10_000L,
        )
        assertNotNull(generation)
        assertTrue(preferences.hasPendingManualRefreshRequests())
        assertEquals(generation, preferences.enqueueManualRefreshRequest(
            appWidgetId = 42,
            expectedIncarnation = null,
            expectedRevision = 0L,
            categoryNames = listOf(NewsCategory.Top.name),
            weather = true,
            rainAlert = false,
            nowMillis = 11_000L,
        ))
        val firstClaim = preferences.claimPendingManualRefreshRequests(generation!!, setOf(42))
        assertEquals(1, firstClaim.size)
        assertEquals(setOf(NewsCategory.Top.name), firstClaim.single().categoryNames.toSet())
        preferences.releaseManualRefreshRequests(setOf(firstClaim.single().requestId), generation)
        val afterRestart = preferences.claimPendingManualRefreshRequests(generation, setOf(42))
        assertEquals(firstClaim.single().requestId, afterRestart.single().requestId)
        assertTrue(preferences.acknowledgeManualRefreshRequests(setOf(afterRestart.single().requestId), generation))
        assertFalse(preferences.hasPendingManualRefreshRequests())
        assertTrue(preferences.claimPendingManualRefreshRequests(generation, setOf(42)).isEmpty())
    }

    @Test
    fun manualRefreshRetryRetainsOnlyIncompleteCategoryAndOwnerProgress() = withPreferences { preferences ->
        preferences.updateSelectedCategories(setOf(NewsCategory.Top, NewsCategory.World))
        val generation = preferences.enqueueManualRefreshRequest(
            appWidgetId = 42,
            expectedIncarnation = null,
            expectedRevision = 0L,
            categoryNames = listOf(NewsCategory.Top.name, NewsCategory.World.name),
            weather = true,
            rainAlert = false,
        )!!
        val firstClaim = preferences.claimPendingManualRefreshRequests(generation, setOf(42)).single()
        assertTrue(preferences.completeManualRefreshProgress(
            setOf(firstClaim.requestId), generation,
            completedCategories = setOf(NewsCategory.Top),
            completedWeatherRequestIds = setOf(firstClaim.requestId),
        ))
        assertTrue(preferences.settleManualRefreshRequests(setOf(firstClaim.requestId), generation))
        val retry = preferences.claimPendingManualRefreshRequests(generation, setOf(42)).single()
        assertEquals(listOf(NewsCategory.World.name), retry.categoryNames)
        assertFalse(retry.weather)
        assertTrue(preferences.acknowledgeManualRefreshRequests(setOf(retry.requestId), generation))
        assertFalse(preferences.hasPendingManualRefreshRequests())
    }

    @Test
    fun manualRequestSurvivesStyleRevisionButIsDiscardedWhenWidgetIsNotLive() = withPreferences { preferences ->
        val enabled = preferences.setWidgetPersonalizationEnabled(73, true) as WidgetConfigMutationResult.Saved
        val record = enabled.record
        val generation = preferences.enqueueManualRefreshRequest(
            appWidgetId = 73,
            expectedIncarnation = record.incarnation,
            expectedRevision = record.revision,
            categoryNames = listOf(NewsCategory.Top.name),
            weather = false,
            rainAlert = false,
        )!!
        assertTrue(preferences.claimPendingManualRefreshRequests(generation, emptySet()).isEmpty())
        val secondGeneration = preferences.enqueueManualRefreshRequest(
            appWidgetId = 73,
            expectedIncarnation = record.incarnation,
            expectedRevision = record.revision,
            categoryNames = listOf(NewsCategory.Top.name),
            weather = false,
            rainAlert = false,
        )!!
        val changed = preferences.updateInstanceUserWidgetConfig(
            73,
            record.incarnation,
            record.revision,
            record.toUserWidgetConfig().copy(displayCount = 5),
        )
        assertTrue(changed is WidgetConfigMutationResult.Saved)
        val afterStyleChange = preferences.claimPendingManualRefreshRequests(secondGeneration, setOf(73)).single()
        assertEquals(record.incarnation, afterStyleChange.incarnation)
        assertEquals((changed as WidgetConfigMutationResult.Saved).record.revision, afterStyleChange.configRevision)
        assertEquals(listOf(NewsCategory.Top.name), afterStyleChange.categoryNames)
    }

    @Test
    fun firstPersonalizationSnapshotsCurrentCommonWeatherRainAndIntervalDefaults() = withPreferences { preferences ->
        preferences.updateFixedLocationSettings("仙台市")
        preferences.updateRainAlertEnabled(true)
        preferences.updateInterval(30L)
        val saved = preferences.setWidgetPersonalizationEnabled(74, true) as WidgetConfigMutationResult.Saved
        val effective = preferences.currentSettingsForWidget(74)
        assertEquals(WeatherLocationMode.Fixed, effective.weatherLocationMode)
        assertEquals("仙台市", effective.fixedLocationQuery)
        assertEquals(WeatherLocationMode.Fixed, saved.record.weatherLocationModeOverride?.let(WeatherLocationMode::fromName))
        assertEquals("仙台市", saved.record.fixedLocationQueryOverride)
        assertEquals(true, saved.record.rainAlertEnabledOverride)
        assertEquals(30L, saved.record.updateIntervalMinutesOverride)
    }

    @Test
    fun personalWeatherResultUsesItsOwnerBindingAndDoesNotOverwriteCommonWeather() = withPreferences { preferences ->
        val now = System.currentTimeMillis()
        preferences.saveWeather(1, 12.0, "Common", now)
        preferences.updateFixedLocationSettings("Common")
        preferences.saveWeather(1, 12.0, "Common", now)
        val enabled = preferences.setWidgetPersonalizationEnabled(91, true) as WidgetConfigMutationResult.Saved
        val saved = preferences.updateInstanceUserWidgetConfig(
            91,
            enabled.record.incarnation,
            enabled.record.revision,
            enabled.record.toUserWidgetConfig().copy(
                weatherLocationModeOverride = WeatherLocationMode.Fixed,
                fixedLocationQueryOverride = "Osaka",
            ),
        ) as WidgetConfigMutationResult.Saved
        val key = weatherRequestKey(34.6937, 135.5023)
        assertTrue(preferences.saveSharedWeatherCache(
            results = listOf(SharedWeatherResultRecord(key, 61, 21.5, now, now)),
            bindings = listOf(SharedWeatherBinding(91, saved.record.incarnation, saved.record.revision, key, "Osaka",
                effectiveSettingsFingerprint = preferences.effectiveWeatherSettingsFingerprint(preferences.currentSettingsForWidget(91)))),
            expectedGeneration = preferences.currentSettings().rainAlertGeneration,
        ))
        val styleChanged = preferences.updateInstanceUserWidgetConfig(
            91, saved.record.incarnation, saved.record.revision,
            saved.record.toUserWidgetConfig().copy(displayStyle = DisplayStyle.Compact),
        ) as WidgetConfigMutationResult.Saved
        val personal = preferences.currentSettingsForWidget(91)
        assertEquals(61, personal.weatherCode)
        assertEquals(21.5, personal.temperatureCelsius!!, 0.0)
        assertEquals("Osaka", personal.locationLabel)
        val common = preferences.currentSettingsForWidget(92)
        assertEquals(1, common.weatherCode)
        assertEquals(now, common.weatherUpdatedAtMillis)
        assertEquals(DisplayStyle.Compact, personal.displayStyle)
    }

    @Test
    fun personalRainResultProjectsOnlyToItsOwnerAndKeepsCommonCompatibilityState() = withPreferences { preferences ->
        val now = System.currentTimeMillis()
        preferences.updateRainAlertEnabled(true)
        preferences.saveRainAlert(RainAlertState(RainAlertLevel.Watch, 40, now + 40 * 60_000L, 0.7, false, now))
        val commonBefore = preferences.currentSettings().rainAlertLevel
        val enabled = preferences.setWidgetPersonalizationEnabled(92, true) as WidgetConfigMutationResult.Saved
        val saved = preferences.updateInstanceUserWidgetConfig(
            92, enabled.record.incarnation, enabled.record.revision,
            enabled.record.toUserWidgetConfig().copy(
                weatherLocationModeOverride = WeatherLocationMode.Fixed,
                fixedLocationQueryOverride = "札幌市",
                rainAlertEnabledOverride = true,
            ),
        ) as WidgetConfigMutationResult.Saved
        val key = rainRequestKey(43.0, 141.0)
        assertTrue(preferences.saveSharedRainCache(
            records = listOf(SharedRainRecord(key, RainAlertLevel.Imminent.name, 10, now + 10 * 60_000L, 3.0, false, now)),
            bindings = listOf(SharedRainBinding(92, saved.record.incarnation, saved.record.revision, key)),
            expectedGeneration = preferences.currentSettings().rainAlertGeneration,
        ))
        assertEquals(RainAlertLevel.Imminent, preferences.currentSettingsForWidget(92).rainAlertLevel)
        assertEquals(commonBefore, preferences.currentSettings().rainAlertLevel)
        val changed = preferences.updateInstanceUserWidgetConfig(
            92, saved.record.incarnation, saved.record.revision,
            saved.record.toUserWidgetConfig().copy(rainAlertEnabledOverride = false),
        ) as WidgetConfigMutationResult.Saved
        assertEquals(RainAlertLevel.None, preferences.currentSettingsForWidget(92).rainAlertLevel)
    }

    @Test
    fun sharedRainRepositoryAndProductionCoordinatorPersistIsolatedSuccessAndRetry() = withPreferences { preferences ->
        val configA = preferences.setWidgetPersonalizationEnabled(101, true) as WidgetConfigMutationResult.Saved
        val configB = preferences.setWidgetPersonalizationEnabled(102, true) as WidgetConfigMutationResult.Saved
        val a = preferences.updateInstanceUserWidgetConfig(101, configA.record.incarnation, configA.record.revision,
            configA.record.toUserWidgetConfig().copy(weatherLocationModeOverride = WeatherLocationMode.Fixed, fixedLocationQueryOverride = "札幌", rainAlertEnabledOverride = true)) as WidgetConfigMutationResult.Saved
        val b = preferences.updateInstanceUserWidgetConfig(102, configB.record.incarnation, configB.record.revision,
            configB.record.toUserWidgetConfig().copy(weatherLocationModeOverride = WeatherLocationMode.Fixed, fixedLocationQueryOverride = "札幌", rainAlertEnabledOverride = true)) as WidgetConfigMutationResult.Saved
        val now = System.currentTimeMillis()
        val key = rainRequestKey(43.0, 141.0)
        var calls = 0
        val outcomes = SharedRainAcquisitionCoordinator().fetchDue(listOf(
            RainFetchDemand("a", key, 43.0, 141.0, 0L),
            RainFetchDemand("b", key, 43.0, 141.0, 0L),
        ), now) { _, _ -> calls++; RainAlertState(RainAlertLevel.Soon, 25, now + 25 * 60_000L, 1.2, false, now) }
        assertEquals(1, calls)
        assertEquals(setOf("a", "b"), outcomes.single().owners)
        val bindings = listOf(
            SharedRainBinding(101, a.record.incarnation, a.record.revision, key),
            SharedRainBinding(102, b.record.incarnation, b.record.revision, key),
        )
        val alert = outcomes.single().value!!
        assertTrue(preferences.saveSharedRainCache(
            listOf(SharedRainRecord(key, alert.level.name, alert.minutesUntilRain, alert.rainAtMillis, alert.rainfallMmPerHour, alert.nearbyOnly, alert.updatedAtMillis)),
            bindings, preferences.currentSettings().rainAlertGeneration,
        ))
        assertEquals(RainAlertLevel.Soon, preferences.currentSettingsForWidget(101).rainAlertLevel)
        assertEquals(RainAlertLevel.Soon, preferences.currentSettingsForWidget(102).rainAlertLevel)

        val otherKey = rainRequestKey(35.0, 139.0)
        val failure = SharedRainAcquisitionCoordinator().fetchDue(
            listOf(RainFetchDemand("common", otherKey, 35.0, 139.0, 0L)), now,
        ) { _, _ -> error("offline") }.single()
        assertNotNull(failure.failure)
        val retry = SharedRainRecord(otherKey, RainAlertLevel.None.name, updatedAtMillis = now, lastError = "雨予報通信エラー", retryPending = true)
        assertTrue(preferences.saveSharedRainCache(listOf(retry), emptyList(), preferences.currentSettings().rainAlertGeneration))
        assertTrue(preferences.currentSharedRainCache().envelope.records.single { it.requestKey == otherKey }.retryPending)
        assertEquals(RainAlertLevel.Soon, preferences.currentSettingsForWidget(101).rainAlertLevel)
    }

    @Test
    fun rainOnlyManualIntentSurvivesDispatchUntilRainWorkerAcknowledgesIt() = withPreferences { preferences ->
        val record = (preferences.setWidgetPersonalizationEnabled(103, true) as WidgetConfigMutationResult.Saved).record
        val generation = preferences.enqueueManualRefreshRequest(103, record.incarnation, record.revision, emptyList(), false, true)!!
        val claimed = preferences.claimPendingManualRefreshRequests(generation, setOf(103)).single()
        preferences.releaseManualRefreshRequests(setOf(claimed.requestId), generation)
        val afterProcessRestart = preferences.claimPendingManualRefreshRequests(generation, setOf(103)).single()
        assertTrue(afterProcessRestart.rainAlert)
        assertTrue(preferences.markManualRainRequestsScheduled(setOf(afterProcessRestart.requestId), generation))
        assertFalse(preferences.hasPendingManualRefreshRequests())
        val stillDurable = preferences.currentManualRefreshRequests().envelope.requests.single()
        assertTrue(stillDurable.rainAlert)
        assertTrue(stillDurable.rainAlertScheduled)
        assertTrue(preferences.claimPendingManualRefreshRequests(generation, setOf(103)).isEmpty())
        assertTrue(preferences.completeManualRainRequests(setOf(afterProcessRestart.requestId)))
        assertTrue(preferences.currentManualRefreshRequests().envelope.requests.isEmpty())
        // If dispatch succeeded and the Worker completed before the caller persisted its schedule marker,
        // the late marker write must not recreate the already completed request.
        assertTrue(preferences.markManualRainRequestsScheduled(setOf(afterProcessRestart.requestId), generation))
        assertTrue(preferences.currentManualRefreshRequests().envelope.requests.isEmpty())
    }

    @Test
    fun commonManualRainScopeUsesTheSameRevisionForEnqueueAndWorkerMatching() = withPreferences { preferences ->
        preferences.updateRainAlertEnabled(true)
        val record = (preferences.setWidgetPersonalizationEnabled(203, true) as WidgetConfigMutationResult.Saved).record
        val generation = preferences.enqueueManualRefreshRequest(203, record.incarnation, record.revision, emptyList(), false, true)!!
        val queued = preferences.claimPendingManualRefreshRequests(generation, setOf(203)).single()
        val currentRevision = preferences.effectiveCommonRainRevision(preferences.currentSettings())
        assertEquals(203, queued.appWidgetId)
        assertEquals(record.incarnation, queued.incarnation)
        assertEquals(record.revision, queued.configRevision)
        val scope = queued.rainScopeToken!!
        assertEquals(com.tksapec.ywidget.work.commonRainScopeToken(currentRevision), scope)
        assertTrue(com.tksapec.ywidget.work.commonRainScopeMatches(setOf(scope), currentRevision))
        assertFalse(com.tksapec.ywidget.work.commonRainScopeMatches(setOf(scope), currentRevision + 1L))
    }

    @Test
    fun rainScopeNormalizationPreservesWidgetTargetsForNewsAndWeatherAndCommonWidgetTap() = withPreferences { preferences ->
        preferences.updateSelectedCategories(setOf(NewsCategory.Business))
        preferences.updateRainAlertEnabled(true)
        val personal = preferences.setWidgetPersonalizationEnabled(204, true) as WidgetConfigMutationResult.Saved
        val personalGeneration = preferences.enqueueManualRefreshRequest(
            204, personal.record.incarnation, personal.record.revision,
            listOf(NewsCategory.Business.name), weather = true, rainAlert = true,
        )!!
        val personalRequest = preferences.claimPendingManualRefreshRequests(personalGeneration, setOf(204)).single()
        assertEquals(204, personalRequest.appWidgetId)
        assertTrue(personalRequest.weather)
        assertEquals(listOf(NewsCategory.Business.name), personalRequest.categoryNames)
        assertEquals(com.tksapec.ywidget.work.commonRainScopeToken(
            preferences.effectiveCommonRainRevision(preferences.currentSettings()),
        ), personalRequest.rainScopeToken)
        assertTrue(preferences.acknowledgeManualRefreshRequests(setOf(personalRequest.requestId), personalGeneration))

        val commonGeneration = preferences.enqueueManualRefreshRequest(
            205, null, 0L, emptyList(), weather = false, rainAlert = true,
        )!!
        val commonRequest = preferences.claimPendingManualRefreshRequests(commonGeneration, setOf(205)).single()
        assertEquals(205, commonRequest.appWidgetId)
        assertEquals(com.tksapec.ywidget.work.commonRainScopeToken(
            preferences.effectiveCommonRainRevision(preferences.currentSettings()),
        ), commonRequest.rainScopeToken)
    }

    @Test
    fun changingCommonRainTargetDropsOnlyObsoleteRainIntentFromWidgetRequest() = withPreferences { preferences ->
        preferences.updateSelectedCategories(setOf(NewsCategory.Business))
        preferences.updateFixedLocationSettings("Sendai")
        preferences.updateRainAlertEnabled(true)
        val personal = preferences.setWidgetPersonalizationEnabled(206, true) as WidgetConfigMutationResult.Saved
        val generation = preferences.enqueueManualRefreshRequest(
            206, personal.record.incarnation, personal.record.revision,
            listOf(NewsCategory.Business.name), weather = true, rainAlert = true,
        )!!
        preferences.updateFixedLocationSettings("Sapporo")
        val currentGeneration = preferences.currentSettings().refreshGeneration
        val claimed = preferences.claimPendingManualRefreshRequests(currentGeneration, setOf(206)).single()
        assertEquals(206, claimed.appWidgetId)
        assertFalse(claimed.rainAlert)
        assertFalse(claimed.rainAlertScheduled)
        assertTrue(claimed.weather)
        assertEquals(listOf(NewsCategory.Business.name), claimed.categoryNames)
        assertTrue(preferences.currentSettings().refreshGeneration > generation)
    }

    @Test
    fun styleOnlyConfigRevisionKeepsPendingWeatherAndRainScopes() = withPreferences { preferences ->
        preferences.updateSelectedCategories(setOf(NewsCategory.Business))
        preferences.updateFixedLocationSettings("Sendai")
        preferences.updateRainAlertEnabled(true)
        val created = preferences.setWidgetPersonalizationEnabled(207, true) as WidgetConfigMutationResult.Saved
        val generation = preferences.enqueueManualRefreshRequest(
            207, created.record.incarnation, created.record.revision,
            listOf(NewsCategory.Business.name), weather = true, rainAlert = true,
        )!!
        val firstClaim = preferences.claimPendingManualRefreshRequests(generation, setOf(207)).single()
        preferences.releaseManualRefreshRequests(setOf(firstClaim.requestId), generation)
        val updated = preferences.updateInstanceUserWidgetConfig(
            207, created.record.incarnation, created.record.revision,
            created.record.toUserWidgetConfig().copy(displayStyle = DisplayStyle.Compact),
        ) as WidgetConfigMutationResult.Saved
        val afterStyleChange = preferences.claimPendingManualRefreshRequests(generation, setOf(207)).single()
        assertEquals(updated.record.revision, afterStyleChange.configRevision)
        assertEquals(listOf(NewsCategory.Business.name), afterStyleChange.categoryNames)
        assertTrue(afterStyleChange.weather)
        assertTrue(afterStyleChange.rainAlert)
        assertEquals(firstClaim.rainScopeToken, afterStyleChange.rainScopeToken)
    }

    @Test
    fun personalizedRainOwnerUsesSharedCommonBindingUntilAnEffectiveRainSettingDiffers() {
        val common = WidgetSettings(
            rainAlertEnabled = true,
            weatherLocationMode = WeatherLocationMode.Fixed,
            fixedLocationQuery = "Sapporo",
            fixedLatitude = 43.0618,
            fixedLongitude = 141.3545,
        )
        val inherited = common.copy(personalizationEnabled = true, widgetInstanceId = 42)

        assertTrue(com.tksapec.ywidget.work.isCommonEffectiveRainOwner(inherited, common))
        assertTrue(com.tksapec.ywidget.work.isCommonRainConsumer(inherited, common))
        assertFalse(com.tksapec.ywidget.work.isCommonEffectiveRainOwner(
            inherited.copy(fixedLocationQuery = "Hakodate", fixedLatitude = 41.7687, fixedLongitude = 140.7290), common,
        ))
        assertFalse(com.tksapec.ywidget.work.isCommonRainConsumer(
            inherited.copy(fixedLocationQuery = "Hakodate", fixedLatitude = 41.7687, fixedLongitude = 140.7290), common,
        ))
        assertFalse(com.tksapec.ywidget.work.isCommonEffectiveRainOwner(inherited.copy(rainAlertEnabled = false), common))
    }

    @Test
    fun explicitPersonalRainOverridesEqualToCommonProjectCommonBinding() = withPreferences { preferences ->
        preferences.updateFixedLocationSettings("Sapporo")
        preferences.updateRainAlertEnabled(true)
        val personalized = preferences.setWidgetPersonalizationEnabled(208, true) as WidgetConfigMutationResult.Saved
        val effective = preferences.currentSettingsForWidget(208)
        val common = preferences.currentSettings()
        assertTrue(effective.personalizationEnabled)
        assertTrue(com.tksapec.ywidget.work.isCommonEffectiveRainOwner(effective, common))

        val key = rainRequestKey(43.0618, 141.3545)
        val revision = preferences.effectiveCommonRainRevision(common)
        assertTrue(preferences.saveSharedRainCache(
            listOf(SharedRainRecord(key, RainAlertLevel.Watch.name, 25, 100_000L, 1.2, false, 90_000L)),
            listOf(SharedRainBinding(
                appWidgetId = null,
                incarnation = null,
                configRevision = revision,
                requestKey = key,
                effectiveSettingsFingerprint = preferences.effectiveRainSettingsFingerprint(common),
            )),
            common.rainAlertGeneration,
        ))

        assertEquals(RainAlertLevel.Watch, preferences.currentSettingsForWidget(208).rainAlertLevel)
        assertEquals(25, preferences.currentSettingsForWidget(208).rainAlertMinutesUntilRain)
    }

    @Test
    fun deletingOneWidgetPrunesOnlyItsSharedCacheAndPendingRequestReferences() = withPreferences { preferences ->
        val first = preferences.setWidgetPersonalizationEnabled(104, true) as WidgetConfigMutationResult.Saved
        val second = preferences.setWidgetPersonalizationEnabled(105, true) as WidgetConfigMutationResult.Saved
        val keyA = rainRequestKey(35.0, 139.0)
        val keyB = rainRequestKey(43.0, 141.0)
        val generation = preferences.currentSettings().rainAlertGeneration
        assertTrue(preferences.saveSharedRainCache(
            listOf(
                SharedRainRecord(keyA, RainAlertLevel.Soon.name, 10, System.currentTimeMillis() + 600_000L, 1.0, false, System.currentTimeMillis()),
                SharedRainRecord(keyB, RainAlertLevel.Watch.name, 40, System.currentTimeMillis() + 2_400_000L, 0.7, false, System.currentTimeMillis()),
            ),
            listOf(
                SharedRainBinding(104, first.record.incarnation, first.record.revision, keyA),
                SharedRainBinding(105, second.record.incarnation, second.record.revision, keyB),
            ), generation,
        ))
        preferences.enqueueManualRefreshRequest(104, first.record.incarnation, first.record.revision, listOf(NewsCategory.Top.name), false, false)
        preferences.enqueueManualRefreshRequest(105, second.record.incarnation, second.record.revision, listOf(NewsCategory.World.name), false, false)
        preferences.pruneWidgetInstanceConfigs(intArrayOf(105))
        val cache = preferences.currentSharedRainCache().envelope
        assertEquals(listOf(keyB), cache.records.map { it.requestKey })
        assertEquals(listOf(105), cache.bindings.mapNotNull { it.appWidgetId })
        val pending = preferences.currentManualRefreshRequests()
        assertEquals(listOf(105), pending.envelope.requests.mapNotNull { it.appWidgetId })
    }

    @Test
    fun rainRefreshMarkerReplacementIsGenerationOwnedAndOldSaveCannotClearNewOwner() = withPreferences { preferences ->
        val key = rainRequestKey(35.0, 139.0)
        preferences.updateRainAlertEnabled(true)
        val oldGeneration = preferences.currentSettings().rainAlertGeneration
        val old = SharedRainRecord(key, RainAlertLevel.None.name, refreshing = true, refreshGeneration = oldGeneration)
        val oldBinding = SharedRainBinding(null, null, preferences.effectiveCommonBindingRevision(preferences.currentSettings()), key,
            refreshing = true, refreshGeneration = oldGeneration)
        assertTrue(preferences.saveSharedRainCache(listOf(old), listOf(oldBinding), oldGeneration))
        preferences.updateRainAlertEnabled(false)
        val newGeneration = preferences.currentSettings().rainAlertGeneration
        assertEquals(oldGeneration + 1L, newGeneration)
        val cleared = preferences.currentSharedRainCache().envelope
        assertTrue(cleared.records.none { it.refreshing })
        assertTrue(cleared.bindings.none { it.refreshing })

        assertFalse(preferences.saveSharedRainCache(
            listOf(old.copy(refreshing = true, refreshGeneration = oldGeneration)),
            listOf(oldBinding.copy(refreshing = true, refreshGeneration = oldGeneration)), oldGeneration,
        ))
        assertFalse(preferences.clearSharedRainRefreshing(oldGeneration))
        val current = preferences.currentSharedRainCache().envelope
        assertTrue(current.records.none { it.refreshing })
    }

    @Test
    fun newsRefreshGenerationDoesNotInvalidateRainWorkerOwnership() = withPreferences { preferences ->
        preferences.updateRainAlertEnabled(true)
        val settings = preferences.currentSettings()
        val key = rainRequestKey(35.0, 139.0)
        val binding = SharedRainBinding(null, null, preferences.effectiveCommonRainRevision(settings), key,
            effectiveSettingsFingerprint = preferences.effectiveRainSettingsFingerprint(settings))
        assertTrue(preferences.saveSharedRainCache(
            listOf(SharedRainRecord(key, RainAlertLevel.None.name, refreshing = true, refreshGeneration = settings.rainAlertGeneration)),
            listOf(binding.copy(refreshing = true, refreshGeneration = settings.rainAlertGeneration)), settings.rainAlertGeneration,
        ))
        preferences.updateRefreshQueued(true)
        val newsGeneration = preferences.updateRefreshQueued(true)
        assertTrue(newsGeneration != settings.rainAlertGeneration)
        assertTrue(preferences.currentSharedRainCache().envelope.records.single().refreshing)
        assertTrue(preferences.saveSharedRainCache(
            listOf(SharedRainRecord(key, RainAlertLevel.Soon.name, updatedAtMillis = System.currentTimeMillis())),
            listOf(binding), settings.rainAlertGeneration,
        ))
        assertEquals(RainAlertLevel.Soon.name, preferences.currentSharedRainCache().envelope.records.single().level)
    }

    @Test
    fun rainWorkerProductionPipelineClassifiesFreshDueDeferredAndPersistsSuccessfulResults() = withPreferences { preferences ->
        val generation = preferences.currentSettings().rainAlertGeneration
        val oldAt = 1_000L
        val now = 20 * 60_000L
        val coordinates = (0..8).map { idx -> (35.0 + idx) to 139.0 }
        val demands = coordinates.mapIndexed { idx, (lat, lon) ->
            RainFetchDemand("owner-$idx", rainRequestKey(lat, lon), lat, lon,
                if (idx == 8) now - 1_000L else oldAt)
        }
        val keys = demands.map { it.requestKey }
        val existing = demands.map { demand ->
            if (demand.requestKey == keys.last()) SharedRainRecord(demand.requestKey, RainAlertLevel.Watch.name, updatedAtMillis = now - 1_000L)
            else SharedRainRecord(demand.requestKey, RainAlertLevel.None.name, updatedAtMillis = now - 1_000L)
        }
        val commonSettings = preferences.currentSettings()
        val bindings = demands.mapIndexed { idx, demand ->
            val id = 200 + idx
            val record = (preferences.setWidgetPersonalizationEnabled(id, true) as WidgetConfigMutationResult.Saved).record
            SharedRainBinding(id, record.incarnation, record.revision, demand.requestKey,
                effectiveSettingsFingerprint = preferences.effectiveRainSettingsFingerprint(commonSettings, true, record.toUserWidgetConfig()))
        }
        var calls = 0
        val executed = com.tksapec.ywidget.work.executeRainRefresh(
            preferences, demands, bindings, existing, generation, now,
            fetch = { _, _ ->
                calls++
                RainAlertState(RainAlertLevel.Imminent, 5, now + 300_000, 1.0, false, now)
            },
            isTransientFailure = { false },
            safeErrorMessage = { "雨予報取得失敗" },
        )
        assertTrue(executed.saved)
        assertEquals(8, calls)
        assertEquals(8, executed.fetchedKeys.size)
        assertEquals(setOf(keys.last()), executed.freshKeys)
        assertEquals(0, executed.deferredKeys.size)
        val cache = preferences.currentSharedRainCache().envelope
        assertEquals(9, cache.records.size)
        assertTrue(cache.records.all { !it.refreshing })
        assertTrue(cache.records.filter { it.requestKey != keys.last() }.all { it.level == RainAlertLevel.Imminent.name })
    }

    @Test
    fun rainWorkerProductionPipelineDefersOverCapWithoutMarkingFailures() = withPreferences { preferences ->
        val generation = preferences.currentSettings().rainAlertGeneration
        val now = 20 * 60_000L
        val demands = (0..9).map { idx ->
            val lat = 10.0 + idx
            RainFetchDemand("o$idx", rainRequestKey(lat, 20.0), lat, 20.0, 0L)
        }
        val existing = demands.map { demand -> SharedRainRecord(demand.requestKey, RainAlertLevel.Watch.name, updatedAtMillis = now - 20 * 60_000L) }
        val common = preferences.currentSettings()
        val bindings = demands.mapIndexed { idx, demand ->
            val id = 300 + idx
            val record = (preferences.setWidgetPersonalizationEnabled(id, true) as WidgetConfigMutationResult.Saved).record
            SharedRainBinding(id, record.incarnation, record.revision, demand.requestKey,
                effectiveSettingsFingerprint = preferences.effectiveRainSettingsFingerprint(common, true, record.toUserWidgetConfig()))
        }
        assertTrue(preferences.saveSharedRainCache(existing, bindings, generation))
        var calls = 0
        val result = com.tksapec.ywidget.work.executeRainRefresh(
            preferences, demands, bindings, existing, generation, now,
            fetch = { _, _ -> calls++; RainAlertState(RainAlertLevel.None, updatedAtMillis = now) },
            isTransientFailure = { false }, safeErrorMessage = { "雨予報取得失敗" },
        )
        assertTrue(result.saved)
        assertEquals(8, calls)
        assertEquals(2, result.deferredKeys.size)
        assertTrue(result.freshKeys.isEmpty())
        val cache = preferences.currentSharedRainCache().envelope
        assertTrue(cache.bindings.none { it.unresolvedError != null })
        assertTrue(cache.bindings.none { it.refreshing })
        assertTrue(result.deferredKeys.all { key -> cache.records.first { it.requestKey == key }.level == RainAlertLevel.Watch.name })
        assertNull(encodeSharedRainCache(SharedRainCacheEnvelope(bindings = listOf(
            SharedRainBinding(null, null, 0L, null, unresolvedError = "今回の地域取得上限に達しました。次回の更新で再試行します。"),
        ))))
    }

    @Test
    fun rainWorkerCancellationClearsOnlyItsOwnedRefreshMarkers() = withPreferences { preferences ->
        preferences.updateRainAlertEnabled(true)
        val settings = preferences.currentSettings()
        val now = System.currentTimeMillis()
        val key = rainRequestKey(35.0, 139.0)
        val binding = SharedRainBinding(null, null, preferences.effectiveCommonRainRevision(settings), key,
            effectiveSettingsFingerprint = preferences.effectiveRainSettingsFingerprint(settings))
        var cancelled = false
        try {
            com.tksapec.ywidget.work.executeRainRefresh(
                preferences,
                listOf(RainFetchDemand("common|${binding.configRevision}", key, 35.0, 139.0, 0L, force = true)),
                listOf(binding), emptyList(), settings.rainAlertGeneration, now,
                fetch = { _, _ -> throw kotlinx.coroutines.CancellationException("stopped") },
                isTransientFailure = { false }, safeErrorMessage = { "雨予報通信エラー" },
            )
        } catch (_: kotlinx.coroutines.CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        val cache = preferences.currentSharedRainCache().envelope
        assertTrue(cache.records.none { it.refreshing })
        assertTrue(cache.bindings.none { it.refreshing })
    }

    @Test
    fun unsupportedRainCacheSchemaCannotBeReportedAsSuccessfulRefresh() = withDataStore { preferences, dataStore ->
        preferences.updateRainAlertEnabled(true)
        dataStore.edit { it[stringPreferencesKey("shared_rain_cache")] = "{\"schemaVersion\":99,\"records\":[],\"bindings\":[]}" }
        val settings = preferences.currentSettings()
        val now = System.currentTimeMillis()
        val key = rainRequestKey(36.0, 140.0)
        val result = com.tksapec.ywidget.work.executeRainRefresh(
            preferences,
            listOf(RainFetchDemand("common|${preferences.effectiveCommonRainRevision(settings)}", key, 36.0, 140.0, 0L, force = true)),
            listOf(SharedRainBinding(null, null, preferences.effectiveCommonRainRevision(settings), key)),
            emptyList(), settings.rainAlertGeneration, now,
            fetch = { _, _ -> RainAlertState(RainAlertLevel.Soon, 20, now + 20 * 60_000L, 0.7, false, now) },
            isTransientFailure = { false }, safeErrorMessage = { "雨予報取得失敗" },
        )
        assertFalse(result.saved)
        assertEquals(emptyList<SharedRainRecord>(), preferences.currentSharedRainCache().envelope.records)
    }

    @Test
    fun rainWorkerProductionPipelinePersistsDisplaysRetriesAndClearsRetryAfterSuccess() = withPreferences { preferences ->
        preferences.updateRainAlertEnabled(true)
        val now = System.currentTimeMillis()
        val settings = preferences.currentSettings()
        val key = rainRequestKey(35.6812, 139.7671)
        val demand = RainFetchDemand("common-owner", key, 35.6812, 139.7671, 0L, force = true)
        val binding = SharedRainBinding(null, null, preferences.effectiveCommonBindingRevision(settings), key)
        val transient = com.tksapec.ywidget.work.executeRainRefresh(
            preferences, listOf(demand), listOf(binding), emptyList(), settings.rainAlertGeneration, now,
            fetch = { _, _ -> throw java.io.IOException("offline") },
            isTransientFailure = { it is java.io.IOException },
            safeErrorMessage = { "雨予報通信エラー" },
        )
        assertTrue(transient.saved)
        assertTrue(transient.transientFailure)
        val retryView = preferences.currentSettingsForWidget(500)
        assertTrue(retryView.rainAlertRetryPending)
        assertEquals("雨予報通信エラー", retryView.lastRainAlertError)

        val retryDemand = demand.copy(lastFetchedAtMillis = 0L)
        val recovered = com.tksapec.ywidget.work.executeRainRefresh(
            preferences, listOf(retryDemand), listOf(binding), preferences.currentSharedRainCache().envelope.records,
            settings.rainAlertGeneration, now + 1L,
            fetch = { _, _ -> RainAlertState(RainAlertLevel.Soon, 25, now + 25 * 60_000L, 0.8, false, now + 1L) },
            isTransientFailure = { it is java.io.IOException },
            safeErrorMessage = { "雨予報通信エラー" },
        )
        assertTrue(recovered.saved)
        val visible = preferences.currentSettingsForWidget(500)
        assertEquals(RainAlertLevel.Soon, visible.rainAlertLevel)
        assertFalse(visible.rainAlertRefreshing)
        assertFalse(visible.rainAlertRetryPending)
        assertNull(visible.lastRainAlertError)
    }

    @Test
    fun rainWorkerProductionPipelinePersistsAndProjectsCenterTimelineForDetailsView() = withPreferences { preferences ->
        preferences.updateFixedLocationSettings("Rain region")
        preferences.updateRainAlertEnabled(true)
        val created = preferences.setWidgetPersonalizationEnabled(914, true) as WidgetConfigMutationResult.Saved
        val settings = preferences.currentSettingsForWidget(914)
        val key = rainRequestKey(35.0, 139.0)
        val token = com.tksapec.ywidget.work.rainOwnerScopeToken(
            914, created.record.incarnation, preferences.effectiveRainBindingRevision(settings),
        )
        val now = System.currentTimeMillis()
        val timeline = listOf(
            RainTimelineEntry("center", "Observation", now - 60_000L, 0.0),
            RainTimelineEntry("center", "Forecast", now + 300_000L, 0.8),
            RainTimelineEntry("center", "Forecast", now + 600_000L, 0.0),
        )
        val result = com.tksapec.ywidget.work.executeRainRefresh(
            preferences,
            listOf(RainFetchDemand(token, key, 35.0, 139.0, 0L, force = true)),
            listOf(SharedRainBinding(
                null, null, preferences.effectiveCommonRainRevision(preferences.currentSettings()), key,
                effectiveSettingsFingerprint = preferences.effectiveRainSettingsFingerprint(preferences.currentSettings()),
            )),
            emptyList(), preferences.currentSettings().rainAlertGeneration, now,
            fetch = { _, _ -> RainAlertState(
                RainAlertLevel.Imminent, 5, now + 300_000L, 0.8, false, now,
                timeline = timeline, predictedStartAtMillis = now + 300_000L, predictedEndAtMillis = now + 600_000L,
            ) },
            isTransientFailure = { false }, safeErrorMessage = { "雨予報取得失敗" },
        )
        assertTrue(result.saved)
        val visible = preferences.currentSettingsForWidget(914)
        assertEquals(timeline, visible.rainTimeline)
        assertEquals(now + 300_000L, visible.rainPredictedStartAtMillis)
        assertEquals(now + 600_000L, visible.rainPredictedEndAtMillis)
        assertEquals(RainAlertLevel.Imminent, visible.rainAlertLevel)
    }

    @Test
    fun manualRainRetryRefetchesOnlyKeysWithPersistedTransientFailure() = withPreferences { preferences ->
        preferences.updateRainAlertEnabled(true)
        val settings = preferences.currentSettings()
        val now = System.currentTimeMillis()
        val demandA = RainFetchDemand("a", rainRequestKey(35.0, 139.0), 35.0, 139.0, 0L, force = true)
        val demandB = RainFetchDemand("b", rainRequestKey(43.0, 141.0), 43.0, 141.0, 0L, force = true)
        val demandC = RainFetchDemand("c", rainRequestKey(36.0, 140.0), 36.0, 140.0, 0L, force = true)
        com.tksapec.ywidget.work.executeRainRefresh(
            preferences, listOf(demandA, demandB, demandC), emptyList(), emptyList(), settings.rainAlertGeneration, now,
            fetch = { lat, _ ->
                when (lat) {
                    35.0 -> throw java.io.IOException("offline")
                    36.0 -> throw IllegalArgumentException("invalid response")
                    else -> RainAlertState(RainAlertLevel.Watch, 40, now + 40 * 60_000L, 0.7, false, now)
                }
            },
            isTransientFailure = { it is java.io.IOException },
            safeErrorMessage = { "雨予報通信エラー" },
        )
        val stored = preferences.currentSharedRainCache().envelope.records.associateBy { it.requestKey }
        val retryA = demandA.copy(lastFetchedAtMillis = stored.getValue(demandA.requestKey).updatedAtMillis,
            force = com.tksapec.ywidget.work.manualRainDemandForce(true, 1, stored.getValue(demandA.requestKey)))
        val retryB = demandB.copy(lastFetchedAtMillis = stored.getValue(demandB.requestKey).updatedAtMillis,
            force = com.tksapec.ywidget.work.manualRainDemandForce(true, 1, stored.getValue(demandB.requestKey)))
        val retryC = demandC.copy(lastFetchedAtMillis = stored.getValue(demandC.requestKey).updatedAtMillis,
            force = com.tksapec.ywidget.work.manualRainDemandForce(true, 1, stored.getValue(demandC.requestKey)),
            suppressManualRetry = com.tksapec.ywidget.work.manualRainDemandSuppressRetry(true, 1, stored.getValue(demandC.requestKey)))
        assertTrue(retryA.force)
        assertFalse(retryB.force)
        assertFalse(retryC.force)
        assertTrue(retryC.suppressManualRetry)
        assertFalse(com.tksapec.ywidget.work.manualRainDemandForce(
            true, 1, stored.getValue(demandB.requestKey).copy(lastError = "固定失敗", retryPending = false),
        ))
        val fetched = mutableListOf<Double>()
        val retried = com.tksapec.ywidget.work.executeRainRefresh(
            preferences, listOf(retryA, retryB, retryC), emptyList(), stored.values.toList(), settings.rainAlertGeneration, now + 1L,
            fetch = { lat, _ ->
                fetched += lat
                RainAlertState(RainAlertLevel.None, updatedAtMillis = now + 1L)
            },
            isTransientFailure = { it is java.io.IOException },
            safeErrorMessage = { "雨予報通信エラー" },
        )
        assertTrue(retried.saved)
        assertEquals(listOf(35.0), fetched)
        assertEquals(setOf(demandA.requestKey), retried.fetchedKeys)
        assertEquals(setOf(demandB.requestKey, demandC.requestKey), retried.freshKeys)
        assertEquals(RainAlertLevel.Watch.name, preferences.currentSharedRainCache().envelope.records
            .first { it.requestKey == demandB.requestKey }.level)
    }

    @Test
    fun commonBindingRevisionFollowsLocationAndDoesNotProjectLegacyOrOldInflightResult() = withPreferences { preferences ->
        preferences.updateFixedLocationSettings("Sendai")
        val commonA = preferences.currentSettings()
        val keyA = weatherRequestKey(38.2682, 140.8694)
        val keyARain = rainRequestKey(38.2682, 140.8694)
        val gen = commonA.refreshGeneration
        val weatherRev = preferences.effectiveCommonWeatherRevision(commonA)
        assertTrue(preferences.saveSharedWeatherCache(
            listOf(SharedWeatherResultRecord(keyA, 2, 12.0, System.currentTimeMillis(), System.currentTimeMillis())),
            listOf(SharedWeatherBinding(null, null, weatherRev, keyA, "Sendai")), gen))
        val rainRevision = preferences.effectiveCommonBindingRevision(commonA)
        assertTrue(preferences.saveSharedRainCache(
            listOf(SharedRainRecord(keyARain, RainAlertLevel.Watch.name, 20, 30_000L, 1.0, false, 10_000L)),
            listOf(SharedRainBinding(null, null, rainRevision, keyARain)),
            commonA.rainAlertGeneration))
        assertEquals(2, preferences.currentSettingsForWidget(500).weatherCode)
        preferences.updateFixedLocationSettings("Sapporo")
        val commonB = preferences.currentSettings()
        assertNull(preferences.currentSettingsForWidget(500).weatherCode)
        assertEquals(RainAlertLevel.None, preferences.currentSettingsForWidget(500).rainAlertLevel)
        // A late A response can remain reusable in the shared result cache but cannot bind to current B.
        assertTrue(preferences.saveSharedWeatherCache(emptyList(), listOf(
            SharedWeatherBinding(null, null, weatherRev, keyA, "Sendai")),
            commonB.refreshGeneration))
        assertNull(preferences.currentSettingsForWidget(500).weatherCode)
        assertTrue(preferences.currentSharedWeatherCache().envelope.results.any { it.requestKey == keyA })
        assertTrue(preferences.currentSharedWeatherCache().envelope.bindings.none { it.appWidgetId == null })
        assertTrue(preferences.saveSharedRainCache(emptyList(), listOf(
            SharedRainBinding(null, null, rainRevision, keyARain)), commonB.rainAlertGeneration))
        assertTrue(preferences.currentSharedRainCache().envelope.bindings.none { it.appWidgetId == null })
    }

    @Test
    fun unresolvedSharedBindingsDoNotResurrectOrMixLegacyCommonWeatherAndRainValues() = withDataStore { preferences, dataStore ->
        preferences.updateFixedLocationSettings("Sapporo")
        preferences.updateRainAlertEnabled(true)
        val now = System.currentTimeMillis()
        preferences.saveWeather(61, 22.0, "旧地域", now)
        preferences.saveRainAlert(RainAlertState(RainAlertLevel.Watch, 30, now + 30 * 60_000L, 0.8, false, now))
        val common = preferences.currentSettings()
        val weatherBinding = SharedWeatherBinding(
            null, null, preferences.effectiveCommonWeatherRevision(common), null, null,
            effectiveSettingsFingerprint = preferences.effectiveWeatherSettingsFingerprint(common),
            unresolvedError = "固定地域解決失敗",
        )
        val rainBinding = SharedRainBinding(
            null, null, preferences.effectiveCommonRainRevision(common), null,
            effectiveSettingsFingerprint = preferences.effectiveRainSettingsFingerprint(common),
            unresolvedError = "雨予報取得失敗",
        )
        assertNotNull(encodeSharedWeatherCache(SharedWeatherCacheEnvelope(bindings = listOf(weatherBinding))))
        assertNotNull(encodeSharedRainCache(SharedRainCacheEnvelope(bindings = listOf(rainBinding))))
        dataStore.edit { store ->
            store[stringPreferencesKey("shared_weather_cache")] = encodeSharedWeatherCache(
                SharedWeatherCacheEnvelope(bindings = listOf(weatherBinding)),
            )!!
            store[stringPreferencesKey("shared_rain_cache")] = encodeSharedRainCache(
                SharedRainCacheEnvelope(bindings = listOf(rainBinding)),
            )!!
        }

        val projected = preferences.currentSettingsForWidget(700)
        assertNull(projected.weatherCode)
        assertNull(projected.temperatureCelsius)
        assertNull(projected.locationLabel)
        assertEquals(0L, projected.weatherUpdatedAtMillis)
        assertEquals(RainAlertLevel.None, projected.rainAlertLevel)
        assertNull(projected.rainAlertMinutesUntilRain)
        assertNull(projected.rainAlertRainAtMillis)
        assertNull(projected.rainAlertRainfallMmPerHour)
        assertEquals("雨予報取得失敗", projected.lastRainAlertError)
    }

    @Test
    fun savingIndividualNewsDoesNotDependOnEmptyLegacyProjection() = withPreferences { preferences ->
        preferences.updateSelectedCategories(setOf(NewsCategory.Top))
        val widget = preferences.setWidgetPersonalizationEnabled(501, true) as WidgetConfigMutationResult.Saved
        val saved = preferences.updateInstanceUserWidgetConfig(501, widget.record.incarnation, widget.record.revision,
            widget.record.toUserWidgetConfig().copy(selectedCategories = setOf(NewsCategory.Business))) as WidgetConfigMutationResult.Saved
        val generation = preferences.currentSettings().refreshGeneration
        val result = preferences.saveNewsCategoryResults(listOf(
            NewsCategoryFetchUpdate(NewsCategory.Top, null, 100_000L, true, true),
            NewsCategoryFetchUpdate(NewsCategory.Business, listOf(NewsItem("Business", "https://example.com/a", "A")), 100_000L, false, false),
        ), generation)
        assertTrue(result)
        assertTrue(preferences.currentNewsCategoryCache().envelope.records.any { it.categoryName == NewsCategory.Business.name && it.successAtMillis == 100_000L })
        assertEquals("Business", preferences.currentSettingsForWidget(501).news.first().title)
    }

    @Test
    fun manualQueueToSharedWeatherAndRainPersistenceProjectionSurvivesRetryAndRestart() = withPreferences { preferences ->
        val created = preferences.setWidgetPersonalizationEnabled(106, true) as WidgetConfigMutationResult.Saved
        val configured = preferences.updateInstanceUserWidgetConfig(
            106, created.record.incarnation, created.record.revision,
            created.record.toUserWidgetConfig().copy(
                weatherLocationModeOverride = WeatherLocationMode.Fixed,
                fixedLocationQueryOverride = "札幌市",
                rainAlertEnabledOverride = true,
                updateIntervalMinutesOverride = 30L,
            ),
        ) as WidgetConfigMutationResult.Saved
        val generation = preferences.enqueueManualRefreshRequest(
            106, configured.record.incarnation, configured.record.revision, emptyList(), weather = true, rainAlert = true,
        )!!
        val firstClaim = preferences.claimPendingManualRefreshRequests(generation, setOf(106)).single()
        assertTrue(preferences.markManualRainRequestsScheduled(setOf(firstClaim.requestId), generation))
        val now = System.currentTimeMillis()
        val weatherKey = weatherRequestKey(43.0, 141.0)
        var weatherCalls = 0
        val weather = SharedWeatherAcquisitionCoordinator().fetchDue(listOf(
            WeatherFetchDemand("widget:106", weatherKey, 43.0, 141.0, 30L, 0L, firstClaim.weather),
        ), now) { _, _ ->
            weatherCalls++
            com.tksapec.ywidget.network.CurrentWeather(61, 19.0, now)
        }.single().value!!
        assertEquals(1, weatherCalls)
        val rainKey = rainRequestKey(43.0, 141.0)
        var rainCalls = 0
        val rainSettings = preferences.currentSettingsForWidget(106)
        val rainScope = com.tksapec.ywidget.work.rainOwnerScopeToken(
            106, configured.record.incarnation, preferences.effectiveRainBindingRevision(rainSettings),
        )
        val rainExecution = com.tksapec.ywidget.work.executeRainRefresh(
            preferences,
            listOf(RainFetchDemand(rainScope, rainKey, 43.0, 141.0, 0L, force = firstClaim.rainAlert)),
            listOf(SharedRainBinding(106, configured.record.incarnation, configured.record.revision, rainKey,
                effectiveSettingsFingerprint = preferences.effectiveRainSettingsFingerprint(rainSettings))),
            emptyList(), preferences.currentSettings().rainAlertGeneration, now,
            fetch = { _, _ ->
            rainCalls++
            RainAlertState(RainAlertLevel.Imminent, 10, now + 10 * 60_000L, 2.4, false, now)
            },
            isTransientFailure = { false },
            safeErrorMessage = { "雨予報取得失敗" },
        )
        assertEquals(1, rainCalls)
        assertTrue(rainExecution.saved)
        assertEquals(setOf(rainScope), rainExecution.terminalOwnerTokens)
        assertTrue(preferences.saveSharedWeatherCache(
            listOf(SharedWeatherResultRecord(weatherKey, weather.code, weather.temperatureCelsius, weather.validAtMillis, now)),
            listOf(SharedWeatherBinding(106, configured.record.incarnation, configured.record.revision, weatherKey, "札幌市")),
            generation,
        ))
        val projected = preferences.currentSettingsForWidget(106)
        assertEquals(61, projected.weatherCode)
        assertEquals(19.0, projected.temperatureCelsius!!, 0.0)
        assertEquals(RainAlertLevel.Imminent, projected.rainAlertLevel)
        assertEquals(RainAlertLevel.None, preferences.currentSettings().rainAlertLevel)

        assertTrue(preferences.completeManualRefreshProgress(
            setOf(firstClaim.requestId), generation, completedWeatherRequestIds = setOf(firstClaim.requestId),
        ))
        assertEquals(setOf(firstClaim.requestId), com.tksapec.ywidget.work.terminalManualRainRequestIds(
            listOf(firstClaim), rainExecution.terminalOwnerTokens,
        ))
        assertTrue(preferences.completeManualRainRequests(setOf(firstClaim.requestId)))
        assertFalse(preferences.hasPendingManualRefreshRequests())
    }

    @Test
    fun productionWeatherPipelinePersistsManualRetryProjectsResultAndTerminatesRequest() = withPreferences { preferences ->
        preferences.updateFixedLocationSettings("Sapporo")
        val created = preferences.setWidgetPersonalizationEnabled(209, true) as WidgetConfigMutationResult.Saved
        val configured = preferences.updateInstanceUserWidgetConfig(
            209, created.record.incarnation, created.record.revision,
            created.record.toUserWidgetConfig().copy(
                weatherLocationModeOverride = WeatherLocationMode.Fixed,
                fixedLocationQueryOverride = "Sapporo",
            ),
        ) as WidgetConfigMutationResult.Saved
        val generation = preferences.enqueueManualRefreshRequest(
            209, configured.record.incarnation, configured.record.revision, emptyList(), weather = true, rainAlert = false,
        )!!
        var request = preferences.claimPendingManualRefreshRequests(generation, setOf(209)).single()
        val now = 200_000L
        var fetchCalls = 0
        suspend fun execute(attempt: Int) = com.tksapec.ywidget.work.executeWeatherRefresh(
            preferences = preferences,
            liveWidgetIds = setOf(209),
            targetWidgetId = -1,
            manualRequests = listOf(request),
            manualInvocation = true,
            dueOnly = false,
            expectedGeneration = generation,
            runAttemptCount = attempt,
            nowMillis = now + attempt,
            hasLocationPermission = { false },
            resolveTarget = { settings, _ -> com.tksapec.ywidget.work.WeatherTarget(43.0618, 141.3545, settings.fixedLocationQuery) },
            fetchWeather = { _, _ ->
                fetchCalls++
                if (fetchCalls == 1) throw java.io.IOException("offline")
                com.tksapec.ywidget.network.CurrentWeather(61, 19.0, now + 2L)
            },
            isTransientFailure = { it is java.io.IOException },
            fetchCompletedAtMillis = { System.currentTimeMillis() },
        )

        val failedAttempt = execute(0)
        assertTrue(failedAttempt.retry)
        assertTrue(failedAttempt.completedManualRequestIds.isEmpty())
        val failedView = preferences.currentSettingsForWidget(209)
        assertTrue(failedView.pendingWeatherRetry)
        assertTrue(failedView.lastWeatherError != null)
        assertFalse(failedView.weatherRefreshing)

        preferences.releaseManualRefreshRequests(setOf(request.requestId), generation)
        request = preferences.claimPendingManualRefreshRequests(generation, setOf(209)).single()
        val success = execute(1)
        assertEquals(2, fetchCalls)
        assertEquals(setOf(request.requestId), success.completedManualRequestIds)
        assertTrue(preferences.completeManualRefreshProgress(
            setOf(request.requestId), generation, completedWeatherRequestIds = success.completedManualRequestIds,
        ))
        assertTrue(preferences.settleManualRefreshRequests(setOf(request.requestId), generation))
        assertTrue(preferences.finishRefreshIfGeneration(
            generation, RefreshResult.Success, "更新完了", finishedAtMillis = now + 3L,
        ))
        val visible = preferences.currentSettingsForWidget(209)
        assertEquals(61, visible.weatherCode)
        assertEquals(19.0, visible.temperatureCelsius!!, 0.0)
        assertFalse(visible.pendingWeatherRetry)
        assertFalse(visible.weatherRefreshing)
        assertNull(visible.lastWeatherError)
        assertEquals(RefreshResult.Success, preferences.currentSettings().lastRefreshResult)
        assertFalse(preferences.hasPendingManualRefreshRequests())
    }

    @Test
    fun productionWeatherPipelineDefersSeventeenthManualRegionUntilContinuation() = withPreferences { preferences ->
        val created = (100..116).map { id ->
            val enabled = preferences.setWidgetPersonalizationEnabled(id, true) as WidgetConfigMutationResult.Saved
            preferences.updateInstanceUserWidgetConfig(
                id, enabled.record.incarnation, enabled.record.revision,
                enabled.record.toUserWidgetConfig().copy(
                    weatherLocationModeOverride = WeatherLocationMode.Fixed,
                    fixedLocationQueryOverride = "Region$id",
                ),
            ) as WidgetConfigMutationResult.Saved
        }
        created.forEach { record ->
            preferences.enqueueManualRefreshRequest(
                record.record.appWidgetId, record.record.incarnation, record.record.revision,
                emptyList(), weather = true, rainAlert = false,
            )!!
        }
        val generation = preferences.currentSettings().refreshGeneration
        var pending = preferences.claimPendingManualRefreshRequests(generation, (100..116).toSet())
        assertEquals(17, pending.size)
        val requestIds = pending.mapTo(mutableSetOf()) { it.requestId }
        var fetchCount = 0
        suspend fun execute(ids: Set<Int>, batch: List<com.tksapec.ywidget.data.ManualRefreshRequest>, now: Long) =
            com.tksapec.ywidget.work.executeWeatherRefresh(
                preferences = preferences,
                liveWidgetIds = ids,
                targetWidgetId = -1,
                manualRequests = batch,
                manualInvocation = true,
                dueOnly = false,
                expectedGeneration = generation,
                runAttemptCount = 0,
                nowMillis = now,
                hasLocationPermission = { false },
                resolveTarget = { settings, _ ->
                    val n = settings.fixedLocationQuery.removePrefix("Region").toInt()
                    com.tksapec.ywidget.work.WeatherTarget(20.0 + n * 0.01, 130.0 + n * 0.01, settings.fixedLocationQuery)
                },
                fetchWeather = { _, _ ->
                    fetchCount++
                    com.tksapec.ywidget.network.CurrentWeather(61, 15.0, now)
                },
                isTransientFailure = { false },
                fetchCompletedAtMillis = { System.currentTimeMillis() },
            )

        val first = execute((100..116).toSet(), pending, 300_000L)
        assertEquals(16, fetchCount)
        assertEquals(16, first.completedManualRequestIds.size)
        assertTrue(preferences.completeManualRefreshProgress(
            requestIds, generation, completedWeatherRequestIds = first.completedManualRequestIds,
        ))
        assertTrue(preferences.settleManualRefreshRequests(requestIds, generation))
        assertTrue(preferences.hasPendingManualRefreshRequests())
        pending = preferences.claimPendingManualRefreshRequests(generation, (100..116).toSet())
        assertEquals(1, pending.size)
        val deferredId = pending.single().appWidgetId!!
        assertNull(preferences.currentSettingsForWidget(deferredId).weatherCode)

        val second = execute(setOf(deferredId), pending, 300_001L)
        assertEquals(17, fetchCount)
        assertEquals(setOf(pending.single().requestId), second.completedManualRequestIds)
        assertTrue(preferences.completeManualRefreshProgress(
            setOf(pending.single().requestId), generation,
            completedWeatherRequestIds = second.completedManualRequestIds,
        ))
        assertTrue(preferences.settleManualRefreshRequests(setOf(pending.single().requestId), generation))
        assertEquals(61, preferences.currentSettingsForWidget(deferredId).weatherCode)
        assertFalse(preferences.hasPendingManualRefreshRequests())
    }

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

    @Test
    fun sharedNewsManagementBaselinesThenTracksReadSavedAndFilteredStories() = withPreferences { preferences ->
        val now = System.currentTimeMillis()
        val old = NewsItem("既存の記事", "https://news.test/old")
        assertTrue(preferences.saveNewsCategoryResults(listOf(NewsCategoryFetchUpdate(NewsCategory.Top, listOf(old), now, false, false)), 0L))
        assertTrue(preferences.updateNewsManagementOptions(0, null, 0L, true, false, "", ""))
        val initial = preferences.currentSettingsForWidget(0)
        assertTrue(initial.newsManagementEnabled)
        assertTrue(initial.newsNewUrls.isEmpty())
        assertTrue(initial.newsManagementRecords.single().isRead)

        val fresh = NewsItem("New headline", "https://news.test/new")
        val blocked = NewsItem("Blocked new headline", "https://news.test/blocked")
        assertTrue(preferences.saveNewsCategoryResults(listOf(NewsCategoryFetchUpdate(
            NewsCategory.Top, listOf(old, fresh, blocked), now + 1_000L, false, false,
        )), 0L))
        var projected = preferences.currentSettingsForWidget(0)
        assertEquals(setOf(fresh.url, blocked.url), projected.newsNewUrls)
        assertTrue(preferences.setManagedNewsState(fresh.url, readState = true, savedState = true))
        projected = preferences.currentSettingsForWidget(0)
        assertFalse(fresh.url in projected.newsNewUrls)
        assertTrue(projected.newsManagementRecords.single { it.url == fresh.url }.isSaved)
        assertTrue(preferences.updateNewsManagementOptions(0, null, 0L, true, false, "new", "blocked"))
        projected = preferences.currentSettingsForWidget(0)
        assertEquals(listOf(fresh.url), projected.news.map { it.url })
        assertFalse(projected.newsFilteredEmpty)
        assertEquals(3, projected.newsManagementRecords.size)
    }

    @Test
    fun unrelatedCategoryRefreshDoesNotExtendExpiredArticleHistory() = withDataStore { preferences, store ->
        val now = System.currentTimeMillis()
        val old = NewsItem("古い記事", "https://news.example/old-category")
        val fresh = NewsItem("更新カテゴリの記事", "https://news.example/current-category")
        assertTrue(preferences.saveNewsCategoryResults(listOf(
            NewsCategoryFetchUpdate(NewsCategory.Top, listOf(old), now, false, false),
        ), 0L))
        assertTrue(preferences.updateNewsManagementOptions(0, null, 0L, true, false, "", ""))
        val staleRecord = ManagedNewsArticle(
            old.url, old.title, now - NEWS_MANAGEMENT_TTL_MILLIS - 1L,
            now - NEWS_MANAGEMENT_TTL_MILLIS - 1L, isRead = true,
        )
        val rawState = encodeNewsManagement(
            NewsManagementEnvelope(initialized = true, records = listOf(staleRecord)),
            kotlinx.serialization.json.Json { encodeDefaults = true },
        )!!
        store.edit { it[stringPreferencesKey("news_management_json")] = rawState }

        assertTrue(preferences.saveNewsCategoryResults(listOf(
            NewsCategoryFetchUpdate(NewsCategory.World, listOf(fresh), now + 10_000L, false, false),
        ), 0L))
        assertTrue(preferences.currentSettings().newsManagementRecords.none { it.url == old.url })
        assertTrue(preferences.currentNewsCategoryCache().envelope.records.any { it.categoryName == NewsCategory.Top.name && it.items.any { item -> item.url == old.url } })
    }

    @Test
    fun unreadableManagementStoreDoesNotBlockRssCacheAndCanStillBeTurnedOff() = withDataStore { preferences, store ->
        assertTrue(preferences.updateNewsManagementOptions(0, null, 0L, true, false, "", ""))
        store.edit { it[stringPreferencesKey("news_management_json")] = "x".repeat(MAX_MANAGED_NEWS_BYTES + 1) }
        val article = NewsItem("保持する記事", "https://news.example/rss-survives")

        assertTrue(preferences.saveNewsCategoryResults(listOf(
            NewsCategoryFetchUpdate(NewsCategory.Top, listOf(article), System.currentTimeMillis(), false, false),
        ), 0L))
        assertTrue(preferences.currentNewsCategoryCache().envelope.records.any { record -> record.items.any { it.url == article.url } })
        assertFalse(preferences.currentSettingsForWidget(0).newsManagementStoreAvailable)
        assertTrue(preferences.updateNewsManagementOptions(0, null, 0L, false, false, "", ""))
        assertFalse(preferences.currentSettingsForWidget(0).newsManagementEnabled)
    }

    @Test
    fun individualNewsManagementOverrideIsIsolatedFromCommonScope() = withPreferences { preferences ->
        val old = NewsItem("既存の記事", "https://news.test/old")
        assertTrue(preferences.saveNewsCategoryResults(listOf(NewsCategoryFetchUpdate(NewsCategory.Top, listOf(old), 1_000L, false, false)), 0L))
        val created = preferences.setWidgetPersonalizationEnabled(988, true) as WidgetConfigMutationResult.Saved
        assertTrue(preferences.updateNewsManagementOptions(
            988, created.record.incarnation, created.record.revision, true, false, "", "",
        ))
        assertTrue(preferences.currentSettingsForWidget(988).newsManagementEnabled)
        assertFalse(preferences.currentSettingsForWidget(0).newsManagementEnabled)
        assertFalse(preferences.currentSettingsForWidget(988).news.isEmpty())
    }

    @Test
    fun commonNewsManagementDoesNotIngestWhenEveryLivePersonalWidgetOptsOut() = withPreferences { preferences ->
        val widgetId = 1890
        val created = preferences.setWidgetPersonalizationEnabled(widgetId, true) as WidgetConfigMutationResult.Saved
        val optedOut = preferences.updateInstanceUserWidgetConfig(
            widgetId,
            created.record.incarnation,
            created.record.revision,
            created.record.toUserWidgetConfig().copy(newsManagementEnabledOverride = false),
        ) as WidgetConfigMutationResult.Saved
        assertTrue(preferences.updateNewsManagementOptions(0, null, 0L, true, false, "", "", activeWidgetIds = setOf(widgetId)))
        val article = NewsItem("private personalized item", "https://news.example/private-personalized")
        val before = preferences.currentSettingsForWidget(0).newsManagementRecords.size
        assertTrue(preferences.saveNewsCategoryResults(
            listOf(NewsCategoryFetchUpdate(NewsCategory.Top, listOf(article), 5_000L, false, false)),
            0L,
            activeWidgetIds = setOf(widgetId),
        ))
        assertTrue(preferences.currentNewsCategoryCache().envelope.records.single { it.categoryName == NewsCategory.Top.name }
            .items.any { it.url == article.url })
        assertEquals(before, preferences.currentSettingsForWidget(0).newsManagementRecords.size)

        assertTrue(preferences.updateNewsManagementOptions(
            widgetId, optedOut.record.incarnation, optedOut.record.revision, true, false, "", "", activeWidgetIds = setOf(widgetId),
        ))
        val nextArticle = NewsItem("opted in item", "https://news.example/opted-in")
        assertTrue(preferences.saveNewsCategoryResults(
            listOf(NewsCategoryFetchUpdate(NewsCategory.Top, listOf(nextArticle), 6_000L, false, false)),
            0L,
            activeWidgetIds = setOf(widgetId),
        ))
        assertTrue(preferences.currentSettingsForWidget(0).newsManagementRecords.any { it.url == nextArticle.url })
    }

    @Test
    fun newsHistoryDoesNotIngestWhenNoLiveOptedInWidgetConsumesTheCache() = withPreferences { preferences ->
        val now = System.currentTimeMillis()
        assertTrue(preferences.updateNewsManagementOptions(0, null, 0L, false, false, "", ""))
        assertTrue(preferences.saveNewsCategoryResults(listOf(NewsCategoryFetchUpdate(
            NewsCategory.Top, listOf(NewsItem("baseline", "https://news.example/base")), now, false, false,
        )), 0L, activeWidgetIds = emptySet()))
        assertTrue(preferences.updateNewsManagementOptions(0, null, 0L, true, false, "", ""))
        var baselineCount = preferences.currentSettingsForWidget(0).newsManagementRecords.size
        assertTrue(preferences.saveNewsCategoryResults(listOf(NewsCategoryFetchUpdate(
            NewsCategory.Top, listOf(NewsItem("new without owner", "https://news.example/no-owner")), now + 1_000L, false, false,
        )), 0L, activeWidgetIds = emptySet()))
        assertEquals(baselineCount, preferences.currentSettingsForWidget(0).newsManagementRecords.size)

        val commonOwned = NewsItem("common owner", "https://news.example/common-owner")
        assertTrue("common history management must remain on", preferences.currentSettings().newsManagementEnabled)
        assertTrue(preferences.saveNewsCategoryResults(listOf(NewsCategoryFetchUpdate(
            NewsCategory.Top, listOf(commonOwned), now + 1_500L, false, false,
        )), 0L, activeWidgetIds = setOf(1880)))
        baselineCount++
        assertTrue("common owner did not ingest; records=${preferences.currentSettingsForWidget(0).newsManagementRecords}",
            preferences.currentSettingsForWidget(0).newsManagementRecords.any { it.url == commonOwned.url })

        assertTrue(preferences.updateNewsManagementOptions(0, null, 0L, false, false, "", ""))
        val widget = preferences.setWidgetPersonalizationEnabled(1881, true) as WidgetConfigMutationResult.Saved
        assertTrue(preferences.updateNewsManagementOptions(
            1881, widget.record.incarnation, widget.record.revision, true, false, "", "",
        ))
        assertTrue(preferences.saveNewsCategoryResults(listOf(NewsCategoryFetchUpdate(
            NewsCategory.Top, listOf(NewsItem("orphaned consumer", "https://news.example/orphan")), now + 2_000L, false, false,
        )), 0L, activeWidgetIds = setOf(1882)))
        assertEquals(baselineCount, preferences.currentSettingsForWidget(0).newsManagementRecords.size)
    }

    @Test
    fun forecastRechecksCurrentLocationPermissionImmediatelyBeforeRequest() = withPreferences { preferences ->
        val created = preferences.setWidgetPersonalizationEnabled(987, true) as WidgetConfigMutationResult.Saved
        val configured = preferences.updateInstanceUserWidgetConfig(
            987, created.record.incarnation, created.record.revision,
            created.record.toUserWidgetConfig().copy(weatherLocationModeOverride = WeatherLocationMode.Current,
                weatherForecastEnabledOverride = true),
        ) as WidgetConfigMutationResult.Saved
        assertTrue(preferences.currentSettingsForWidget(987).weatherForecastEnabled)
        val generation = preferences.currentSettings().refreshGeneration
        var permissionChecks = 0
        var currentCalls = 0
        var forecastCalls = 0
        var resolvedForecastEnabled: Boolean? = null
        val now = System.currentTimeMillis()
        com.tksapec.ywidget.work.executeWeatherRefresh(
            preferences, setOf(987), -1, emptyList(), manualInvocation = false, dueOnly = false,
            expectedGeneration = generation, runAttemptCount = 0, nowMillis = now,
            hasLocationPermission = { ++permissionChecks <= 2 },
            resolveTarget = { settings, _ ->
                resolvedForecastEnabled = settings.weatherForecastEnabled
                com.tksapec.ywidget.work.WeatherTarget(35.0, 139.0, "Current")
            },
            fetchWeather = { _, _ -> currentCalls++; com.tksapec.ywidget.network.CurrentWeather(1, 20.0, now) },
            isTransientFailure = { false }, fetchCompletedAtMillis = { now },
            fetchForecast = { _, _ -> forecastCalls++; WeatherForecastSnapshot(now, "Asia/Tokyo", emptyList(), emptyList()) },
        )
        assertEquals(1, currentCalls)
        assertEquals(0, forecastCalls)
        assertEquals(true, resolvedForecastEnabled)
        assertEquals(3, permissionChecks)
        val projected = preferences.currentSettingsForWidget(987)
        assertNotNull("forecast cache=${preferences.currentSharedWeatherCache().envelope}", projected.weatherForecastError)
        assertTrue(configured.record.revision > created.record.revision)
    }

    @Test
    fun manualForecastRetryDoesNotFetchAlreadySuccessfulCurrentWeatherAgain() = withPreferences { preferences ->
        preferences.updateFixedLocationSettings("A")
        preferences.saveFixedLocation("A", 35.0, 139.0, "A")
        preferences.updateWeatherForecastEnabled(true)
        val now = System.currentTimeMillis()
        val generation = preferences.enqueueManualRefreshRequest(
            null, null, now, emptyList(), weather = true, rainAlert = false,
        )!!
        val request = preferences.claimPendingManualRefreshRequests(generation, emptySet()).single()
        var currentCalls = 0
        var forecastCalls = 0
        suspend fun attempt(attempt: Int) = com.tksapec.ywidget.work.executeWeatherRefresh(
            preferences = preferences,
            liveWidgetIds = emptySet(),
            targetWidgetId = -1,
            manualRequests = listOf(request),
            manualInvocation = true,
            dueOnly = false,
            expectedGeneration = generation,
            runAttemptCount = attempt,
            nowMillis = now,
            hasLocationPermission = { false },
            resolveTarget = { _, _ -> com.tksapec.ywidget.work.WeatherTarget(35.0, 139.0, "A") },
            fetchWeather = { _, _ ->
                currentCalls++
                com.tksapec.ywidget.network.CurrentWeather(1, 20.0, now)
            },
            isTransientFailure = { true },
            fetchCompletedAtMillis = { now },
            fetchForecast = { _, _ ->
                forecastCalls++
                if (forecastCalls == 1) throw java.io.IOException("temporary forecast outage")
                WeatherForecastSnapshot(now, "Asia/Tokyo", emptyList(), emptyList())
            },
        )

        val first = attempt(0)
        assertTrue(first.retry)
        assertEquals(1, currentCalls)
        assertEquals(1, forecastCalls)
        val second = attempt(1)
        assertEquals(1, currentCalls)
        assertEquals(2, forecastCalls)
        assertFalse(second.retry)
        assertTrue(preferences.currentSharedWeatherCache().envelope.results.any { it.forecast != null })
    }

    @Test
    fun sharedCurrentWeatherUsesMinimumIntervalAcrossWidgetConsumersIndependentOfOrder() = withPreferences { preferences ->
        preferences.updateFixedLocationSettings("A")
        preferences.saveFixedLocation("A", 35.0, 139.0, "A")
        val first = preferences.setWidgetPersonalizationEnabled(985, true) as WidgetConfigMutationResult.Saved
        val second = preferences.setWidgetPersonalizationEnabled(986, true) as WidgetConfigMutationResult.Saved
        val short = preferences.updateInstanceUserWidgetConfig(985, first.record.incarnation, first.record.revision,
            first.record.toUserWidgetConfig().copy(updateIntervalMinutesOverride = 15L)) as WidgetConfigMutationResult.Saved
        val common = preferences.currentSettings()
        val requestKey = weatherRequestKey(35.0, 139.0)
        val now = System.currentTimeMillis()
        val generation = preferences.currentSettings().refreshGeneration
        assertTrue(preferences.saveSharedWeatherCache(listOf(
            SharedWeatherResultRecord(requestKey, 1, 10.0, now - 30 * 60_000L, now - 30 * 60_000L),
        ), listOf(SharedWeatherBinding(null, null, preferences.effectiveCommonWeatherRevision(common), requestKey,
            "A", preferences.effectiveWeatherSettingsFingerprint(common))), generation))
        var calls = 0
        com.tksapec.ywidget.work.executeWeatherRefresh(
            preferences, setOf(985, 986), -1, emptyList(), manualInvocation = false, dueOnly = true,
            expectedGeneration = generation, runAttemptCount = 0, nowMillis = now,
            hasLocationPermission = { false },
            resolveTarget = { _, _ -> com.tksapec.ywidget.work.WeatherTarget(35.0, 139.0, "A") },
            fetchWeather = { _, _ -> calls++; com.tksapec.ywidget.network.CurrentWeather(1, 11.0, now) },
            isTransientFailure = { false }, fetchCompletedAtMillis = { now },
        )
        assertEquals(1, calls)
        assertEquals(60L, preferences.currentSettingsForWidget(986).updateIntervalMinutes)
        assertEquals(15L, preferences.currentSettingsForWidget(985).updateIntervalMinutes)
        assertTrue(short.record.revision > first.record.revision)
        assertEquals(second.record.incarnation, preferences.currentSettingsForWidget(986).widgetInstanceIncarnation)
    }

    @Test
    fun terminalWeatherFailureRespectsLongEconomyOwnerIntervalOnFastOwnerTicks() = withPreferences { preferences ->
        preferences.updateEconomyMode(true)
        preferences.updateInterval(60L)
        preferences.updateFixedLocationSettings("A")
        preferences.saveFixedLocation("A", 35.0, 139.0, "A")
        val fastCreated = preferences.setWidgetPersonalizationEnabled(1901, true) as WidgetConfigMutationResult.Saved
        val fastConfigured = preferences.updateInstanceUserWidgetConfig(
            1901, fastCreated.record.incarnation, fastCreated.record.revision,
            fastCreated.record.toUserWidgetConfig().copy(updateIntervalMinutesOverride = 10L),
        ) as WidgetConfigMutationResult.Saved
        val longCreated = preferences.setWidgetPersonalizationEnabled(1902, true) as WidgetConfigMutationResult.Saved
        preferences.updateInstanceUserWidgetConfig(
            1902, longCreated.record.incarnation, longCreated.record.revision,
            longCreated.record.toUserWidgetConfig().copy(
                weatherLocationModeOverride = WeatherLocationMode.Fixed,
                fixedLocationQueryOverride = "B",
                updateIntervalMinutesOverride = null,
            ),
        ) as WidgetConfigMutationResult.Saved
        val longSettings = preferences.currentSettingsForWidget(1902)
        assertEquals(60L, longSettings.updateIntervalMinutes)
        assertTrue(longSettings.economyModeEnabled)

        val start = System.currentTimeMillis()
        suspend fun runAt(now: Long): Int {
            val generation = preferences.currentSettings().refreshGeneration
            var calls = 0
            com.tksapec.ywidget.work.executeWeatherRefresh(
                preferences,
                setOf(1901, 1902),
                -1,
                emptyList(),
                manualInvocation = false,
                dueOnly = true,
                expectedGeneration = generation,
                runAttemptCount = 0,
                nowMillis = now,
                hasLocationPermission = { false },
                resolveTarget = { settings, _ ->
                    if (settings.fixedLocationQuery == "B") com.tksapec.ywidget.work.WeatherTarget(36.0, 140.0, "B")
                    else com.tksapec.ywidget.work.WeatherTarget(35.0, 139.0, "A")
                },
                fetchWeather = { latitude, _ ->
                    calls++
                    if (latitude == 36.0) throw IllegalStateException("terminal fixture failure")
                    com.tksapec.ywidget.network.CurrentWeather(1, 10.0, now)
                },
                isTransientFailure = { false },
                fetchCompletedAtMillis = { now },
            )
            return calls
        }

        assertEquals(2, runAt(start)) // Initial fetch: A succeeds, B has a terminal failure.
        assertFalse(preferences.currentSettingsForWidget(1902).isWeatherRefreshDue(start + 20 * 60_000L))
        assertEquals(1, runAt(start + 20 * 60_000L)) // The 20-minute effective A interval drives this tick; B stays throttled.
        assertEquals(2, runAt(start + 120 * 60_000L)) // B retries at its 120-minute effective interval.
        assertEquals(start + 120 * 60_000L, preferences.currentSettingsForWidget(1902).weatherAttemptAtMillis)
        assertTrue(fastConfigured.record.revision > fastCreated.record.revision)
    }

    @Test
    fun pruneRetainsForecastOnlyCacheRecordAndCacheWriteRejectsDroppedIncomingRows() = withPreferences { preferences ->
        val created = preferences.setWidgetPersonalizationEnabled(989, true) as WidgetConfigMutationResult.Saved
        val configured = preferences.updateInstanceUserWidgetConfig(
            989, created.record.incarnation, created.record.revision,
            created.record.toUserWidgetConfig().copy(weatherLocationModeOverride = WeatherLocationMode.Fixed,
                fixedLocationQueryOverride = "A", weatherForecastEnabledOverride = true),
        ) as WidgetConfigMutationResult.Saved
        val settings = preferences.currentSettingsForWidget(989)
        val currentKey = weatherRequestKey(35.0, 139.0)
        val forecastKey = weatherForecastRequestKey(35.0, 139.0)
        val now = System.currentTimeMillis()
        val snapshot = WeatherForecastSnapshot(now, "Asia/Tokyo", listOf(ForecastHour(now + 60_000L, 12.0, 1, 20)),
            listOf(ForecastDay(now, 5.0, 18.0, 1)))
        assertTrue(preferences.saveSharedWeatherCache(listOf(
            SharedWeatherResultRecord(currentKey, 1, 12.0, now, now),
            SharedWeatherResultRecord(forecastKey, fetchedAtMillis = now, forecast = snapshot),
        ), listOf(SharedWeatherBinding(989, configured.record.incarnation, configured.record.revision, currentKey,
            "A", preferences.effectiveWeatherSettingsFingerprint(settings), forecastRequestKey = forecastKey)), settings.refreshGeneration))
        preferences.pruneWidgetInstanceConfigs(intArrayOf(989))
        assertTrue(preferences.currentSharedWeatherCache().envelope.results.any { it.requestKey == forecastKey })

        val overflow = (0..MAX_SHARED_WEATHER_RESULTS).map { index ->
            SharedWeatherResultRecord("%064x".format(index + 1), code = 1, temperatureCelsius = 10.0, validAtMillis = now, fetchedAtMillis = now)
        }
        assertFalse(preferences.saveSharedWeatherCache(overflow, emptyList(), settings.refreshGeneration))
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
