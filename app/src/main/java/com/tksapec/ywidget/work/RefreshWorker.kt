package com.tksapec.ywidget.work

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.tksapec.ywidget.data.CURRENT_LOCATION_UNAVAILABLE_MESSAGE
import com.tksapec.ywidget.data.LOCATION_PERMISSION_DENIED_MESSAGE
import com.tksapec.ywidget.data.NewsItem
import com.tksapec.ywidget.data.NewsCategory
import com.tksapec.ywidget.data.PARTIAL_NEWS_ERROR_MESSAGE
import com.tksapec.ywidget.data.REFRESH_GENERATION_INPUT_KEY
import com.tksapec.ywidget.data.RefreshResult
import com.tksapec.ywidget.data.WeatherLocationMode
import com.tksapec.ywidget.data.WidgetPreferences
import com.tksapec.ywidget.data.WidgetSettings
import com.tksapec.ywidget.work.RainAlertWorker
import com.tksapec.ywidget.data.NewsCategoryFetchUpdate
import com.tksapec.ywidget.data.SharedWeatherBinding
import com.tksapec.ywidget.data.SharedWeatherResultRecord
import com.tksapec.ywidget.data.WeatherFetchDemand
import com.tksapec.ywidget.data.SharedWeatherAcquisitionCoordinator
import com.tksapec.ywidget.data.projectSharedWeather
import com.tksapec.ywidget.data.weatherForecastRequestKey
import com.tksapec.ywidget.data.settingsUseCommonWeatherCache
import com.tksapec.ywidget.data.weatherRequestKey
import com.tksapec.ywidget.data.planSharedNewsCategories
import com.tksapec.ywidget.widget.YWidgetReceiver
import com.tksapec.ywidget.data.classifyNewsRefresh
import com.tksapec.ywidget.data.freshLocationTimestampOrNull
import com.tksapec.ywidget.data.hasFreshCachedCurrentLocation
import com.tksapec.ywidget.data.hasInterruptedRefreshAttempt
import com.tksapec.ywidget.data.hasStaleRefreshState
import com.tksapec.ywidget.data.isRefreshDue
import com.tksapec.ywidget.data.isWeatherRefreshDue
import com.tksapec.ywidget.data.isOrphanedQueuedRefresh
import com.tksapec.ywidget.data.needsRefreshStateCleanupAfterFinish
import com.tksapec.ywidget.data.planRefreshRequests
import com.tksapec.ywidget.data.refreshDiagnosticSummary
import com.tksapec.ywidget.data.resolveWorkerRefreshGeneration
import com.tksapec.ywidget.data.refreshResultMessage
import com.tksapec.ywidget.data.shouldRetryTransientFailure
import com.tksapec.ywidget.data.summarizeNewsFetchResults
import com.tksapec.ywidget.data.transientNewsRetryCategories
import com.tksapec.ywidget.data.unresolvedNewsCategoriesAfterAttempt
import com.tksapec.ywidget.data.userFacingWeatherErrorMessage
import com.tksapec.ywidget.network.RssClient
import com.tksapec.ywidget.network.isTransientNetworkFailure
import com.tksapec.ywidget.network.WeatherClient
import com.tksapec.ywidget.widget.redrawAllWidgetsAfterRefreshFinished
import com.tksapec.ywidget.widget.safeUpdateAll
import java.io.IOException
import java.util.Locale
import java.text.Normalizer
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class RefreshWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val preferences = WidgetPreferences(applicationContext)
        val initialSettings = preferences.currentSettings()
        val currentGeneration = initialSettings.refreshGeneration
        val rawInputGeneration = inputData.getLong(REFRESH_GENERATION_INPUT_KEY, INVALID_GENERATION)
        val expectedGeneration = resolveWorkerRefreshGeneration(
            inputGeneration = rawInputGeneration.takeUnless { it == INVALID_GENERATION },
            currentGeneration = currentGeneration,
        ) ?: return Result.success()
        val refreshDueOnly = inputData.getBoolean(REFRESH_DUE_ONLY_INPUT_KEY, false)
        val targetWidgetId = inputData.getInt(TARGET_WIDGET_ID_INPUT_KEY, INVALID_WIDGET_ID)
        val liveIds = AppWidgetManager.getInstance(applicationContext)
            .getAppWidgetIds(ComponentName(applicationContext, YWidgetReceiver::class.java)).toSet()
        val allProfiles = applicationContext.widgetNewsProfiles()
        if (allProfiles.isEmpty()) {
            preferences.discardManualRefreshRequestsIfNoWidgets(expectedGeneration)
            preferences.clearRefreshQueuedIfGeneration(expectedGeneration)
            return Result.success()
        }
        val manualRequests = preferences.claimPendingManualRefreshRequests(expectedGeneration, liveIds)
        val manualRequestIds = manualRequests.mapTo(mutableSetOf()) { it.requestId }
        val scheduledRainRequestIds = mutableSetOf<String>()
        var manualProgressed = false
        val manualInvocation = inputData.getBoolean(MANUAL_REQUEST_INPUT_KEY, false)
        if (manualInvocation && manualRequests.isEmpty()) {
            preferences.clearRefreshQueuedIfGeneration(expectedGeneration)
            return Result.success()
        }
        val manualRainRequests = manualRequests.filter { it.rainAlert && !it.rainAlertScheduled }
        if (manualRainRequests.isNotEmpty()) {
            try {
                val enqueued = RainAlertWorker.enqueueManualRequests(applicationContext, manualRainRequests)
                if (!enqueued) throw IllegalStateException("手動雨予報要求を予約できませんでした")
                check(preferences.markManualRainRequestsScheduled(
                    manualRainRequests.mapTo(mutableSetOf()) { it.requestId }, expectedGeneration,
                )) { "手動雨予報要求の状態を保存できません" }
                scheduledRainRequestIds += manualRainRequests.map { it.requestId }
                manualProgressed = true
            } catch (error: CancellationException) {
                preferences.releaseManualRefreshRequests(manualRequestIds, expectedGeneration)
                throw error
            } catch (error: Exception) {
                preferences.releaseManualRefreshRequests(manualRequestIds, expectedGeneration)
                return if (shouldRetryTransientFailure(true, runAttemptCount)) Result.retry() else Result.failure()
            }
        }
        val baseRequestPlan = planRefreshRequests(
            initialSettings,
            System.currentTimeMillis(),
            dueOnly = refreshDueOnly,
            retryAttempt = runAttemptCount > 0,
        ).let { plan -> if (manualInvocation) plan.copy(news = false, weather = false, newsCategories = emptySet()) else plan }
        val profiles = allProfiles.let { all -> if (targetWidgetId > 0) all.filter { it.appWidgetId == targetWidgetId } else all }
        val categoryCache = preferences.currentNewsCategoryCache()
        val plannedCategories = if (manualInvocation) emptySet() else planSharedNewsCategories(
            profiles = profiles,
            cache = categoryCache.envelope,
            legacyRetryCategories = initialSettings.pendingNewsRetryCategories,
            nowMillis = System.currentTimeMillis(),
            intervalMinutes = initialSettings.updateIntervalMinutes,
            dueOnly = refreshDueOnly,
            retryAttempt = runAttemptCount > 0,
            interruptedLegacyRefresh = initialSettings.newsRefreshing,
        )
        val forcedCategories = manualRequests.flatMap { request -> request.categoryNames }
            .mapNotNullTo(mutableSetOf(), NewsCategory::fromName)
        val sharedCategories = plannedCategories + forcedCategories
        val scopedWeatherDue = refreshDueOnly && liveIds.any { id ->
            preferences.currentSettingsForWidget(id).isWeatherRefreshDue(System.currentTimeMillis(), scheduledTick = false)
        }
        val requestPlan = baseRequestPlan.copy(
            news = sharedCategories.isNotEmpty() || manualRequests.any { it.categoryNames.isNotEmpty() },
            newsCategories = sharedCategories,
            weather = (!refreshDueOnly && baseRequestPlan.weather) ||
                manualRequests.any { it.weather } || scopedWeatherDue,
        )
        if (!requestPlan.hasRequests) {
            preferences.acknowledgeManualRefreshRequests(manualRequestIds - scheduledRainRequestIds, expectedGeneration)
            preferences.settleManualRefreshRequests(scheduledRainRequestIds, expectedGeneration)
            if (runAttemptCount > 0 && initialSettings.hasInterruptedRefreshAttempt()) {
                preferences.finishRefreshIfGeneration(
                    expectedGeneration = expectedGeneration,
                    result = RefreshResult.Stale,
                    message = "前回更新が中断されました",
                )
            } else {
                preferences.clearRefreshQueuedIfGeneration(expectedGeneration)
            }
            return Result.success()
        }

        var ownsRefreshState = false
        var retryNewsCategories = emptySet<NewsCategory>()
        var unresolvedNewsFailureCategories = if (requestPlan.news && runAttemptCount == 0) {
            emptySet()
        } else {
            initialSettings.pendingNewsFailureCategories
        }
        var retryWeather = false
        var retryQueued = false
        var cancelled = false
        var newsHandled = false
        var weatherHandled = false
        var unresolvedNewsRetryRemainder = false
        var successfulServiceCount = 0
        var failedServiceCount = 0
        var result = Result.success()
        var finalRefreshResult = RefreshResult.Failed
        var finalRefreshMessage = "更新失敗"

        try {
            prepareRefreshWork(
                markRunning = {
                    preferences.markRefreshRunning(
                        expectedGeneration = expectedGeneration,
                        newsRequested = requestPlan.news,
                        weatherRequested = requestPlan.weather,
                    )
                },
                onOwnershipAcquired = { ownsRefreshState = true },
                enqueueCleanup = {
                    RefreshStateCleanupWorker.enqueue(applicationContext, expectedGeneration)
                },
                shouldUpdateWidget = {
                    shouldRedrawWhenRefreshStarts(preferences.currentSettings())
                },
                updateWidget = { safeUpdateAll(applicationContext) },
            )
            if (!ownsRefreshState) return Result.success()

            withContext(Dispatchers.IO) {
                val settings = preferences.currentSettings()
                val rssClient = RssClient()
                if (requestPlan.news) {
                    val categories = NewsCategory.entries.filter { it in requestPlan.newsCategories }
                    preferences.updateNewsCategoriesRefreshing(categories.toSet(), true, expectedGeneration)
                    val categoryResults: List<kotlin.Result<List<NewsItem>>> = fetchNewsBatchPreservingPartial(
                        categories = categories,
                        categoryTimeoutMillis = NEWS_CATEGORY_TIMEOUT_MILLIS,
                        totalTimeoutMillis = NEWS_TOTAL_TIMEOUT_MILLIS,
                    ) { category ->
                        kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
                            rssClient.fetch(category).map { it.copy(sourceCategoryName = category.name) }
                        }
                    }
                    newsHandled = true

                    val newsSummary = summarizeNewsFetchResults(categoryResults)
                    val newsOutcome = classifyNewsRefresh(newsSummary)
                    retryNewsCategories = transientNewsRetryCategories(categories.zip(categoryResults)) {
                        isTransientFailure(it)
                    }
                    val categoryPairs = categories.zip(categoryResults)
                    val failedCategories = categoryPairs
                        .filter { (_, outcome) -> outcome.isFailure || outcome.getOrDefault(emptyList()).isEmpty() }
                        .map { (category, _) -> category }
                        .toSet()
                    val succeededCategories = categoryPairs
                        .filter { (_, outcome) -> outcome.isSuccess && outcome.getOrDefault(emptyList()).isNotEmpty() }
                        .map { (category, _) -> category }
                        .toSet()
                    unresolvedNewsFailureCategories = unresolvedNewsCategoriesAfterAttempt(
                        previousFailures = settings.pendingNewsFailureCategories,
                        requestedCategories = requestPlan.newsCategories,
                        succeededCategories = succeededCategories,
                        failedCategories = failedCategories,
                        retryAttempt = runAttemptCount > 0,
                    )
                    unresolvedNewsRetryRemainder = unresolvedNewsFailureCategories.isNotEmpty() &&
                        newsSummary.failedCategoryCount == 0

                    if (newsSummary.hasNews || categoryPairs.isNotEmpty()) {
                        val updateByCategory = categoryPairs.map { (category, outcome) ->
                            val articles = outcome.getOrNull()?.takeIf { it.isNotEmpty() }
                            NewsCategoryFetchUpdate(
                                category = category,
                                items = articles,
                                updatedAtMillis = System.currentTimeMillis(),
                                retryPending = category in retryNewsCategories && shouldRetryTransientFailure(true, runAttemptCount),
                                unresolvedFailure = category in unresolvedNewsFailureCategories,
                            )
                        }
                        val saved = preferences.saveNewsCategoryResults(updateByCategory, expectedGeneration, liveIds)
                        if (saved) {
                            val terminalCategories = terminalManualNewsCategories(
                                requestPlan.newsCategories, retryNewsCategories, runAttemptCount,
                            )
                            check(preferences.completeManualRefreshProgress(
                                requestIds = manualRequestIds,
                                expectedGeneration = expectedGeneration,
                                completedCategories = terminalCategories,
                            )) { "手動ニュース要求の進捗を保存できません" }
                            val terminalNames = terminalCategories.mapTo(mutableSetOf(), NewsCategory::name)
                            manualProgressed = manualProgressed || manualRequests.any { request ->
                                request.categoryNames.any { it in terminalNames }
                            }
                            logRefreshState("after saveNews", preferences)
                            safeUpdateAll(applicationContext)
                            if (newsSummary.hasNews) successfulServiceCount++
                            if (!newsSummary.hasNews || newsOutcome.result == RefreshResult.PartialSuccess) {
                                failedServiceCount++
                            }
                        } else {
                            preferences.saveNewsError(
                                message = "ニュースデータを保存できません",
                                expectedGeneration = expectedGeneration,
                                retryNewsCategories = retryNewsCategories.takeIf {
                                    shouldRetryTransientFailure(it.isNotEmpty(), runAttemptCount)
                                }.orEmpty(),
                                unresolvedNewsCategories = unresolvedNewsFailureCategories,
                            )
                            failedServiceCount++
                        }
                    } else {
                        preferences.saveNewsError(
                            message = "\u30CB\u30E5\u30FC\u30B9\u53D6\u5F97\u5931\u6557",
                            expectedGeneration = expectedGeneration,
                            retryNewsCategories = retryNewsCategories.takeIf {
                                shouldRetryTransientFailure(it.isNotEmpty(), runAttemptCount)
                            }.orEmpty(),
                            unresolvedNewsCategories = unresolvedNewsFailureCategories,
                        )
                        logRefreshState("after saveNewsError", preferences)
                        safeUpdateAll(applicationContext)
                        failedServiceCount++
                    }
                }

                if (requestPlan.weather) {
                    val outcome = refreshWeatherForLiveWidgets(
                        preferences = preferences,
                        liveWidgetIds = liveIds,
                        targetWidgetId = targetWidgetId,
                        manualRequests = manualRequests,
                        manualInvocation = manualInvocation,
                        dueOnly = refreshDueOnly,
                        expectedGeneration = expectedGeneration,
                        runAttemptCount = runAttemptCount,
                    )
                    weatherHandled = true
                    successfulServiceCount += outcome.successCount
                    failedServiceCount += outcome.failureCount
                    retryWeather = outcome.retry
                    val completedManualWeatherIds = manualRequests.filter { request ->
                        request.weather && request.requestId in outcome.completedManualRequestIds
                    }.mapTo(mutableSetOf()) { it.requestId }
                    check(preferences.completeManualRefreshProgress(
                        requestIds = manualRequestIds,
                        expectedGeneration = expectedGeneration,
                        completedWeatherRequestIds = completedManualWeatherIds,
                    )) { "手動天気要求の進捗を保存できません" }
                    manualProgressed = manualProgressed || completedManualWeatherIds.isNotEmpty()
                    safeUpdateAll(applicationContext)
                }
            }
            val afterRefresh = preferences.currentSettings()
            val priorNewsUnresolved = !requestPlan.news &&
                afterRefresh.pendingNewsFailureCategories.isNotEmpty()
            val priorWeatherUnresolved = !requestPlan.weather && afterRefresh.lastWeatherError != null
            val priorUnresolvedErrorCount = (if (priorNewsUnresolved || unresolvedNewsRetryRemainder) 1 else 0) +
                (if (priorWeatherUnresolved) 1 else 0)
            failedServiceCount += priorUnresolvedErrorCount
            finalRefreshResult = when {
                failedServiceCount == 0 -> RefreshResult.Success
                successfulServiceCount > 0 -> RefreshResult.PartialSuccess
                else -> RefreshResult.Failed
            }
            finalRefreshMessage = refreshResultMessage(
                newsRequested = requestPlan.news || priorNewsUnresolved,
                weatherRequested = requestPlan.weather || priorWeatherUnresolved,
                successfulServiceCount = successfulServiceCount,
                failedServiceCount = failedServiceCount,
            )
            val retryNeeded = retryNewsCategories.isNotEmpty() || retryWeather
            retryQueued = shouldRetryTransientFailure(retryNeeded, runAttemptCount)
            preferences.saveRefreshRetryTargets(
                newsCategories = retryNewsCategories.takeIf { retryQueued }.orEmpty(),
                weather = retryWeather && retryQueued,
                expectedGeneration = expectedGeneration,
                unresolvedNewsCategories = unresolvedNewsFailureCategories,
            )
            result = when {
                retryQueued -> Result.retry()
                finalRefreshResult == RefreshResult.Failed -> Result.failure()
                else -> Result.success()
            }
        } catch (error: CancellationException) {
            cancelled = true
            finalRefreshResult = RefreshResult.Cancelled
            finalRefreshMessage = "更新が中断されました"
            withContext(NonCancellable) {
                runCatching {
                    val interrupted = preferences.currentSettings()
                    preferences.saveRefreshRetryTargets(
                        newsCategories = when {
                            interrupted.newsRefreshing && requestPlan.news -> requestPlan.newsCategories
                            else -> interrupted.pendingNewsRetryCategories
                        },
                        weather = if (interrupted.weatherRefreshing && requestPlan.weather) {
                            true
                        } else {
                            interrupted.pendingWeatherRetry
                        },
                        expectedGeneration = expectedGeneration,
                        unresolvedNewsCategories = interrupted.pendingNewsFailureCategories +
                            if (interrupted.newsRefreshing && requestPlan.news) requestPlan.newsCategories else emptySet(),
                    )
                }.onFailure { persistError ->
                    Log.w("RefreshWorker", "Could not preserve interrupted refresh targets (${persistError.javaClass.simpleName})")
                }
            }
            throw error
        } catch (error: Exception) {
            Log.e("RefreshWorker", "Refresh failed (${error.javaClass.simpleName})")
            finalRefreshResult = RefreshResult.Failed
            finalRefreshMessage = "更新失敗"
            if (isTransientFailure(error)) {
                if (!newsHandled && requestPlan.news) retryNewsCategories = requestPlan.newsCategories
                if (!weatherHandled && requestPlan.weather) retryWeather = true
            }
            if (!newsHandled && requestPlan.news) {
                unresolvedNewsFailureCategories = if (runAttemptCount > 0) {
                    initialSettings.pendingNewsFailureCategories + requestPlan.newsCategories
                } else {
                    requestPlan.newsCategories
                }
            }
            retryQueued = shouldRetryTransientFailure(
                retryNewsCategories.isNotEmpty() || retryWeather,
                runAttemptCount,
            )
            withContext(NonCancellable) {
                preferences.saveRefreshRetryTargets(
                    newsCategories = retryNewsCategories.takeIf { retryQueued }.orEmpty(),
                    weather = retryWeather && retryQueued,
                    expectedGeneration = expectedGeneration,
                    unresolvedNewsCategories = unresolvedNewsFailureCategories,
                )
            }
            result = if (retryQueued) Result.retry() else Result.failure()
        } finally {
            withContext(NonCancellable) {
                if (manualRequestIds.isNotEmpty()) {
                    if (!ownsRefreshState || cancelled || retryQueued) {
                        preferences.releaseManualRefreshRequests(manualRequestIds, expectedGeneration)
                    } else {
                        preferences.settleManualRefreshRequests(manualRequestIds, expectedGeneration)
                    }
                }
            }
            if (ownsRefreshState) {
                withContext(NonCancellable) {
                    if (requestPlan.news) {
                        runCatching {
                            preferences.updateNewsCategoriesRefreshing(requestPlan.newsCategories, false, expectedGeneration)
                        }.onFailure { error ->
                            Log.w("RefreshWorker", "Could not clear category refresh state (${error.javaClass.simpleName})")
                        }
                    }
                    runCatching { preferences.clearSharedWeatherRefreshing(expectedGeneration) }
                        .onFailure { error -> Log.w("RefreshWorker", "Could not clear shared weather refresh state (${error.javaClass.simpleName})") }
                    finishRefreshAndRedraw(
                        finishRefresh = {
                            preferences.finishRefreshIfGeneration(
                                expectedGeneration = expectedGeneration,
                                result = finalRefreshResult,
                                message = finalRefreshMessage,
                                queuedForRetry = retryQueued,
                            )
                        },
                        readSettings = { preferences.currentSettings() },
                        clearRefreshState = {
                            preferences.finishRefreshIfGeneration(
                                expectedGeneration = expectedGeneration,
                                result = finalRefreshResult,
                                message = finalRefreshMessage,
                                queuedForRetry = retryQueued,
                            )
                        },
                        redrawWidgets = {
                            redrawAllWidgetsAfterRefreshFinished(applicationContext)
                        },
                        logState = { stage, state ->
                            Log.d("RefreshWorker", "$stage: ${state.refreshDiagnosticSummary()}")
                        },
                        logFailure = { message, _ -> Log.w("RefreshWorker", message) },
                        logWarning = { message -> Log.w("RefreshWorker", message) },
                    )
                    if (!cancelled && !retryQueued && manualProgressed && preferences.hasPendingManualRefreshRequests()) {
                        runCatching { enqueuePendingManualRequests(applicationContext) }
                            .onFailure { error ->
                                Log.w("RefreshWorker", "Could not requeue incomplete manual refresh requests (${error.javaClass.simpleName})")
                            }
                    }
                }
            }
        }

        return result
    }

    private suspend fun refreshWeatherForLiveWidgets(
        preferences: WidgetPreferences,
        liveWidgetIds: Set<Int>,
        targetWidgetId: Int,
        manualRequests: List<com.tksapec.ywidget.data.ManualRefreshRequest>,
        manualInvocation: Boolean,
        dueOnly: Boolean,
        expectedGeneration: Long,
        runAttemptCount: Int,
    ): WeatherRefreshSummary = executeWeatherRefresh(
        preferences = preferences,
        liveWidgetIds = liveWidgetIds,
        targetWidgetId = targetWidgetId,
        manualRequests = manualRequests,
        manualInvocation = manualInvocation,
        dueOnly = dueOnly,
        expectedGeneration = expectedGeneration,
        runAttemptCount = runAttemptCount,
        nowMillis = System.currentTimeMillis(),
        hasLocationPermission = ::hasLocationPermission,
        resolveTarget = { settings, generation -> resolveWeatherTarget(settings, preferences, generation) },
        fetchWeather = { latitude, longitude ->
            kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
                WeatherClient().fetch(latitude, longitude)
            }
        },
        fetchForecast = { latitude, longitude ->
            kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
                com.tksapec.ywidget.network.WeatherForecastClient().fetch(latitude, longitude)
            }
        },
        isTransientFailure = ::isTransientFailure,
    )

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            applicationContext,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
    }

    private suspend fun logRefreshState(stage: String, preferences: WidgetPreferences) {
        try {
            Log.d("RefreshWorker", "$stage: ${preferences.currentSettings().refreshDiagnosticSummary()}")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("RefreshWorker", "Failed to read refresh state for $stage (${error.javaClass.simpleName})")
        }
    }

    private fun locationPriority(): Int {
        return Priority.PRIORITY_BALANCED_POWER_ACCURACY
    }

    private suspend fun resolveWeatherTarget(
        settings: WidgetSettings,
        preferences: WidgetPreferences,
        expectedGeneration: Long,
    ): WeatherTarget {
        return when (settings.weatherLocationMode) {
            WeatherLocationMode.Current -> resolveCurrentLocation(settings, preferences, expectedGeneration)
            WeatherLocationMode.Fixed -> resolveFixedLocation(
                settings,
                preferences,
                expectedGeneration,
                persistCommonSettings = !settings.personalizationEnabled ||
                    (settings.weatherLocationModeOverride == null && settings.fixedLocationQueryOverride == null),
            )
            WeatherLocationMode.Disabled -> error("\u5929\u6C17\u8868\u793A\u306A\u3057")
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun resolveCurrentLocation(
        settings: WidgetSettings,
        preferences: WidgetPreferences,
        expectedGeneration: Long,
    ): WeatherTarget {
        val locationPermissionGranted = hasLocationPermission()
        val now = System.currentTimeMillis()
        if (!locationPermissionGranted) {
            return selectCurrentWeatherTarget(false, null, settings, now)
        }
        val location = try {
            withTimeoutOrNull(CURRENT_LOCATION_TOTAL_TIMEOUT_MILLIS) {
                val client = LocationServices.getFusedLocationProviderClient(applicationContext)
                val lastLocation = withTimeoutOrNull(LAST_LOCATION_TIMEOUT_MILLIS) {
                    client.lastLocation.await()
                }?.takeIf {
                    freshLocationTimestampOrNull(
                        locationTimestampMillis = it.time,
                        nowMillis = System.currentTimeMillis(),
                    ) != null
                }
                lastLocation ?: run {
                    val cancellationTokenSource = CancellationTokenSource()
                    try {
                        withTimeoutOrNull(CURRENT_LOCATION_TIMEOUT_MILLIS) {
                            client.getCurrentLocation(locationPriority(), cancellationTokenSource.token).await()
                        }?.takeIf {
                            freshLocationTimestampOrNull(
                                locationTimestampMillis = it.time,
                                nowMillis = System.currentTimeMillis(),
                            ) != null
                        }
                    } finally {
                        cancellationTokenSource.cancel()
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("RefreshWorker", "Current location lookup failed (${error.javaClass.simpleName})")
            null
        }

        val currentTarget = location?.let {
            val label = reverseGeocodeSafely(it.latitude, it.longitude)
            preferences.saveCurrentLocation(
                latitude = it.latitude,
                longitude = it.longitude,
                label = label,
                locationAtMillis = it.time,
                expectedGeneration = expectedGeneration,
            )
            WeatherTarget(it.latitude, it.longitude, label)
        }
        if (currentTarget == null && settings.hasFreshCachedCurrentLocation(System.currentTimeMillis())) {
            Log.w("RefreshWorker", "Current location unavailable; using recent cached location")
        }
        return selectCurrentWeatherTarget(
            locationPermissionGranted = locationPermissionGranted,
            currentTarget = currentTarget,
            settings = settings,
            now = System.currentTimeMillis(),
        )
    }

    private suspend fun resolveFixedLocation(
        settings: WidgetSettings,
        preferences: WidgetPreferences,
        expectedGeneration: Long,
        persistCommonSettings: Boolean,
    ): WeatherTarget {
        val query = settings.fixedLocationQuery.trim()
        if (query.isBlank()) {
            error("\u56FA\u5B9A\u5730\u57DF\u672A\u8A2D\u5B9A")
        }
        val latitude = settings.fixedLatitude
        val longitude = settings.fixedLongitude
        if (latitude != null && longitude != null) {
            return WeatherTarget(
                latitude = latitude,
                longitude = longitude,
                label = settings.locationLabel ?: query,
            )
        }

        if (!Geocoder.isPresent()) error("\u56FA\u5B9A\u5730\u57DF\u89E3\u6C7A\u5931\u6557")
        val address = withTimeoutOrNull(GEOCODE_TIMEOUT_MILLIS) {
            geocodeLocationName(query)
        } ?: error("\u56FA\u5B9A\u5730\u57DF\u89E3\u6C7A\u5931\u6557")
        val label = address.toLocationLabel().ifBlank { query }
        if (persistCommonSettings) {
            preferences.saveFixedLocation(
                query = query,
                latitude = address.latitude,
                longitude = address.longitude,
                label = label,
                expectedGeneration = expectedGeneration,
            )
        }
        return WeatherTarget(
            latitude = address.latitude,
            longitude = address.longitude,
            label = label,
        )
    }

    private suspend fun geocodeLocationName(query: String): Address? {
        val geocoder = Geocoder(applicationContext, Locale.JAPAN)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine { continuation ->
                geocoder.getFromLocationName(
                    query,
                    1,
                    object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) {
                            if (continuation.isActive) continuation.resume(addresses.firstOrNull())
                        }

                        override fun onError(errorMessage: String?) {
                            Log.w("RefreshWorker", "Geocoder failed")
                            if (continuation.isActive) continuation.resume(null)
                        }
                    },
                )
            }
        } else {
            try {
                @Suppress("DEPRECATION")
                geocoder.getFromLocationName(query, 1)?.firstOrNull()
            } catch (error: IOException) {
                Log.w("RefreshWorker", "Geocoder I/O failure (${error.javaClass.simpleName})")
                null
            }
        }
    }

    private suspend fun reverseGeocodeSafely(latitude: Double, longitude: Double): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return withTimeoutOrNull(REVERSE_GEOCODE_TIMEOUT_MILLIS) {
            suspendCancellableCoroutine { continuation ->
                Geocoder(applicationContext, Locale.JAPAN).getFromLocation(
                    latitude,
                    longitude,
                    1,
                    object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) {
                            val label = addresses
                                .firstOrNull()
                                ?.toLocationLabel()
                                ?.takeIf { it.isNotBlank() }
                            if (continuation.isActive) continuation.resume(label)
                        }

                        override fun onError(errorMessage: String?) {
                            if (continuation.isActive) continuation.resume(null)
                        }
                    },
                )
            }
        }
    }

    private fun Address.toLocationLabel(): String {
        return listOf(adminArea, locality ?: subAdminArea)
            .filterNot { it.isNullOrBlank() }
            .distinct()
            .joinToString("")
    }

    companion object {
        private const val UNIQUE_REFRESH_WORK = "yahoo_news_widget_refresh"
        private const val UNIQUE_PERIODIC_WORK = "yahoo_news_widget_periodic_refresh"
        private const val BACKOFF_MINUTES = 10L
        private const val MINIMUM_PERIODIC_INTERVAL_MINUTES = 15L
        private const val LAST_LOCATION_TIMEOUT_MILLIS = 2_000L
        private const val CURRENT_LOCATION_TIMEOUT_MILLIS = 10_000L
        private const val CURRENT_LOCATION_TOTAL_TIMEOUT_MILLIS = 12_000L
        private const val REVERSE_GEOCODE_TIMEOUT_MILLIS = 2_000L
        private const val GEOCODE_TIMEOUT_MILLIS = 8_000L
        private const val NEWS_CATEGORY_TIMEOUT_MILLIS = 12_000L
        private const val NEWS_TOTAL_TIMEOUT_MILLIS = 20_000L
        private const val INVALID_GENERATION = -1L
        private const val REFRESH_DUE_ONLY_INPUT_KEY = "refresh_due_only"
        private const val TARGET_WIDGET_ID_INPUT_KEY = "target_widget_id"
        private const val MANUAL_REQUEST_INPUT_KEY = "manual_request"
        private const val INVALID_WIDGET_ID = -1
        private val enqueueCoordinator = RefreshEnqueueCoordinator()

        suspend fun enqueueImmediateByUser(context: Context, includeRainAlert: Boolean = true) {
            enqueueCoordinator.runSerialized {
                val preferences = WidgetPreferences(context)
                val settings = preferences.currentSettings()
                val refreshGeneration = preferences.enqueueManualRefreshRequest(
                    appWidgetId = null,
                    expectedIncarnation = null,
                    expectedRevision = 0L,
                    categoryNames = settings.selectedCategories.map(NewsCategory::name),
                    weather = settings.weatherEnabled && settings.weatherLocationMode != WeatherLocationMode.Disabled,
                    rainAlert = includeRainAlert && settings.rainAlertEnabled,
                ) ?: error("更新要求を保存できませんでした")
                try {
                    enqueueImmediate(context, userEnqueuePolicy(), refreshGeneration, manualRequest = true)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    throw error
                }
            }
        }

        suspend fun enqueueImmediateForWidget(context: Context, appWidgetId: Int) {
            enqueueCoordinator.runSerialized {
                val preferences = WidgetPreferences(context)
                val settings = preferences.currentSettingsForWidget(appWidgetId)
                val refreshGeneration = preferences.enqueueManualRefreshRequest(
                    appWidgetId = appWidgetId,
                    expectedIncarnation = settings.widgetInstanceIncarnation,
                    expectedRevision = settings.widgetConfigRevision,
                    categoryNames = settings.selectedCategories.map(NewsCategory::name),
                    weather = settings.weatherEnabled && settings.weatherLocationMode != WeatherLocationMode.Disabled,
                    rainAlert = settings.rainAlertEnabled,
                ) ?: error("更新要求を保存できませんでした")
                try {
                    enqueueImmediate(context, userEnqueuePolicy(), refreshGeneration, manualRequest = true)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    throw error
                }
            }
        }

        internal fun userEnqueuePolicy(): ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE

        private suspend fun enqueueImmediate(
            context: Context,
            existingWorkPolicy: ExistingWorkPolicy,
            refreshGeneration: Long,
            dueOnly: Boolean = false,
            targetWidgetId: Int = INVALID_WIDGET_ID,
            manualRequest: Boolean = false,
        ) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setInputData(
                    workDataOf(
                        REFRESH_GENERATION_INPUT_KEY to refreshGeneration,
                        REFRESH_DUE_ONLY_INPUT_KEY to dueOnly,
                        TARGET_WIDGET_ID_INPUT_KEY to targetWidgetId,
                        MANUAL_REQUEST_INPUT_KEY to manualRequest,
                    ),
                )
                .setConstraints(networkConstraints())
                .setBackoffCriteria(BackoffPolicy.LINEAR, BACKOFF_MINUTES, TimeUnit.MINUTES)
                .apply {
                    if (shouldRequestExpeditedWork(android.os.Build.VERSION.SDK_INT)) {
                        setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    }
                }
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_REFRESH_WORK,
                existingWorkPolicy,
                request,
            ).await()
        }

        suspend fun enqueueImmediateIfDueFromSettings(context: Context) {
            enqueueCoordinator.runSerialized {
                val preferences = WidgetPreferences(context)
                reconcileQueuedState(context, preferences)
                val settings = preferences.currentSettings()
                val now = System.currentTimeMillis()
                if (isRefreshDueForLiveWidgets(context, preferences, settings, now, scheduledTick = false)) {
                    val policy = periodicEnqueuePolicy(settings, now)
                    val refreshGeneration = if (policy == ExistingWorkPolicy.REPLACE) {
                        preferences.updateRefreshQueued(true)
                    } else {
                        settings.refreshGeneration
                    }
                    enqueueRefreshWithRecovery(
                        replaceExistingWork = policy == ExistingWorkPolicy.REPLACE,
                        restoreQueuedState = {
                            preferences.clearRefreshQueuedIfGeneration(refreshGeneration)
                        },
                    ) {
                        enqueueImmediate(context, policy, refreshGeneration, dueOnly = true)
                    }
                }
            }
        }

        suspend fun enqueuePendingManualRequests(context: Context): Boolean = enqueueCoordinator.runSerialized {
            val preferences = WidgetPreferences(context)
            if (!preferences.hasPendingManualRefreshRequests()) return@runSerialized false
            val generation = preferences.currentSettings().refreshGeneration
            enqueueImmediate(context, ExistingWorkPolicy.APPEND_OR_REPLACE, generation, manualRequest = true)
            true
        }

        internal fun periodicEnqueuePolicy(settings: WidgetSettings, now: Long): ExistingWorkPolicy {
            return if (settings.hasStaleRefreshState(now)) {
                ExistingWorkPolicy.REPLACE
            } else {
                ExistingWorkPolicy.KEEP
            }
        }

        internal suspend fun isRefreshDueForLiveWidgets(
            context: Context,
            preferences: WidgetPreferences,
            settings: WidgetSettings,
            nowMillis: Long,
            scheduledTick: Boolean,
        ): Boolean {
            val profiles = context.widgetNewsProfiles()
            if (profiles.isEmpty()) return false
            val cache = preferences.currentNewsCategoryCache()
            val newsDue = planSharedNewsCategories(
                profiles = profiles,
                cache = cache.envelope,
                legacyRetryCategories = settings.pendingNewsRetryCategories,
                nowMillis = nowMillis,
                intervalMinutes = settings.updateIntervalMinutes,
                dueOnly = true,
                retryAttempt = false,
                interruptedLegacyRefresh = settings.newsRefreshing,
            ).isNotEmpty()
            val widgetIds = AppWidgetManager.getInstance(context)
                .getAppWidgetIds(ComponentName(context, YWidgetReceiver::class.java))
            val scopedWeatherDue = widgetIds.any { id ->
                preferences.currentSettingsForWidget(id).isWeatherRefreshDue(nowMillis, scheduledTick)
            }
            return newsDue || scopedWeatherDue
        }

        suspend fun schedulePeriodicFromSettings(context: Context) {
            val outcome = schedulePeriodicFromSettingsOutcome(context)
            if (outcome.status == WorkSchedulingStatus.Failed) error(outcome.userMessage())
        }

        internal suspend fun schedulePeriodicFromSettingsOutcome(context: Context): WorkSchedulingOutcome =
            captureWorkSchedulingOutcome {
                val profiles = context.widgetNewsProfiles()
                if (profiles.isEmpty()) {
                    WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_PERIODIC_WORK).await()
                    return@captureWorkSchedulingOutcome WorkSchedulingOutcome.NotRequired
                }
                val interval = profiles.minOf {
                    com.tksapec.ywidget.data.effectiveUpdateIntervalMinutes(it.intervalMinutes, it.economyModeEnabled)
                }
                schedulePeriodic(context, interval.coerceAtLeast(10L))
        }

        private suspend fun schedulePeriodic(context: Context, intervalMinutes: Long): WorkSchedulingOutcome =
            awaitWorkSchedulingOperation {
            val request = PeriodicWorkRequestBuilder<RefreshTriggerWorker>(
                periodicIntervalMinutes(intervalMinutes),
                TimeUnit.MINUTES,
            )
                .setConstraints(networkConstraints())
                .setBackoffCriteria(BackoffPolicy.LINEAR, BACKOFF_MINUTES, TimeUnit.MINUTES)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_WORK,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            ).await()
        }

        suspend fun cancelAll(context: Context) {
            val workManager = WorkManager.getInstance(context)
            workManager.cancelUniqueWork(UNIQUE_REFRESH_WORK).await()
            workManager.cancelUniqueWork(UNIQUE_PERIODIC_WORK).await()
            RefreshStateCleanupWorker.cancel(context)
        }

        suspend fun reconcileQueuedState(context: Context, preferences: WidgetPreferences): Boolean {
            val settings = preferences.currentSettings()
            if (!settings.refreshQueued) return false
            val active = withContext(Dispatchers.IO) {
                WorkManager.getInstance(context)
                    .getWorkInfosForUniqueWork(UNIQUE_REFRESH_WORK)
                    .get()
                    .any { it.state == androidx.work.WorkInfo.State.ENQUEUED ||
                        it.state == androidx.work.WorkInfo.State.BLOCKED ||
                        it.state == androidx.work.WorkInfo.State.RUNNING }
            }
            if (!settings.isOrphanedQueuedRefresh(active, System.currentTimeMillis())) return false
            return preferences.clearRefreshQueuedIfGeneration(settings.refreshGeneration)
        }

        internal fun networkConstraints(): Constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        internal fun periodicIntervalMinutes(intervalMinutes: Long): Long {
            return intervalMinutes.coerceAtLeast(MINIMUM_PERIODIC_INTERVAL_MINUTES)
        }
    }
}

