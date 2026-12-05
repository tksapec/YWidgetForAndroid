package com.tksapec.ywidget.work

import android.Manifest
import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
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
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.tksapec.ywidget.BuildConfig
import com.tksapec.ywidget.data.RAIN_CENTER_PROBE_ID
import com.tksapec.ywidget.data.RainAlertWriteGuard
import com.tksapec.ywidget.data.SharedRainAcquisitionCoordinator
import com.tksapec.ywidget.data.RainFetchDemand
import com.tksapec.ywidget.data.RainObservation
import com.tksapec.ywidget.data.RainObservationType
import com.tksapec.ywidget.data.WeatherLocationMode
import com.tksapec.ywidget.data.WidgetPreferences
import com.tksapec.ywidget.data.WidgetSettings
import com.tksapec.ywidget.data.settingsUseCommonRainCache
import com.tksapec.ywidget.data.ManualRefreshRequest
import com.tksapec.ywidget.data.buildRainProbePoints
import com.tksapec.ywidget.data.evaluateRainAlert
import com.tksapec.ywidget.data.freshLocationTimestampOrNull
import com.tksapec.ywidget.data.shouldRetryTransientFailure
import com.tksapec.ywidget.data.rainRequestKey
import com.tksapec.ywidget.network.YahooRainClient
import com.tksapec.ywidget.network.YahooRainHttpException
import com.tksapec.ywidget.network.YahooRainParseException
import com.tksapec.ywidget.network.isTransientNetworkFailure
import com.tksapec.ywidget.widget.YWidgetReceiver
import com.tksapec.ywidget.widget.safeUpdateAll
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun commonRainScopeToken(revision: Long): String = "common|$revision"

internal fun commonRainScopeMatches(scopes: Set<String>, revision: Long): Boolean =
    "common" in scopes || commonRainScopeToken(revision) in scopes

internal fun manualRainScopeToken(request: ManualRefreshRequest): String = request.rainScopeToken ?: request.appWidgetId?.let { id ->
    "$id|${request.incarnation}|${request.configRevision}"
} ?: commonRainScopeToken(request.configRevision)

internal fun rainOwnerScopeToken(widgetId: Int?, incarnation: String?, revision: Long): String =
    widgetId?.let { "$it|$incarnation|$revision" } ?: commonRainScopeToken(revision)

internal fun shouldBlockRainFetchForLocationPermission(
    requestKey: String,
    currentLocationKeys: Set<String>,
    fixedLocationKeys: Set<String>,
    permissionGranted: Boolean,
): Boolean = !permissionGranted && requestKey in currentLocationKeys && requestKey !in fixedLocationKeys

internal fun isCommonEffectiveRainOwner(settings: WidgetSettings, common: WidgetSettings): Boolean =
    settingsUseCommonRainCache(common, settings)

internal fun isCommonRainConsumer(settings: WidgetSettings, common: WidgetSettings): Boolean =
    !settings.personalizationEnabled || isCommonEffectiveRainOwner(settings, common)

internal fun manualRainDemandForce(
    forceRequested: Boolean,
    runAttemptCount: Int,
    previous: com.tksapec.ywidget.data.SharedRainRecord?,
): Boolean = (forceRequested && runAttemptCount == 0) || (runAttemptCount > 0 && previous?.retryPending == true)

internal fun manualRainDemandSuppressRetry(
    forceRequested: Boolean,
    runAttemptCount: Int,
    previous: com.tksapec.ywidget.data.SharedRainRecord?,
): Boolean = forceRequested && runAttemptCount > 0 && previous?.lastError != null && previous.retryPending != true

internal data class RainRefreshExecutionResult(
    val saved: Boolean,
    val transientFailure: Boolean,
    val fetchedKeys: Set<String>,
    val deferredKeys: Set<String>,
    val freshKeys: Set<String>,
    val bindings: List<com.tksapec.ywidget.data.SharedRainBinding>,
    val terminalOwnerTokens: Set<String>,
    val retryOwnerTokens: Set<String>,
    val deferredOwnerTokens: Set<String>,
)

internal fun terminalManualRainRequestIds(
    requests: List<ManualRefreshRequest>,
    terminalOwnerTokens: Set<String>,
): Set<String> = requests.filter { manualRainScopeToken(it) in terminalOwnerTokens }
    .mapTo(mutableSetOf()) { it.requestId }

