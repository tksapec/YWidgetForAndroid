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
import com.tksapec.ywidget.data.NewsCategoryFetchUpdate
import com.tksapec.ywidget.data.planSharedNewsCategories
import com.tksapec.ywidget.widget.YWidgetReceiver
import com.tksapec.ywidget.data.classifyNewsRefresh
import com.tksapec.ywidget.data.freshLocationTimestampOrNull
import com.tksapec.ywidget.data.hasFreshCachedCurrentLocation
import com.tksapec.ywidget.data.hasInterruptedRefreshAttempt
import com.tksapec.ywidget.data.hasStaleRefreshState
import com.tksapec.ywidget.data.isRefreshDue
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
        val baseRequestPlan = planRefreshRequests(
            initialSettings,
            System.currentTimeMillis(),
            dueOnly = refreshDueOnly,
            retryAttempt = runAttemptCount > 0,
        )
        val targetWidgetId = inputData.getInt(TARGET_WIDGET_ID_INPUT_KEY, INVALID_WIDGET_ID)
        val profiles = applicationContext.widgetNewsProfiles()
            .let { all -> if (targetWidgetId > 0) all.filter { it.appWidgetId == targetWidgetId } else all }
        val categoryCache = preferences.currentNewsCategoryCache()
        val sharedCategories = planSharedNewsCategories(
            profiles = profiles,
            cache = categoryCache.envelope,
            legacyRetryCategories = initialSettings.pendingNewsRetryCategories,
            nowMillis = System.currentTimeMillis(),
            intervalMinutes = initialSettings.updateIntervalMinutes,
            dueOnly = refreshDueOnly,
            retryAttempt = runAttemptCount > 0,
            interruptedLegacyRefresh = initialSettings.newsRefreshing,
        )
        val requestPlan = baseRequestPlan.copy(
            news = sharedCategories.isNotEmpty(),
            newsCategories = sharedCategories,
        )
        if (!requestPlan.hasRequests) {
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
                        val saved = preferences.saveNewsCategoryResults(updateByCategory, expectedGeneration)
                        if (saved) {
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
                    preferences.updateWeatherRefreshing(true, expectedGeneration)
                    if (shouldRedrawWhenWeatherRefreshStarts(settings)) {
                        safeUpdateAll(applicationContext)
                    }
                    try {
                        val target = resolveWeatherTarget(
                            settings = settings,
                            preferences = preferences,
                            expectedGeneration = expectedGeneration,
                        )
                        try {
                            val weather = kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
                                WeatherClient().fetch(target.latitude, target.longitude)
                            }
                            preferences.saveWeather(
                                code = weather.code,
                                temperatureCelsius = weather.temperatureCelsius,
                                locationLabel = target.label,
                                updatedAtMillis = System.currentTimeMillis(),
                                expectedGeneration = expectedGeneration,
                                retryWeather = false,
                            )
                            logRefreshState("after saveWeather", preferences)
                            safeUpdateAll(applicationContext)
                            weatherHandled = true
                            successfulServiceCount++
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            preferences.saveWeatherError(
                                message = userFacingWeatherErrorMessage(error),
                                expectedGeneration = expectedGeneration,
                                retryWeather = isTransientFailure(error) &&
                                    shouldRetryTransientFailure(true, runAttemptCount),
                            )
                            logRefreshState("after saveWeatherError", preferences)
                            safeUpdateAll(applicationContext)
                            weatherHandled = true
                            failedServiceCount++
                            retryWeather = isTransientFailure(error)
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        preferences.saveWeatherError(
                            message = userFacingWeatherErrorMessage(error),
                            expectedGeneration = expectedGeneration,
                            retryWeather = isTransientFailure(error) &&
                                shouldRetryTransientFailure(true, runAttemptCount),
                        )
                        logRefreshState("after saveWeatherTargetError", preferences)
                        safeUpdateAll(applicationContext)
                        weatherHandled = true
                        failedServiceCount++
                        retryWeather = isTransientFailure(error)
                    }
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
            if (ownsRefreshState) {
                withContext(NonCancellable) {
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
                }
            }
        }

        return result
    }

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
            WeatherLocationMode.Fixed -> resolveFixedLocation(settings, preferences, expectedGeneration)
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
        preferences.saveFixedLocation(
            query = query,
            latitude = address.latitude,
            longitude = address.longitude,
            label = label,
            expectedGeneration = expectedGeneration,
        )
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
        private const val INVALID_WIDGET_ID = -1
        private val enqueueCoordinator = RefreshEnqueueCoordinator()

        suspend fun enqueueImmediateByUser(context: Context) {
            enqueueCoordinator.runSerialized {
                val preferences = WidgetPreferences(context)
                val refreshGeneration = preferences.updateRefreshQueued(true, clearPreviousRetryTargets = true)
                try {
                    enqueueImmediate(context, userEnqueuePolicy(), refreshGeneration)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    preferences.clearRefreshQueuedIfGeneration(refreshGeneration)
                    throw error
                }
            }
        }

        suspend fun enqueueImmediateForWidget(context: Context, appWidgetId: Int) {
            enqueueCoordinator.runSerialized {
                val preferences = WidgetPreferences(context)
                val refreshGeneration = preferences.updateRefreshQueued(true, clearPreviousRetryTargets = true)
                try {
                    enqueueImmediate(context, userEnqueuePolicy(), refreshGeneration, targetWidgetId = appWidgetId)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    preferences.clearRefreshQueuedIfGeneration(refreshGeneration)
                    throw error
                }
            }
        }

        internal fun userEnqueuePolicy(): ExistingWorkPolicy = ExistingWorkPolicy.REPLACE

        private suspend fun enqueueImmediate(
            context: Context,
            existingWorkPolicy: ExistingWorkPolicy,
            refreshGeneration: Long,
            dueOnly: Boolean = false,
            targetWidgetId: Int = INVALID_WIDGET_ID,
        ) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setInputData(
                    workDataOf(
                        REFRESH_GENERATION_INPUT_KEY to refreshGeneration,
                        REFRESH_DUE_ONLY_INPUT_KEY to dueOnly,
                        TARGET_WIDGET_ID_INPUT_KEY to targetWidgetId,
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
                if (settings.isRefreshDue(now)) {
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

        internal fun periodicEnqueuePolicy(settings: WidgetSettings, now: Long): ExistingWorkPolicy {
            return if (settings.hasStaleRefreshState(now)) {
                ExistingWorkPolicy.REPLACE
            } else {
                ExistingWorkPolicy.KEEP
            }
        }

        suspend fun schedulePeriodicFromSettings(context: Context) {
            val settings = WidgetPreferences(context).currentSettings()
            schedulePeriodic(context, settings.updateIntervalMinutes)
        }

        fun schedulePeriodic(context: Context, intervalMinutes: Long) {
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
            )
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

private suspend fun Context.widgetNewsProfiles() = WidgetPreferences(this).widgetNewsProfiles(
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