internal suspend fun Context.widgetNewsProfiles() = WidgetPreferences(this).widgetNewsProfiles(
    AppWidgetManager.getInstance(this).getAppWidgetIds(ComponentName(this, YWidgetReceiver::class.java)),
)

internal fun shouldRequestExpeditedWork(sdkInt: Int): Boolean =
    sdkInt >= android.os.Build.VERSION_CODES.S

internal suspend fun prepareRefreshWork(
    markRunning: suspend () -> Boolean,
    onOwnershipAcquired: () -> Unit = {},
    enqueueCleanup: () -> Unit,
    shouldUpdateWidget: suspend () -> Boolean,
    updateWidget: suspend () -> Unit,
): Boolean {
    if (!markRunning()) return false
    onOwnershipAcquired()
    enqueueCleanup()
    if (shouldUpdateWidget()) updateWidget()
    return true
}

internal fun shouldRedrawWhenRefreshStarts(settings: WidgetSettings): Boolean = settings.news.isEmpty()

internal fun shouldRedrawWhenWeatherRefreshStarts(settings: WidgetSettings): Boolean {
    return settings.weatherCode == null || settings.temperatureCelsius == null
}

internal suspend fun finishRefreshAndRedraw(
    finishRefresh: suspend () -> Boolean,
    readSettings: suspend () -> WidgetSettings,
    clearRefreshState: suspend () -> Unit,
    redrawWidgets: suspend () -> Boolean,
    logState: (String, WidgetSettings) -> Unit = { _, _ -> },
    logFailure: (String, Throwable) -> Unit = { _, _ -> },
    logWarning: (String) -> Unit = {},
): Boolean {
    val finishedOwnedGeneration = finishRefresh()
    if (!finishedOwnedGeneration) {
        return redrawWidgets()
    }

    var afterFinish = try {
        readSettings().also { logState("after finish", it) }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        logFailure("Failed to verify refresh state after finish", error)
        null
    }

    if (afterFinish?.needsRefreshStateCleanupAfterFinish() == true) {
        logWarning("Refresh flags remained after finish. Clearing again.")
        val clearSucceeded = try {
            clearRefreshState()
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logFailure("Failed to force-clear refresh state", error)
            false
        }
        if (clearSucceeded) {
            afterFinish = try {
                readSettings().also { logState("after forced clear", it) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logFailure("Failed to verify forced refresh-state clear", error)
                null
            }
        }
    }

    if (
        afterFinish != null &&
        (afterFinish.lastRefreshFinishedAtMillis <= 0L || afterFinish.lastRefreshResult == null)
    ) {
        logWarning("Refresh completion metadata is missing after finish.")
    }
    return redrawWidgets()
}

internal fun isTransientFailure(error: Throwable): Boolean {
    return isTransientNetworkFailure(error)
}

internal data class WeatherTarget(
    val latitude: Double,
    val longitude: Double,
    val label: String?,
)

private data class WeatherOwnerRequirement(
    val token: String,
    val appWidgetId: Int?,
    val incarnation: String?,
    val revision: Long,
    val settings: WidgetSettings,
    val bindingFingerprint: String,
    val force: Boolean,
    val forecastRequested: Boolean = false,
    val forecastIntervalMinutes: Long = 60L,
)


internal suspend fun executeWeatherRefresh(
    preferences: WidgetPreferences,
    liveWidgetIds: Set<Int>,
    targetWidgetId: Int,
    manualRequests: List<com.tksapec.ywidget.data.ManualRefreshRequest>,
    manualInvocation: Boolean,
    dueOnly: Boolean,
    expectedGeneration: Long,
    runAttemptCount: Int,
    nowMillis: Long,
    hasLocationPermission: () -> Boolean,
    resolveTarget: suspend (WidgetSettings, Long) -> WeatherTarget,
    fetchWeather: suspend (Double, Double) -> com.tksapec.ywidget.network.CurrentWeather,
    isTransientFailure: (Throwable) -> Boolean,
    fetchCompletedAtMillis: () -> Long = System::currentTimeMillis,
    fetchForecast: suspend (Double, Double) -> com.tksapec.ywidget.data.WeatherForecastSnapshot = { _, _ ->
        throw IllegalStateException("Forecast fetch is not configured")
    },
): WeatherRefreshSummary {

    val now = nowMillis
    val commonSettings = preferences.currentSettings()
    val settingsById = liveWidgetIds.sorted().associateWith { id -> preferences.currentSettingsForWidget(id) }
    val forcedManual = manualRequests.filter { it.weather }
    val requirements = mutableListOf<Pair<Int?, WidgetSettings>>()
    if (manualInvocation) {
        if (forcedManual.any { it.appWidgetId == null }) requirements += null to preferences.currentSettings()
        forcedManual.mapNotNull { it.appWidgetId }.distinct().forEach { id -> settingsById[id]?.let { requirements += id to it } }
    } else if (targetWidgetId > 0) {
        settingsById[targetWidgetId]?.let { requirements += targetWidgetId to it }
        if (forcedManual.any { it.appWidgetId == null }) requirements += null to preferences.currentSettings()
        forcedManual.mapNotNull { it.appWidgetId }.distinct().forEach { id -> settingsById[id]?.let { requirements += id to it } }
    } else {
        settingsById.forEach { (id, settings) -> requirements += id to settings }
        if (forcedManual.any { it.appWidgetId == null }) requirements += null to preferences.currentSettings()
        forcedManual.mapNotNull { it.appWidgetId }.distinct().forEach { id -> settingsById[id]?.let { requirements += id to it } }
    }
    val distinct = requirements.map { (id, settings) ->
        val isCommonOwner = !settings.personalizationEnabled || settingsUseCommonWeatherCache(commonSettings, settings)
        val ownerId = id.takeIf { settings.personalizationEnabled && !isCommonOwner }
        val incarnation = settings.widgetInstanceIncarnation.takeIf { ownerId != null }
        val revision = settings.widgetConfigRevision.takeIf { ownerId != null }
            ?: preferences.effectiveCommonWeatherRevision(settings)
        val token = if (ownerId == null) "common" else "widget:$ownerId:$incarnation"
        val manuallyRequested = forcedManual.any { request ->
            manualRequestOwnerToken(request, request.appWidgetId?.let(settingsById::get), commonSettings) == token
        }
        WeatherOwnerRequirement(
            token = token,
            appWidgetId = ownerId,
            incarnation = incarnation,
            revision = revision,
            settings = settings,
            bindingFingerprint = preferences.effectiveWeatherSettingsFingerprint(settings),
            force = manualInvocation || manuallyRequested || targetWidgetId > 0 || !dueOnly,
        )
    }.groupBy { it.token }.map { (_, sameOwner) ->
        val first = sameOwner.first()
        // Forecast is an opt-in consumer property, not part of the shared
        // current-weather owner identity. Preserve demand from any consumer.
        first.copy(settings = first.settings.copy(
            weatherForecastEnabled = sameOwner.any { it.settings.weatherForecastEnabled },
            updateIntervalMinutes = sameOwner.minOf { it.settings.updateIntervalMinutes },
        ), force = sameOwner.any { it.force }, forecastRequested = sameOwner.any { it.settings.weatherForecastEnabled },
            forecastIntervalMinutes = sameOwner.filter { it.settings.weatherForecastEnabled }
                .minOfOrNull { it.settings.updateIntervalMinutes } ?: Long.MAX_VALUE)
    }.filter { requirement ->
        requirement.settings.weatherEnabled && requirement.settings.weatherLocationMode != WeatherLocationMode.Disabled
    }
    // Resolve all consumers so a longer-interval owner can bind to data fetched
    // for a shorter-interval owner at the same real location.
    val candidates = distinct
    if (candidates.isEmpty()) return WeatherRefreshSummary()

    val cacheRead = preferences.currentSharedWeatherCache()
    if (!cacheRead.writable) return WeatherRefreshSummary(failureCount = 1)
    val oldResults = cacheRead.envelope.results.associateBy { it.requestKey }
    val resolved = mutableListOf<ResolvedWeatherRequirement>()
    val unresolvedBindings = mutableListOf<SharedWeatherBinding>()
    var currentTarget: WeatherTarget? = null
    val fixedTargets = mutableMapOf<String, WeatherTarget>()
    var resolutionFailures = 0
    var retry = false
    val retryOwnerTokens = mutableSetOf<String>()
    val completedOwnerTokens = mutableSetOf<String>()

    for (requirement in candidates) {
        try {
            val target = when (requirement.settings.weatherLocationMode) {
                WeatherLocationMode.Current -> {
                    if (!hasLocationPermission()) throw SecurityException(LOCATION_PERMISSION_DENIED_MESSAGE)
                    currentTarget ?: resolveTarget(requirement.settings, expectedGeneration).also { currentTarget = it }
                }
                WeatherLocationMode.Fixed -> {
                    val queryKey = normalizeGeocodeQuery(requirement.settings.fixedLocationQuery)
                    fixedTargets[queryKey] ?: resolveTarget(requirement.settings, expectedGeneration)
                        .also { fixedTargets[queryKey] = it }
                }
                WeatherLocationMode.Disabled -> continue
            }
            val key = weatherRequestKey(target.latitude, target.longitude)
            val previous = projectSharedWeather(cacheRead.envelope, requirement.appWidgetId, requirement.incarnation, requirement.revision, now)
            val fetchedAt = oldResults[key]?.lastAttemptAtMillis?.takeIf { it > 0L }
                ?: oldResults[key]?.fetchedAtMillis ?: previous?.lastAttemptAtMillis?.takeIf { it > 0L }
                ?: previous?.updatedAtMillis ?: 0L
            resolved += ResolvedWeatherRequirement(requirement, key, target, fetchedAt)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val transient = isTransientFailure(error)
            val shouldRetry = transient && shouldRetryTransientFailure(true, runAttemptCount)
            retry = retry || transient
            if (shouldRetry) retryOwnerTokens += requirement.token else completedOwnerTokens += requirement.token
            resolutionFailures++
            unresolvedBindings += SharedWeatherBinding(
                appWidgetId = requirement.appWidgetId,
                incarnation = requirement.incarnation,
                configRevision = requirement.revision,
                requestKey = null,
                locationLabel = null,
                unresolvedError = userFacingWeatherErrorMessage(error),
                retryPending = shouldRetry,
                lastAttemptAtMillis = now,
            )
        }
    }

    val demands = resolved.map { item ->
        WeatherFetchDemand(
            ownerToken = item.requirement.token,
            requestKey = item.requestKey,
            latitude = item.target.latitude,
            longitude = item.target.longitude,
            intervalMinutes = com.tksapec.ywidget.data.effectiveUpdateIntervalMinutes(
                item.requirement.settings.updateIntervalMinutes,
                item.requirement.settings.economyModeEnabled,
            ),
            lastAttemptAtMillis = item.lastAttemptAtMillis,
            force = item.requirement.force && shouldForceWeatherDemand(runAttemptCount, oldResults[item.requestKey]),
        )
    }
    val ownerByToken = resolved.associateBy { it.requirement.token }
    val outcomeList = try {
        SharedWeatherAcquisitionCoordinator().fetchDue(demands, now) { latitude, longitude ->
            val key = weatherRequestKey(latitude, longitude)
            val group = resolved.filter { it.requestKey == key }
            if (group.any { it.requirement.settings.weatherLocationMode == WeatherLocationMode.Current } &&
                group.none { it.requirement.settings.weatherLocationMode == WeatherLocationMode.Fixed } &&
                !hasLocationPermission()) {
                throw SecurityException(LOCATION_PERMISSION_DENIED_MESSAGE)
            }
            val old = oldResults[key] ?: SharedWeatherResultRecord(key)
            val marked = old.copy(
                refreshing = true,
                refreshGeneration = expectedGeneration,
                lastAttemptAtMillis = now,
            )
            val markedBindings = group.map { item ->
                SharedWeatherBinding(
                    appWidgetId = item.requirement.appWidgetId,
                    incarnation = item.requirement.incarnation,
                    configRevision = item.requirement.revision,
                    requestKey = key,
                    locationLabel = item.target.label,
                    effectiveSettingsFingerprint = item.requirement.bindingFingerprint,
                    lastAttemptAtMillis = now,
                    refreshing = true,
                    refreshGeneration = expectedGeneration,
                )
            }
            if (!preferences.saveSharedWeatherCache(listOf(marked), markedBindings, expectedGeneration)) {
                throw CancellationException("Weather refresh generation changed")
            }
            fetchWeather(latitude, longitude)
        }
    } catch (error: CancellationException) {
        preferences.clearSharedWeatherRefreshing(expectedGeneration)
        throw error
    } catch (error: Exception) {
        preferences.clearSharedWeatherRefreshing(expectedGeneration)
        throw error
    }

    val updatedResults = mutableMapOf<String, SharedWeatherResultRecord>()
    val updatedBindings = unresolvedBindings.toMutableList()
    var successful = 0
    var failed = resolutionFailures
    for (outcome in outcomeList) {
        val owners = outcome.owners.mapNotNull(ownerByToken::get)
        if (outcome.value != null) {
            val weather = outcome.value
            val completedAt = fetchCompletedAtMillis()
            completedOwnerTokens += outcome.owners
            updatedResults[outcome.requestKey] = SharedWeatherResultRecord(
                requestKey = outcome.requestKey,
                code = weather.code,
                temperatureCelsius = weather.temperatureCelsius,
                validAtMillis = weather.validAtMillis,
                fetchedAtMillis = completedAt,
                lastAttemptAtMillis = completedAt,
            )
            owners.forEach { item ->
                updatedBindings += SharedWeatherBinding(
                    appWidgetId = item.requirement.appWidgetId,
                    incarnation = item.requirement.incarnation,
                    configRevision = item.requirement.revision,
                    requestKey = item.requestKey,
                    locationLabel = item.target.label,
                    effectiveSettingsFingerprint = item.requirement.bindingFingerprint,
                    lastAttemptAtMillis = completedAt,
                )
            }
            successful++
        } else {
            val error = outcome.failure ?: IllegalStateException("Weather request did not complete")
            val failedAt = fetchCompletedAtMillis()
            val transient = isTransientFailure(error)
            val shouldRetry = transient && shouldRetryTransientFailure(true, runAttemptCount)
            retry = retry || transient
            if (shouldRetry) retryOwnerTokens += outcome.owners else completedOwnerTokens += outcome.owners
            val previous = oldResults[outcome.requestKey] ?: SharedWeatherResultRecord(outcome.requestKey)
            updatedResults[outcome.requestKey] = previous.copy(
                lastError = userFacingWeatherErrorMessage(error),
                retryPending = shouldRetry,
                refreshing = false,
                refreshGeneration = null,
                lastAttemptAtMillis = failedAt,
            )
            owners.forEach { item ->
                updatedBindings += SharedWeatherBinding(
                    appWidgetId = item.requirement.appWidgetId,
                    incarnation = item.requirement.incarnation,
                    configRevision = item.requirement.revision,
                    requestKey = item.requestKey,
                    locationLabel = item.target.label,
                    effectiveSettingsFingerprint = item.requirement.bindingFingerprint,
                    retryPending = shouldRetry,
                    lastAttemptAtMillis = failedAt,
                )
            }
            failed++
        }
    }
    val fetchedKeys = outcomeList.mapTo(mutableSetOf()) { it.requestKey }
    resolved.filter { it.requestKey !in fetchedKeys }.forEach { item ->
        val previousBinding = cacheRead.envelope.bindings.firstOrNull {
            it.appWidgetId == item.requirement.appWidgetId &&
                it.incarnation == item.requirement.incarnation &&
                it.configRevision == item.requirement.revision
        }
        updatedBindings += SharedWeatherBinding(
            appWidgetId = item.requirement.appWidgetId,
            incarnation = item.requirement.incarnation,
            configRevision = item.requirement.revision,
            requestKey = item.requestKey,
            locationLabel = item.target.label,
            effectiveSettingsFingerprint = item.requirement.bindingFingerprint,
            retryPending = previousBinding?.retryPending ?: false,
            lastAttemptAtMillis = oldResults[item.requestKey]?.lastAttemptAtMillis
                ?.takeIf { it > 0L } ?: previousBinding?.lastAttemptAtMillis ?: 0L,
        )
    }

    // Forecast acquisition is opt-in and shares the normal weather run, owner
    // bindings, location resolution, and per-region cache. It never runs for an
    // owner whose forecast setting is off.
    val forecastItems = resolved.filter { it.requirement.forecastRequested || it.requirement.settings.weatherForecastEnabled }
    val forecastGroups = forecastItems.groupBy { weatherForecastRequestKey(it.target.latitude, it.target.longitude) }
    val forecastErrors = mutableMapOf<String, String>()
    forecastGroups.keys.forEach { key -> oldResults[key]?.lastError?.let { forecastErrors[key] = it } }
    val forecastRequests = forecastGroups.mapNotNull { (key, owners) ->
        val old = oldResults[key]
        val fetchedAt = old?.forecast?.fetchedAtMillis ?: 0L
        val attemptAt = old?.forecastAttemptAtMillis ?: 0L
        val due = owners.any { owner ->
            val interval = com.tksapec.ywidget.data.effectiveUpdateIntervalMinutes(
                owner.requirement.forecastIntervalMinutes,
                owner.requirement.settings.economyModeEnabled,
            ).coerceAtMost(Long.MAX_VALUE / 60_000L) * 60_000L
            (owner.requirement.force && shouldForceForecastDemand(runAttemptCount, old)) || old?.forecastRetryPending == true ||
                if (old?.forecast == null) attemptAt <= 0L || attemptAt > now || now - attemptAt >= interval
                else fetchedAt <= 0L || fetchedAt > now || now - fetchedAt >= interval
        }
        if (!due) null else key to owners
    }.sortedWith(compareBy<Pair<String, List<ResolvedWeatherRequirement>>> { (_, owners) ->
        oldResults[weatherForecastRequestKey(owners.first().target.latitude, owners.first().target.longitude)]
            ?.forecast?.fetchedAtMillis ?: 0L
    }.thenBy { it.first })
    for ((key, owners) in forecastRequests.take(16)) {
        try {
            // Recheck permission immediately before sending coordinates. A fixed-location
            // consumer at the same coordinates remains a valid independent owner.
            val permittedOwners = owners.filter { owner ->
                owner.requirement.settings.weatherLocationMode != WeatherLocationMode.Current || hasLocationPermission()
            }
            if (permittedOwners.isEmpty()) throw SecurityException(LOCATION_PERMISSION_DENIED_MESSAGE)
            val point = permittedOwners.first()
            if (point.requirement.settings.weatherForecastEnabled.not()) throw CancellationException("Forecast opt-in changed")
            val forecast = fetchForecast(point.target.latitude, point.target.longitude)
            require(com.tksapec.ywidget.data.isValidWeatherForecast(forecast))
            completedOwnerTokens += owners.map { it.requirement.token }
            updatedResults[key] = SharedWeatherResultRecord(
                requestKey = key,
                fetchedAtMillis = forecast.fetchedAtMillis,
                forecast = forecast,
                forecastAttemptAtMillis = fetchCompletedAtMillis(),
                forecastRetryPending = false,
            )
        } catch (error: CancellationException) {
            withContext(NonCancellable) { preferences.clearSharedWeatherRefreshing(expectedGeneration) }
            throw error
        } catch (error: Exception) {
            val message = userFacingWeatherErrorMessage(error)
            forecastErrors[key] = message
            val old = oldResults[key]
            val retryAllowed = isTransientFailure(error) && shouldRetryTransientFailure(true, runAttemptCount)
            forecastErrors[key] = message
            updatedResults[key] = (old ?: SharedWeatherResultRecord(key)).copy(
                lastError = message,
                refreshing = false,
                refreshGeneration = null,
                forecastAttemptAtMillis = fetchCompletedAtMillis(),
                forecastRetryPending = retryAllowed,
            )
            if (retryAllowed) {
                retry = true
                retryOwnerTokens += owners.map { it.requirement.token }
            }
        }
    }
    val forecastBindings = updatedBindings.map { binding ->
        val owner = resolved.firstOrNull {
            it.requirement.appWidgetId == binding.appWidgetId && it.requirement.incarnation == binding.incarnation &&
                it.requirement.revision == binding.configRevision
        } ?: return@map binding
        val key = owner.takeIf { it.requirement.settings.weatherForecastEnabled }
            ?.let { weatherForecastRequestKey(it.target.latitude, it.target.longitude) }
        binding.copy(
            forecastRequestKey = key,
            forecastError = key?.let(forecastErrors::get),
        )
    }
    val saved = preferences.saveSharedWeatherCache(updatedResults.values.toList(), forecastBindings, expectedGeneration)
    if (!saved && preferences.currentSettings().refreshGeneration == expectedGeneration) {
        failed++
        preferences.clearSharedWeatherRefreshing(expectedGeneration)
    }
    val deferredForecastOwnerTokens = forecastRequests.drop(16).flatMapTo(mutableSetOf()) { (_, owners) ->
        owners.map { it.requirement.token }
    }
    val durableTerminalOwnerTokens = completedWeatherOwnersForManualProgress(
        completedOwnerTokens - deferredForecastOwnerTokens,
        retryOwnerTokens + deferredForecastOwnerTokens,
        saved,
    )
    val completedManualRequestIds = forcedManual.filter { request ->
        manualRequestOwnerToken(request, request.appWidgetId?.let(settingsById::get), commonSettings) in durableTerminalOwnerTokens
    }.mapTo(mutableSetOf()) { it.requestId }
    return WeatherRefreshSummary(
        successCount = successful,
        failureCount = failed,
        retry = retry,
        completedOwnerTokens = durableTerminalOwnerTokens,
        completedManualRequestIds = completedManualRequestIds,
    )
}

private data class ResolvedWeatherRequirement(
    val requirement: WeatherOwnerRequirement,
    val requestKey: String,
    val target: WeatherTarget,
    val lastAttemptAtMillis: Long,
)

internal data class WeatherRefreshSummary(
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val retry: Boolean = false,
    val completedOwnerTokens: Set<String> = emptySet(),
    val completedManualRequestIds: Set<String> = emptySet(),
)

internal fun manualRequestOwnerToken(
    request: com.tksapec.ywidget.data.ManualRefreshRequest,
    settings: WidgetSettings? = null,
    commonSettings: WidgetSettings? = null,
): String = if (request.appWidgetId == null || settings?.personalizationEnabled != true ||
    commonSettings != null && com.tksapec.ywidget.data.settingsUseCommonWeatherCache(commonSettings, settings)) "common"
else "widget:${request.appWidgetId}:${request.incarnation}"

internal fun completedWeatherOwnersForManualProgress(
    terminalOwnerTokens: Set<String>,
    retryOwnerTokens: Set<String>,
    cacheSaved: Boolean,
): Set<String> = if (cacheSaved) terminalOwnerTokens - retryOwnerTokens else emptySet()

internal fun shouldForceWeatherDemand(
    runAttemptCount: Int,
    previous: com.tksapec.ywidget.data.SharedWeatherResultRecord?,
): Boolean = runAttemptCount <= 0 || previous == null || previous.retryPending

internal fun shouldForceForecastDemand(
    runAttemptCount: Int,
    previous: com.tksapec.ywidget.data.SharedWeatherResultRecord?,
): Boolean = runAttemptCount <= 0 || previous == null || previous.forecastRetryPending

private fun normalizeGeocodeQuery(value: String): String =
    Normalizer.normalize(value.trim(), Normalizer.Form.NFKC).split(Regex("\\s+")).filter(String::isNotBlank)
        .joinToString(" ").lowercase(Locale.ROOT)

internal fun selectCurrentWeatherTarget(
    locationPermissionGranted: Boolean,
    currentTarget: WeatherTarget?,
    settings: WidgetSettings,
    now: Long,
): WeatherTarget {
    if (!locationPermissionGranted) error(LOCATION_PERMISSION_DENIED_MESSAGE)
    currentTarget?.let { return it }
    if (settings.hasFreshCachedCurrentLocation(now)) {
        return WeatherTarget(
            settings.lastCurrentLatitude!!,
            settings.lastCurrentLongitude!!,
            settings.lastCurrentLocationLabel,
        )
    }
    error(CURRENT_LOCATION_UNAVAILABLE_MESSAGE)
}

internal fun terminalManualNewsCategories(
    requested: Set<NewsCategory>,
    retryable: Set<NewsCategory>,
    runAttemptCount: Int,
): Set<NewsCategory> {
    val stillRetrying = retryable.takeIf { shouldRetryTransientFailure(it.isNotEmpty(), runAttemptCount) }.orEmpty()
    return requested - stillRetrying
}