/** Production refresh pipeline shared by RainAlertWorker and DataStore-backed JVM integration tests. */
internal suspend fun executeRainRefresh(
    preferences: WidgetPreferences,
    demands: List<RainFetchDemand>,
    bindings: List<com.tksapec.ywidget.data.SharedRainBinding>,
    existingRecords: List<com.tksapec.ywidget.data.SharedRainRecord>,
    generation: Long,
    nowMillis: Long,
    fetch: suspend (Double, Double) -> com.tksapec.ywidget.data.RainAlertState,
    isTransientFailure: (Throwable) -> Boolean,
    safeErrorMessage: (Throwable) -> String,
    unresolvedOwnerTokens: Set<String> = emptySet(),
    coordinator: SharedRainAcquisitionCoordinator = SharedRainAcquisitionCoordinator(),
): RainRefreshExecutionResult {
    val plan = coordinator.plan(demands, nowMillis)
    val selectedKeys = plan.due.mapTo(mutableSetOf()) { it.requestKey }
    val existingByKey = existingRecords.associateBy { it.requestKey }
    val selectedBindings = bindings.map { binding ->
        if (binding.requestKey in selectedKeys) binding.copy(refreshing = true, refreshGeneration = generation)
        else binding.copy(refreshing = false, refreshGeneration = null, retryPending = false)
    }
    val cached = preferences.currentSharedRainCache().envelope
    val markedRecords = (plan.due.map { demand ->
        (existingByKey[demand.requestKey]
            ?: com.tksapec.ywidget.data.SharedRainRecord(demand.requestKey, com.tksapec.ywidget.data.RainAlertLevel.None.name))
            .copy(refreshing = true, refreshGeneration = generation)
    } + plan.fresh.mapNotNull { demand -> existingByKey[demand.requestKey] } +
        plan.deferred.mapNotNull { demand -> existingByKey[demand.requestKey] })
    val allBindings = (cached.bindings.filterNot { old -> bindings.any { it.appWidgetId == old.appWidgetId && it.incarnation == old.incarnation && it.configRevision == old.configRevision } } + selectedBindings)
    if (!preferences.saveSharedRainCache(markedRecords, allBindings, generation)) {
        preferences.clearSharedRainRefreshing(generation)
        return RainRefreshExecutionResult(false, false, emptySet(), plan.deferred.mapTo(mutableSetOf()) { it.requestKey },
            plan.fresh.mapTo(mutableSetOf()) { it.requestKey }, selectedBindings, emptySet(), emptySet(), emptySet())
    }
    val outcomes = try {
        coordinator.fetchDue(plan.due, nowMillis, minimumIntervalMillis = 1L, fetch = fetch)
    } catch (error: CancellationException) {
        withContext(NonCancellable) { preferences.clearSharedRainRefreshing(generation) }
        throw error
    } catch (error: Exception) {
        withContext(NonCancellable) { preferences.clearSharedRainRefreshing(generation) }
        throw error
    }
    var transient = false
    val outcomeKeys = outcomes.mapTo(mutableSetOf()) { it.requestKey }
    val terminalOwnerTokens = plan.fresh.mapTo(mutableSetOf()) { it.ownerToken }
    val retryOwnerTokens = mutableSetOf<String>()
    val deferredOwnerTokens = plan.deferred.mapTo(mutableSetOf()) { it.ownerToken }
    val records = markedRecords.filter { it.requestKey !in selectedKeys } + outcomes.map { outcome ->
        val old = existingByKey[outcome.requestKey]
            ?: com.tksapec.ywidget.data.SharedRainRecord(outcome.requestKey, com.tksapec.ywidget.data.RainAlertLevel.None.name)
        if (outcome.failure != null) {
            val retry = isTransientFailure(outcome.failure)
            transient = transient || retry
            if (retry) retryOwnerTokens += outcome.owners else terminalOwnerTokens += outcome.owners
            old.copy(lastAttemptAtMillis = nowMillis, lastError = safeErrorMessage(outcome.failure), retryPending = retry,
                refreshing = false, refreshGeneration = null)
        } else {
            terminalOwnerTokens += outcome.owners
            val alert = outcome.value ?: com.tksapec.ywidget.data.RainAlertState(
                com.tksapec.ywidget.data.RainAlertLevel.None, updatedAtMillis = nowMillis)
            com.tksapec.ywidget.data.SharedRainRecord(outcome.requestKey, alert.level.name,
                alert.minutesUntilRain, alert.rainAtMillis, alert.rainfallMmPerHour,
                alert.nearbyOnly, alert.updatedAtMillis, lastAttemptAtMillis = nowMillis,
                timeline = alert.timeline,
                predictedStartAtMillis = alert.predictedStartAtMillis,
                predictedEndAtMillis = alert.predictedEndAtMillis,
                nearbyRainForecast = alert.nearbyRainForecast,
            )
        }
    }
    val finalBindings = allBindings.map { binding ->
        if (binding.requestKey !in selectedKeys) binding
        else binding.copy(refreshing = false, refreshGeneration = null)
    }
    val saved = preferences.saveSharedRainCache(records, finalBindings, generation)
    if (!saved) preferences.clearSharedRainRefreshing(generation)
    if (saved) terminalOwnerTokens += unresolvedOwnerTokens
    return RainRefreshExecutionResult(
        saved = saved,
        transientFailure = transient,
        fetchedKeys = outcomeKeys,
        deferredKeys = plan.deferred.mapTo(mutableSetOf()) { it.requestKey },
        freshKeys = plan.fresh.mapTo(mutableSetOf()) { it.requestKey },
        bindings = finalBindings,
        terminalOwnerTokens = if (saved) terminalOwnerTokens - retryOwnerTokens - deferredOwnerTokens else emptySet(),
        retryOwnerTokens = if (saved) retryOwnerTokens else emptySet(),
        deferredOwnerTokens = if (saved) deferredOwnerTokens else emptySet(),
    )
}

internal val rainAlertExecutionMutex = Mutex()
private val rainAlertScheduleCoordinator = RainAlertScheduleCoordinator()

class RainAlertWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = rainAlertExecutionMutex.withLock {
        doWorkSerialized()
    }

    private suspend fun doWorkSerialized(): Result {
        val preferences = WidgetPreferences(applicationContext)
        val manager = AppWidgetManager.getInstance(applicationContext)
        val component = ComponentName(applicationContext, YWidgetReceiver::class.java)
        val liveIds = manager.getAppWidgetIds(component).toSet()
        if (liveIds.isEmpty()) {
            preferences.completeManualRainRequests(inputData.getStringArray(MANUAL_REQUEST_IDS_INPUT_KEY)?.toSet().orEmpty())
            preferences.clearRainAlert()
            return Result.success()
        }

        val clientId = BuildConfig.YAHOO_CLIENT_ID.trim()
        val common = preferences.currentSettings()
        val inputManualRequestIds = inputData.getStringArray(MANUAL_REQUEST_IDS_INPUT_KEY)?.toSet().orEmpty()
        if (clientId.isBlank()) {
            preferences.completeManualRainRequests(inputManualRequestIds)
            if (common.rainAlertEnabled) preferences.saveRainAlertError(CLIENT_ID_MISSING_MESSAGE)
            safeUpdateAll(applicationContext)
            return Result.failure()
        }

        return try {
            val owners = mutableListOf<RainOwnerRequirement>()
            val queuedManualRequests = if (inputManualRequestIds.isEmpty()) emptyList() else {
                preferences.currentManualRefreshRequests().envelope.requests.filter { it.requestId in inputManualRequestIds && it.rainAlert }
            }
            val commonRevision = preferences.effectiveCommonRainRevision(common)
            val currentManualRequests = queuedManualRequests.filter { request ->
                val id = request.appWidgetId ?: return@filter manualRainScopeToken(request) == commonRainScopeToken(commonRevision)
                if (id !in liveIds) return@filter false
                val current = preferences.currentSettingsForWidget(id)
                if (current.widgetInstanceIncarnation != request.incarnation) return@filter false
                val expected = if (isCommonEffectiveRainOwner(current, common)) commonRainScopeToken(commonRevision)
                    else rainOwnerScopeToken(id, current.widgetInstanceIncarnation, preferences.effectiveRainBindingRevision(current))
                manualRainScopeToken(request) == expected
            }
            val staleManualRequestIds = queuedManualRequests.map { it.requestId }.toSet() - currentManualRequests.map { it.requestId }.toSet()
            if (staleManualRequestIds.isNotEmpty()) preferences.completeManualRainRequests(staleManualRequestIds)
            val activeManualRequestIds = currentManualRequests.mapTo(mutableSetOf()) { it.requestId }
            if (inputManualRequestIds.isNotEmpty() && activeManualRequestIds.isEmpty()) return Result.success()
            val inputScopes = inputData.getStringArray(SCOPES_INPUT_KEY)?.toSet().orEmpty()
            val requestedScopes = if (inputManualRequestIds.isEmpty()) inputScopes else {
                inputScopes intersect currentManualRequests.mapTo(mutableSetOf(), ::manualRainScopeToken)
            }
            val scopedRun = inputScopes.isNotEmpty() || inputManualRequestIds.isNotEmpty()
            val widgetSettings = liveIds.sorted().map { id -> id to preferences.currentSettingsForWidget(id) }
            val hasCommonRainConsumer = widgetSettings.any { (_, settings) -> isCommonRainConsumer(settings, common) }
            val commonScopeRequested = commonRainScopeMatches(requestedScopes, commonRevision)
            val personalizedCommonScopeRequested = scopedRun && widgetSettings.any { (id, settings) ->
                val token = rainOwnerScopeToken(id, settings.widgetInstanceIncarnation, preferences.effectiveRainBindingRevision(settings))
                token in requestedScopes && settings.personalizationEnabled && isCommonEffectiveRainOwner(settings, common)
            }
            val commonRequested = commonScopeRequested || personalizedCommonScopeRequested
            if ((!scopedRun || commonRequested) &&
                (hasCommonRainConsumer || scopedRun && commonRequested) && isRainAlertConfigured(common)) {
                owners += RainOwnerRequirement(null, null, commonRevision, common)
            }
            widgetSettings.forEach { (id, settings) ->
                val token = rainOwnerScopeToken(
                    id, settings.widgetInstanceIncarnation, preferences.effectiveRainBindingRevision(settings),
                )
                if (!scopedRun || token in requestedScopes) {
                    val owner = if (settings.personalizationEnabled && !isCommonEffectiveRainOwner(settings, common) && isRainAlertConfigured(settings)) {
                        RainOwnerRequirement(id, settings.widgetInstanceIncarnation, settings.widgetConfigRevision, settings)
                    } else if (!settings.personalizationEnabled && isRainAlertConfigured(common) && scopedRun && commonRequested) {
                        RainOwnerRequirement(null, null, commonRevision, common)
                    } else null
                    owner?.let(owners::add)
                }
            }
            val distinctOwners = owners.distinctBy { listOf(it.widgetId, it.incarnation, it.revision) }
            if (distinctOwners.isEmpty()) {
                if (activeManualRequestIds.isNotEmpty()) preferences.completeManualRainRequests(activeManualRequestIds)
                if (!scopedRun) preferences.clearRainAlert()
                safeUpdateAll(applicationContext)
                return Result.success()
            }

            val currentNeeded = distinctOwners.any { it.settings.weatherLocationMode == WeatherLocationMode.Current }
            val currentTarget = if (currentNeeded && hasLocationPermission()) resolveLiveCurrentTarget() else null
            val existing = preferences.currentSharedRainCache().envelope
            val bindings = mutableListOf<com.tksapec.ywidget.data.SharedRainBinding>()
            val demands = mutableListOf<com.tksapec.ywidget.data.RainFetchDemand>()
            val unresolvedOwnerTokens = mutableSetOf<String>()
            val currentRequestedKeys = mutableSetOf<String>()
            val fixedRequestedKeys = mutableSetOf<String>()
            val fixedTargets = mutableMapOf<String, RainTarget?>()
            distinctOwners.forEachIndexed { index, owner ->
                val settings = owner.settings
                val target = when (settings.weatherLocationMode) {
                    WeatherLocationMode.Current -> selectRainTarget(
                        settings, currentTarget, System.currentTimeMillis(), hasLocationPermission(),
                    )
                    WeatherLocationMode.Fixed -> {
                        val latitude = settings.fixedLatitude
                        val longitude = settings.fixedLongitude
                        if (latitude != null && longitude != null) RainTarget(latitude, longitude)
                        else settings.fixedLocationQuery.trim().takeIf { it.isNotBlank() }?.let { query ->
                            if (fixedTargets.containsKey(query)) fixedTargets[query]
                            else withTimeoutOrNull(GEOCODE_TIMEOUT_MILLIS) { geocodeLocationName(query) }
                                ?.let { address -> RainTarget(address.latitude, address.longitude) }
                                .also { fixedTargets[query] = it }
                        }
                    }
                    WeatherLocationMode.Disabled -> null
                }
                val key = target?.let { rainRequestKey(it.latitude, it.longitude) }
                val unresolved = if (target == null) LOCATION_UNAVAILABLE_MESSAGE else null
                val ownerScopeToken = rainOwnerScopeToken(
                    owner.widgetId,
                    owner.incarnation,
                    if (owner.widgetId == null) owner.revision else preferences.effectiveRainBindingRevision(settings),
                )
                if (unresolved != null) unresolvedOwnerTokens += ownerScopeToken
                bindings += com.tksapec.ywidget.data.SharedRainBinding(
                    owner.widgetId, owner.incarnation, owner.revision, key,
                    effectiveSettingsFingerprint = preferences.effectiveRainSettingsFingerprint(settings),
                    unresolvedError = unresolved,
                )
                if (target != null && key != null) {
                    if (settings.weatherLocationMode == WeatherLocationMode.Current) currentRequestedKeys += key
                    if (settings.weatherLocationMode == WeatherLocationMode.Fixed) fixedRequestedKeys += key
                    val previous = existing.records.firstOrNull { it.requestKey == key }
                    val last = previous?.lastAttemptAtMillis?.takeIf { it > 0L } ?: previous?.updatedAtMillis ?: 0L
                    demands += com.tksapec.ywidget.data.RainFetchDemand(
                        ownerScopeToken, key, target.latitude, target.longitude, last,
                        force = manualRainDemandForce(
                            forceRequested = inputData.getBoolean(FORCE_INPUT_KEY, false),
                            runAttemptCount = runAttemptCount,
                            previous = previous,
                        ),
                        suppressManualRetry = manualRainDemandSuppressRetry(
                            forceRequested = inputData.getBoolean(FORCE_INPUT_KEY, false),
                            runAttemptCount = runAttemptCount,
                            previous = previous,
                        ),
                    )
                }
            }

            val generation = common.rainAlertGeneration
            val workerResult = executeRainRefresh(
                preferences = preferences,
                demands = demands,
                bindings = bindings,
                existingRecords = existing.records,
                generation = generation,
                nowMillis = System.currentTimeMillis(),
                fetch = { lat, lon ->
                    if (shouldBlockRainFetchForLocationPermission(
                            rainRequestKey(lat, lon), currentRequestedKeys, fixedRequestedKeys, hasLocationPermission(),
                        )) {
                        throw SecurityException("Location permission revoked")
                    }
                    val observations = runInterruptibleNetworkCall {
                        YahooRainClient(clientId).fetch(buildRainProbePoints(lat, lon))
                    }
                    val evaluatedAt = System.currentTimeMillis()
                    if (!isRainObservationTimelineUsable(observations, evaluatedAt)) {
                        throw YahooRainParseException("Yahoo rain observation timestamp is stale or invalid")
                    }
                    evaluateRainAlert(observations, evaluatedAt)
                },
                isTransientFailure = { error -> isTransientRainFailure(error) && shouldRetryTransientFailure(true, runAttemptCount) },
                safeErrorMessage = ::safeRainAlertErrorMessage,
                    unresolvedOwnerTokens = unresolvedOwnerTokens,
            )
            if (!workerResult.saved) {
                val retryAllowed = shouldRetryTransientFailure(true, runAttemptCount)
                if (!retryAllowed && activeManualRequestIds.isNotEmpty()) {
                    preferences.markManualRainRequestsScheduled(activeManualRequestIds, expectedGeneration = null, scheduled = false)
                }
                return if (retryAllowed) Result.retry() else Result.failure()
            }
            val nowLive = manager.getAppWidgetIds(component).toSet()
            if (!preferences.saveSharedRainCache(emptyList(), workerResult.bindings.filter { binding ->
                val id = binding.appWidgetId ?: return@filter true
                if (id !in nowLive) return@filter false
                val settings = preferences.currentSettingsForWidget(id)
                settings.widgetInstanceIncarnation == binding.incarnation && settings.widgetConfigRevision == binding.configRevision
            }, generation)) {
                preferences.clearSharedRainRefreshing(generation)
                val retryAllowed = shouldRetryTransientFailure(true, runAttemptCount)
                if (!retryAllowed && activeManualRequestIds.isNotEmpty()) {
                    preferences.markManualRainRequestsScheduled(activeManualRequestIds, expectedGeneration = null, scheduled = false)
                }
                return if (retryAllowed) Result.retry() else Result.failure()
            }

            val expiries = preferences.currentSharedRainCache().envelope.records.mapNotNull { record ->
                val state = com.tksapec.ywidget.data.RainAlertState(
                    com.tksapec.ywidget.data.RainAlertLevel.fromName(record.level), record.minutesUntilRain,
                    record.rainAtMillis, record.rainfallMmPerHour, record.nearbyOnly, record.updatedAtMillis,
                )
                com.tksapec.ywidget.data.rainAlertExpiryAtMillis(state)
            }
            if (expiries.isEmpty()) RainAlertExpiryWorker.cancel(applicationContext)
            else RainAlertExpiryWorker.scheduleAt(applicationContext, expiries.min())
            safeUpdateAll(applicationContext)
            val terminalManualIds = terminalManualRainRequestIds(currentManualRequests, workerResult.terminalOwnerTokens)
            if (!preferences.completeManualRainRequests(terminalManualIds)) {
                val retryAllowed = shouldRetryTransientFailure(true, runAttemptCount)
                if (!retryAllowed && activeManualRequestIds.isNotEmpty()) {
                    preferences.markManualRainRequestsScheduled(activeManualRequestIds, expectedGeneration = null, scheduled = false)
                }
                return if (retryAllowed) Result.retry() else Result.failure()
            }
            val deferredManualIds = terminalManualRainRequestIds(currentManualRequests, workerResult.deferredOwnerTokens)
            val deferredManualRequests = currentManualRequests.filter { it.requestId in deferredManualIds }
            if (deferredManualRequests.isNotEmpty() && !enqueueManualRequests(applicationContext, deferredManualRequests, includeScheduled = true)) {
                preferences.markManualRainRequestsScheduled(
                    deferredManualRequests.mapTo(mutableSetOf()) { it.requestId }, expectedGeneration = null, scheduled = false,
                )
            }
            if (workerResult.transientFailure && shouldRetryTransientFailure(true, runAttemptCount)) Result.retry()
            else Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Yahoo rain refresh failed (${error.javaClass.simpleName})")
            if (error is YahooRainHttpException && !isTransientRainFailure(error)) cancelPolling(applicationContext)
            safeUpdateAll(applicationContext)
            val retryAllowed = shouldRetryTransientFailure(isTransientRainFailure(error), runAttemptCount)
            if (!retryAllowed && inputManualRequestIds.isNotEmpty()) {
                preferences.markManualRainRequestsScheduled(inputManualRequestIds, expectedGeneration = null, scheduled = false)
            }
            if (retryAllowed) Result.retry() else Result.failure()
        }
    }

    private data class RainOwnerRequirement(
        val widgetId: Int?,
        val incarnation: String?,
        val revision: Long,
        val settings: WidgetSettings,
    )

    private suspend fun resolveGuardedRainTarget(
        settings: WidgetSettings,
        preferences: WidgetPreferences,
    ): GuardedRainTarget? {
        return when (settings.weatherLocationMode) {
            WeatherLocationMode.Current -> resolveGuardedCurrentTarget(settings, preferences)
            WeatherLocationMode.Fixed -> {
                val target = selectRainTarget(
                    settings = settings,
                    currentTarget = null,
                    now = System.currentTimeMillis(),
                ) ?: resolveFixedRainTarget(settings, preferences)
                target?.let {
                    GuardedRainTarget(
                        target = it,
                        guard = RainAlertWriteGuard(settings.rainAlertGeneration),
                    )
                }
            }
            WeatherLocationMode.Disabled -> null
        }
    }

    private suspend fun resolveGuardedCurrentTarget(
        settings: WidgetSettings,
        preferences: WidgetPreferences,
    ): GuardedRainTarget? {
        if (!hasLocationPermission()) return null
        val live = resolveLiveCurrentTarget()
        if (!hasLocationPermission()) return null
        val latest = preferences.currentSettings()
        if (latest.rainAlertGeneration != settings.rainAlertGeneration) return null
        val target = selectRainTarget(
            settings = latest,
            currentTarget = live,
            now = System.currentTimeMillis(),
            currentLocationPermissionGranted = true,
        ) ?: return null
        val capturedAt = target.locationAtMillis ?: return null
        return GuardedRainTarget(
            target = target,
            guard = RainAlertWriteGuard(
                expectedRainGeneration = latest.rainAlertGeneration,
                expectedCurrentLatitude = target.latitude,
                expectedCurrentLongitude = target.longitude,
                expectedCurrentLocationAtMillis = capturedAt,
            ),
        )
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

    @SuppressLint("MissingPermission")
    private suspend fun resolveLiveCurrentTarget(): RainTarget? {
        if (!hasLocationPermission()) return null
        val client = LocationServices.getFusedLocationProviderClient(applicationContext)
        val location = try {
            withTimeoutOrNull(CURRENT_LOCATION_TOTAL_TIMEOUT_MILLIS) {
                val lastLocation = withTimeoutOrNull(LAST_LOCATION_TIMEOUT_MILLIS) {
                    client.lastLocation.await()
                }?.takeIf { location ->
                    freshLocationTimestampOrNull(
                        locationTimestampMillis = location.time,
                        nowMillis = System.currentTimeMillis(),
                        maxAgeMillis = RAIN_CURRENT_LOCATION_MAX_AGE_MILLIS,
                    ) != null
                }
                lastLocation ?: run {
                    val cancellationTokenSource = CancellationTokenSource()
                    try {
                        withTimeoutOrNull(CURRENT_LOCATION_TIMEOUT_MILLIS) {
                            client.getCurrentLocation(
                                Priority.PRIORITY_BALANCED_POWER_ACCURACY,
                                cancellationTokenSource.token,
                            ).await()
                        }?.takeIf { current ->
                            freshLocationTimestampOrNull(
                                locationTimestampMillis = current.time,
                                nowMillis = System.currentTimeMillis(),
                                maxAgeMillis = RAIN_CURRENT_LOCATION_MAX_AGE_MILLIS,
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
            Log.w(TAG, "Current location lookup for rain alert failed (${error.javaClass.simpleName})")
            null
        } ?: return null

        return RainTarget(location.latitude, location.longitude, location.time)
    }

    private suspend fun resolveFixedRainTarget(
        settings: WidgetSettings,
        preferences: WidgetPreferences,
    ): RainTarget? {
        val query = settings.fixedLocationQuery.trim()
        if (query.isBlank() || !Geocoder.isPresent()) return null
        val address = withTimeoutOrNull(GEOCODE_TIMEOUT_MILLIS) {
            geocodeLocationName(query)
        } ?: return null
        if (preferences.currentSettings().rainAlertGeneration != settings.rainAlertGeneration) return null
        return RainTarget(address.latitude, address.longitude)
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
                            Log.w(TAG, "Rain geocoder failed")
                            if (continuation.isActive) continuation.resume(null)
                        }
                    },
                )
            }
        } else {
            withContext(Dispatchers.IO) {
                try {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocationName(query, 1)?.firstOrNull()
                } catch (error: IOException) {
                    Log.w(TAG, "Rain geocoder I/O failure (${error.javaClass.simpleName})")
                    null
                }
            }
        }
    }

    companion object {
        private const val TAG = "RainAlertWorker"
        private const val UNIQUE_PERIODIC_WORK = "yahoo_rain_alert_periodic"
        private const val UNIQUE_IMMEDIATE_WORK = "yahoo_rain_alert_immediate"
        private const val BACKOFF_MINUTES = 10L
        private const val LAST_LOCATION_TIMEOUT_MILLIS = 2_000L
        private const val CURRENT_LOCATION_TIMEOUT_MILLIS = 8_000L
        private const val CURRENT_LOCATION_TOTAL_TIMEOUT_MILLIS = 10_000L
        private const val GEOCODE_TIMEOUT_MILLIS = 8_000L
        private const val CLIENT_ID_MISSING_MESSAGE = "Yahoo Client ID未設定"
        private const val LOCATION_UNAVAILABLE_MESSAGE = "雨予報用の位置情報を取得できません"
        private const val FORCE_INPUT_KEY = "force_rain_refresh"
        private const val SCOPES_INPUT_KEY = "rain_request_scopes"
        private const val MANUAL_REQUEST_IDS_INPUT_KEY = "rain_manual_request_ids"
        private const val COMMON_SCOPE = "common"

        suspend fun scheduleFromSettings(context: Context) {
            val outcome = scheduleFromSettingsOutcome(context)
            if (outcome.status == WorkSchedulingStatus.Failed) error(outcome.userMessage())
        }

        internal suspend fun scheduleFromSettingsOutcome(context: Context): WorkSchedulingOutcome = captureWorkSchedulingOutcome {
            rainAlertScheduleCoordinator.runSerialized {
                val preferences = WidgetPreferences(context)
                if (!hasPlacedWidgets(context) || !hasAnyConfiguredRain(context, preferences)) {
                    cancelInternal(context)
                    return@runSerialized WorkSchedulingOutcome.NotRequired
                }
                if (BuildConfig.YAHOO_CLIENT_ID.isBlank()) {
                    cancelInternal(context)
                    recordClientIdMissing(context, preferences)
                    return@runSerialized WorkSchedulingOutcome.YahooClientIdMissing
                }
                scheduleInternal(context)
            }
        }

        suspend fun enqueueImmediateIfConfigured(context: Context): Boolean =
            enqueueImmediateIfConfiguredOutcome(context).status == WorkSchedulingStatus.Scheduled

        internal suspend fun enqueueImmediateIfConfiguredOutcome(context: Context): WorkSchedulingOutcome =
            captureWorkSchedulingOutcome {
                rainAlertScheduleCoordinator.runSerialized {
                    val preferences = WidgetPreferences(context)
                    if (!hasPlacedWidgets(context) || !hasAnyConfiguredRain(context, preferences)) {
                        cancelInternal(context)
                        return@runSerialized WorkSchedulingOutcome.NotRequired
                    }
                    if (BuildConfig.YAHOO_CLIENT_ID.isBlank()) {
                        cancelInternal(context)
                        recordClientIdMissing(context, preferences)
                        return@runSerialized WorkSchedulingOutcome.YahooClientIdMissing
                    }
                    val periodic = scheduleInternal(context)
                    if (!periodic.isAcceptable) return@runSerialized periodic
                    if (enqueueImmediateInternal(context, force = true)) WorkSchedulingOutcome.Scheduled
                    else WorkSchedulingOutcome.Failed
                }
        }

        suspend fun enqueueManualRequests(
            context: Context,
            requests: List<ManualRefreshRequest>,
            includeScheduled: Boolean = false,
        ): Boolean {
            val rainRequests = requests.filter { it.rainAlert && (includeScheduled || !it.rainAlertScheduled) }
            if (rainRequests.isEmpty()) return false
            return rainAlertScheduleCoordinator.runSerialized {
                if (!hasPlacedWidgets(context)) return@runSerialized false
                if (BuildConfig.YAHOO_CLIENT_ID.isBlank()) return@runSerialized false
                val scopes = rainRequests.map(::manualRainScopeToken).distinct().toTypedArray()
                enqueueImmediateInternal(
                    context, force = true, scopes = scopes,
                    manualRequestIds = rainRequests.map { it.requestId }.distinct().toTypedArray(),
                )
            }
        }

        fun cancel(context: Context) {
            cancelPolling(context)
            RainAlertExpiryWorker.cancel(context)
        }

        private fun cancelPolling(context: Context) {
            val workManager = WorkManager.getInstance(context)
            workManager.cancelUniqueWork(UNIQUE_PERIODIC_WORK)
            workManager.cancelUniqueWork(UNIQUE_IMMEDIATE_WORK)
        }

        suspend fun cancelAndAwait(context: Context) {
            rainAlertScheduleCoordinator.runSerialized {
                val preferences = WidgetPreferences(context)
                val wasEnabled = preferences.currentSettings().rainAlertEnabled
                withRainAlertGenerationInvalidated(
                    wasEnabled = wasEnabled,
                    setEnabled = { enabled -> preferences.updateRainAlertEnabled(enabled) },
                ) {
                    cancelInternal(context)
                }
            }
        }

        private suspend fun scheduleInternal(context: Context): WorkSchedulingOutcome = awaitWorkSchedulingOperation {
            val request = PeriodicWorkRequestBuilder<RainAlertWorker>(
                rainAlertPeriodicIntervalMinutes(),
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

        private suspend fun enqueueImmediateInternal(
            context: Context,
            force: Boolean,
            scopes: Array<String>? = null,
            manualRequestIds: Array<String>? = null,
        ): Boolean {
            return try {
                WorkManager.getInstance(context).enqueueUniqueWork(
                    UNIQUE_IMMEDIATE_WORK,
                    ExistingWorkPolicy.APPEND_OR_REPLACE,
                    immediateRequest(force = force, scopes = scopes, manualRequestIds = manualRequestIds),
                ).await()
                true
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            }
        }

        private suspend fun cancelInternal(context: Context) {
            val workManager = WorkManager.getInstance(context)
            workManager.cancelUniqueWork(UNIQUE_PERIODIC_WORK).await()
            workManager.cancelUniqueWork(UNIQUE_IMMEDIATE_WORK).await()
            WidgetPreferences(context).resetScheduledManualRainRequests()
            RainAlertExpiryWorker.cancel(context)
        }

        private fun immediateRequest(
            force: Boolean,
            scopes: Array<String>? = null,
            manualRequestIds: Array<String>? = null,
        ) = OneTimeWorkRequestBuilder<RainAlertWorker>()
            .setInputData(androidx.work.Data.Builder().putBoolean(FORCE_INPUT_KEY, force)
                .apply {
                    if (scopes != null) putStringArray(SCOPES_INPUT_KEY, scopes.map { it as String? }.toTypedArray())
                    if (manualRequestIds != null) putStringArray(MANUAL_REQUEST_IDS_INPUT_KEY, manualRequestIds.map { it as String? }.toTypedArray())
                }.build())
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.LINEAR, BACKOFF_MINUTES, TimeUnit.MINUTES)
            .build()

        private suspend fun hasAnyConfiguredRain(context: Context, preferences: WidgetPreferences): Boolean {
            if (isRainAlertConfigured(preferences.currentSettings())) return true
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, YWidgetReceiver::class.java))
            return ids.any { id -> isRainAlertConfigured(preferences.currentSettingsForWidget(id)) }
        }

        private suspend fun recordClientIdMissing(context: Context, preferences: WidgetPreferences) {
            val common = preferences.currentSettings()
            if (isRainAlertConfigured(common)) preferences.clearRainAlert(CLIENT_ID_MISSING_MESSAGE)
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, YWidgetReceiver::class.java))
            val bindings = buildList {
                ids.forEach { id ->
                val settings = preferences.currentSettingsForWidget(id)
                if (settings.personalizationEnabled && isRainAlertConfigured(settings)) {
                    add(com.tksapec.ywidget.data.SharedRainBinding(
                        appWidgetId = id,
                        incarnation = settings.widgetInstanceIncarnation,
                        configRevision = settings.widgetConfigRevision,
                        requestKey = null,
                        unresolvedError = CLIENT_ID_MISSING_MESSAGE,
                    ))
                }
                }
            }
            if (bindings.isNotEmpty()) {
                preferences.saveSharedRainCache(emptyList(), bindings, common.rainAlertGeneration)
            }
        }

        private fun networkConstraints(): Constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
    }
}

internal data class RainTarget(
    val latitude: Double,
    val longitude: Double,
    val locationAtMillis: Long? = null,
)

internal data class GuardedRainTarget(
    val target: RainTarget,
    val guard: RainAlertWriteGuard,
)

internal fun isRainAlertConfigured(settings: WidgetSettings): Boolean {
    return settings.rainAlertEnabled && settings.weatherLocationMode != WeatherLocationMode.Disabled
}

internal fun rainSourceKey(settings: WidgetSettings): String? {
    if (!isRainAlertConfigured(settings)) return null
    return when (settings.weatherLocationMode) {
        WeatherLocationMode.Current -> "current"
        WeatherLocationMode.Fixed -> {
            val query = settings.fixedLocationQuery.trim()
            if (query.isNotBlank()) {
                "fixed:query:$query"
            } else {
                val latitude = settings.fixedLatitude ?: return null
                val longitude = settings.fixedLongitude ?: return null
                "fixed:coordinates:$latitude,$longitude"
            }
        }
        WeatherLocationMode.Disabled -> null
    }
}

internal fun selectRainTarget(
    settings: WidgetSettings,
    currentTarget: RainTarget?,
    now: Long,
    currentLocationPermissionGranted: Boolean = true,
): RainTarget? {
    if (!isRainAlertConfigured(settings)) return null
    return when (settings.weatherLocationMode) {
        WeatherLocationMode.Fixed -> {
            val latitude = settings.fixedLatitude ?: return null
            val longitude = settings.fixedLongitude ?: return null
            RainTarget(latitude, longitude)
        }
        WeatherLocationMode.Current -> {
            if (!currentLocationPermissionGranted) return null
            val cachedTarget = if (
                settings.lastCurrentLatitude != null &&
                settings.lastCurrentLongitude != null &&
                freshLocationTimestampOrNull(
                    locationTimestampMillis = settings.lastCurrentLocationAtMillis,
                    nowMillis = now,
                    maxAgeMillis = RAIN_CURRENT_LOCATION_MAX_AGE_MILLIS,
                ) != null
            ) {
                RainTarget(
                    latitude = settings.lastCurrentLatitude,
                    longitude = settings.lastCurrentLongitude,
                    locationAtMillis = settings.lastCurrentLocationAtMillis,
                )
            } else {
                null
            }
            when {
                currentTarget == null -> cachedTarget
                cachedTarget == null -> currentTarget
                (currentTarget.locationAtMillis ?: Long.MIN_VALUE) >=
                    (cachedTarget.locationAtMillis ?: Long.MIN_VALUE) -> currentTarget
                else -> cachedTarget
            }
        }
        WeatherLocationMode.Disabled -> null
    }
}

internal fun isRainObservationTimelineUsable(
    observations: List<RainObservation>,
    evaluatedAtMillis: Long,
): Boolean {
    val centerObservationAt = observations
        .asSequence()
        .filter {
            it.probeId == RAIN_CENTER_PROBE_ID &&
                it.type == RainObservationType.Observation
        }
        .maxOfOrNull { it.timestampMillis }
        ?: return false
    val oldestAllowed = evaluatedAtMillis - RAIN_OBSERVATION_MAX_AGE_MILLIS
    val newestAllowed = evaluatedAtMillis + RAIN_OBSERVATION_MAX_FUTURE_SKEW_MILLIS
    return centerObservationAt in oldestAllowed..newestAllowed
}

internal fun hasPlacedWidgets(context: Context): Boolean {
    val appWidgetManager = AppWidgetManager.getInstance(context)
    val componentName = ComponentName(context, YWidgetReceiver::class.java)
    return appWidgetManager.getAppWidgetIds(componentName).isNotEmpty()
}

internal fun rainAlertPeriodicIntervalMinutes(): Long = 15L

internal fun isTransientRainFailure(error: Throwable): Boolean {
    return isTransientNetworkFailure(error)
}

internal fun safeRainAlertErrorMessage(error: Throwable): String = when (error) {
    is YahooRainHttpException -> "雨予報HTTP ${error.responseCode}"
    is YahooRainParseException -> "雨予報データ形式エラー"
    is java.net.SocketTimeoutException -> "雨予報通信タイムアウト"
    is java.net.UnknownHostException -> "雨予報サーバーに接続できません"
    is IOException -> "雨予報通信エラー"
    else -> "雨予報取得失敗"
}

private const val RAIN_CURRENT_LOCATION_MAX_AGE_MILLIS = 15 * 60 * 1_000L
private const val RAIN_OBSERVATION_MAX_AGE_MILLIS = 15 * 60 * 1_000L
private const val RAIN_OBSERVATION_MAX_FUTURE_SKEW_MILLIS = 5 * 60 * 1_000L
