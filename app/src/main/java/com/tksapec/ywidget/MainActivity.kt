package com.tksapec.ywidget

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Card
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import com.tksapec.ywidget.data.DisplayStyle
import com.tksapec.ywidget.data.LauncherAppSlot
import com.tksapec.ywidget.data.LauncherAppShortcut
import com.tksapec.ywidget.data.NewsCategory
import com.tksapec.ywidget.data.WeatherLocationMode
import com.tksapec.ywidget.data.WidgetPreferences
import com.tksapec.ywidget.data.WidgetSettings
import com.tksapec.ywidget.data.SettingsBackupDocument
import com.tksapec.ywidget.data.SettingsBackupPreviewSnapshot
import com.tksapec.ywidget.data.decodeSettingsBackup
import com.tksapec.ywidget.data.readSettingsBackupBytes
import com.tksapec.ywidget.data.effectiveUpdateIntervalMinutes
import com.tksapec.ywidget.data.settingsBackupChangeSummary
import com.tksapec.ywidget.data.settingsBackupInheritanceSummary
import com.tksapec.ywidget.data.isAllowedExternalUrl
import com.tksapec.ywidget.data.isValidNewsKeywordList
import com.tksapec.ywidget.data.managedNewsPage
import com.tksapec.ywidget.data.openNewsArticleAndRecordRead
import com.tksapec.ywidget.data.UserWidgetConfig
import com.tksapec.ywidget.data.canToggleCategory
import com.tksapec.ywidget.data.updateCategorySelection
import com.tksapec.ywidget.widget.YWidgetReceiver
import com.tksapec.ywidget.widget.safeUpdateAll
import com.tksapec.ywidget.work.RainAlertWorker
import com.tksapec.ywidget.work.RefreshWorker
import com.tksapec.ywidget.work.WorkSchedulingStatus
import com.tksapec.ywidget.work.combineWorkSchedulingOutcomes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

private const val EXTRA_WIDGET_ID = "com.tksapec.ywidget.EXTRA_WIDGET_ID"
private const val EXTRA_WIDGET_INCARNATION = "com.tksapec.ywidget.EXTRA_WIDGET_INCARNATION"
private const val EXTRA_DETAIL = "com.tksapec.ywidget.EXTRA_DETAIL"

class MainActivity : ComponentActivity() {
    private val preferences by lazy { WidgetPreferences(this) }
    private val settingsOperationMessage = mutableStateOf<String?>(null)
    private val settingsOperationMutex = Mutex()
    private var latestCategoryOperationId = 0L
    private val widgetLaunchRequest = mutableStateOf(Triple(0, "", null as String?))

    private suspend fun saveInstanceConfig(
        id: Int,
        expected: WidgetSettings,
        transform: (UserWidgetConfig) -> UserWidgetConfig,
    ) {
        settingsOperationMutex.withLock {
            val current = preferences.currentSettingsForWidget(id)
            check(current.widgetInstanceIncarnation == expected.widgetInstanceIncarnation &&
                current.widgetConfigRevision == expected.widgetConfigRevision) { "設定対象が変更されました" }
            val incarnation = current.widgetInstanceIncarnation ?: error("個別設定が有効ではありません")
            val config = UserWidgetConfig(
                selectedCategories = current.selectedCategories,
                displayCount = current.displayCount,
                displayStyle = current.displayStyle,
                launcherAppSlots = current.launcherAppSlots,
                weatherLocationModeOverride = current.weatherLocationModeOverride,
                fixedLocationQueryOverride = current.fixedLocationQueryOverride,
                rainAlertEnabledOverride = current.rainAlertEnabledOverride,
                updateIntervalMinutesOverride = current.updateIntervalMinutesOverride,
                weatherForecastEnabledOverride = current.weatherForecastEnabledOverride,
                newsManagementEnabledOverride = current.newsManagementEnabledOverride,
                newsUnreadOnlyOverride = current.newsUnreadOnlyOverride,
                newsIncludeKeywordsOverride = current.newsIncludeKeywordsOverride,
                newsExcludeKeywordsOverride = current.newsExcludeKeywordsOverride,
            )
            val result = preferences.updateInstanceUserWidgetConfig(
                id,
                incarnation,
                current.widgetConfigRevision,
                transform(config),
            )
            check(result is com.tksapec.ywidget.data.WidgetConfigMutationResult.Saved) { "個別設定が更新中に変更されました" }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = true
        widgetLaunchRequest.value = readWidgetLaunchRequest(intent)
        if (hasPlacedWidgets()) {
            lifecycleScope.launch {
                try {
                    val scheduling = combineWorkSchedulingOutcomes(
                        RefreshWorker.schedulePeriodicFromSettingsOutcome(this@MainActivity),
                        RainAlertWorker.scheduleFromSettingsOutcome(this@MainActivity),
                    )
                    if (!scheduling.isAcceptable) settingsOperationMessage.value = scheduling.userMessage()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    settingsOperationMessage.value = "バックグラウンド更新を予約できませんでした"
                    android.util.Log.w("MainActivity", "Could not restore background schedules")
                }
            }
        }

        setContent {
            val activityLifecycle = LocalLifecycleOwner.current
            var widgetListRefreshKey by remember { mutableIntStateOf(0) }
            DisposableEffect(activityLifecycle) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) widgetListRefreshKey++
                }
                activityLifecycle.lifecycle.addObserver(observer)
                onDispose { activityLifecycle.lifecycle.removeObserver(observer) }
            }
            var widgetIds by remember { mutableStateOf(intArrayOf()) }
            LaunchedEffect(widgetListRefreshKey) {
                widgetIds = AppWidgetManager.getInstance(this@MainActivity)
                    .getAppWidgetIds(ComponentName(this@MainActivity, YWidgetReceiver::class.java))
            }
            var selectedWidgetId by rememberSaveable { mutableIntStateOf(widgetLaunchRequest.value.first) }
            var requestedDetail by rememberSaveable { mutableStateOf(widgetLaunchRequest.value.second) }
            var consumedLaunchRequest by rememberSaveable { mutableStateOf("") }
            androidx.compose.runtime.LaunchedEffect(widgetListRefreshKey, widgetIds, widgetLaunchRequest.value) {
                if (widgetListRefreshKey > 0 && selectedWidgetId > 0 && selectedWidgetId !in widgetIds) selectedWidgetId = 0
                val requestedId = widgetLaunchRequest.value.first
                val requestKey = widgetLaunchRequest.value.toString()
                if (widgetListRefreshKey > 0 && consumedLaunchRequest != requestKey) {
                    selectedWidgetId = requestedId.takeIf { it > 0 && it in widgetIds } ?: 0
                    requestedDetail = if (selectedWidgetId > 0) widgetLaunchRequest.value.second else ""
                    consumedLaunchRequest = requestKey
                }
            }
            val selectedSettingsFlow = remember(selectedWidgetId) {
                if (selectedWidgetId > 0) preferences.settingsFlowForWidget(selectedWidgetId) else preferences.settingsFlow
            }
            val settingsStateFlow = remember(selectedSettingsFlow) {
                selectedSettingsFlow
                    .map<WidgetSettings, SettingsLoadState> { SettingsLoadState.Loaded(it) }
                    .catch { emit(SettingsLoadState.Failed) }
            }
            val settingsState by settingsStateFlow.collectAsStateWithLifecycle(
                initialValue = SettingsLoadState.Loading,
            )

            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    when (val state = settingsState) {
                        SettingsLoadState.Loading -> Text(
                            text = "設定を読み込んでいます…",
                            modifier = Modifier.padding(24.dp),
                        )
                        SettingsLoadState.Failed -> Text(
                            text = "設定を読み込めませんでした。アプリを再度開いてください。",
                            modifier = Modifier.padding(24.dp),
                            color = MaterialTheme.colorScheme.error,
                        )
                        is SettingsLoadState.Loaded -> if (
                            selectedWidgetId > 0 && state.settings.widgetInstanceId != selectedWidgetId
                        ) Text("設定対象を切り替えています…", modifier = Modifier.padding(24.dp)) else if (
                            selectedWidgetId > 0 && widgetLaunchRequest.value.first == selectedWidgetId &&
                            widgetLaunchRequest.value.third != null && state.settings.widgetInstanceIncarnation != widgetLaunchRequest.value.third
                        ) {
                            selectedWidgetId = 0
                            requestedDetail = ""
                            Text("ウィジェット設定が更新されたため、共通設定へ戻りました。", modifier = Modifier.padding(24.dp))
                        } else SettingsScreen(
                        settings = state.settings,
                        requestedDetail = requestedDetail,
                        widgetIds = widgetIds,
                        selectedWidgetId = selectedWidgetId,
                        onSelectedWidgetId = { selectedWidgetId = it },
                        onPersonalizationChanged = { enabled ->
                            val id = selectedWidgetId
                            lifecycleScope.launch {
                                try {
                                    val result = settingsOperationMutex.withLock {
                                        val current = preferences.currentSettingsForWidget(id)
                                        val liveIds = AppWidgetManager.getInstance(this@MainActivity)
                                            .getAppWidgetIds(ComponentName(this@MainActivity, YWidgetReceiver::class.java))
                                        if (current.widgetInstanceId != id || id !in liveIds) {
                                            return@withLock com.tksapec.ywidget.data.WidgetConfigMutationResult.MissingRecord
                                        }
                                        preferences.setWidgetPersonalizationEnabled(
                                            appWidgetId = id,
                                            enabled = enabled,
                                            expectedIncarnation = current.widgetInstanceIncarnation,
                                            expectedRevision = current.widgetConfigRevision.takeIf { current.widgetInstanceIncarnation != null },
                                        )
                                    }
                                    if (result is com.tksapec.ywidget.data.WidgetConfigMutationResult.Saved) {
                                        settingsOperationMessage.value = if (enabled) "このウィジェットの個別設定を有効にしました" else "共通設定に戻しました。個別設定は保存されています"
                                        safeUpdateAll(this@MainActivity)
                                        if (enabled) {
                                            try {
                                                RefreshWorker.enqueueImmediateForWidget(this@MainActivity, id)
                                            } catch (error: CancellationException) {
                                                throw error
                                            } catch (_: Exception) {
                                                settingsOperationMessage.value = "個別設定は保存しましたが、ニュース更新を予約できませんでした"
                                            }
                                        }
                                    } else settingsOperationMessage.value = "個別設定を保存できませんでした。設定対象を再読み込みしてください"
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    settingsOperationMessage.value = "個別設定を保存できませんでした"
                                    android.util.Log.w("MainActivity", "Could not change widget personalization")
                                }
                            }
                        },
                        operationMessageState = settingsOperationMessage,
                        onCategoriesChanged = { categories, operationId, report ->
                            val targetWidgetId = selectedWidgetId
                            latestCategoryOperationId = maxOf(latestCategoryOperationId, operationId)
                            lifecycleScope.launch {
                                if (operationId == latestCategoryOperationId) {
                                    settingsOperationMessage.value = "カテゴリ設定を保存しています…"
                                }
                                try {
                                    if (targetWidgetId > 0) saveInstanceConfig(targetWidgetId, state.settings) { it.copy(selectedCategories = categories) }
                                    else settingsOperationMutex.withLock { preferences.updateSelectedCategories(categories) }
                                } catch (error: CancellationException) {
                                    report(false)
                                    throw error
                                } catch (_: Exception) {
                                    report(false)
                                    if (operationId == latestCategoryOperationId) settingsOperationMessage.value = "カテゴリ設定を保存できませんでした"
                                    android.util.Log.w("MainActivity", "Could not save categories")
                                    return@launch
                                }
                                report(true)
                                val message = try {
                                    if (targetWidgetId > 0) {
                                        RefreshWorker.enqueueImmediateForWidget(this@MainActivity, targetWidgetId)
                                        null
                                    } else enqueueImmediateRefresh()
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    "カテゴリ設定を保存しましたが、更新を予約できませんでした"
                                }
                                    if (operationId == latestCategoryOperationId) {
                                        settingsOperationMessage.value = message ?: "カテゴリ設定を保存しました"
                                    }
                            }
                        },
                        onDisplayCountSelected = { count ->
                            val targetWidgetId = selectedWidgetId
                            lifecycleScope.launch {
                                settingsOperationMessage.value = "表示件数を保存しています…"
                                try {
                                    if (targetWidgetId > 0) saveInstanceConfig(targetWidgetId, state.settings) { it.copy(displayCount = count) }
                                    else preferences.updateDisplayCount(count)
                                    settingsOperationMessage.value = if (safeUpdateAll(this@MainActivity)) {
                                        "表示件数を保存しました"
                                    } else {
                                        "表示件数を保存しましたが、ウィジェット表示を更新できませんでした"
                                    }
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    settingsOperationMessage.value = "表示件数を保存できませんでした"
                                    android.util.Log.w("MainActivity", "Could not save display count")
                                }
                            }
                        },
                        onDisplayStyleSelected = { style ->
                            val targetWidgetId = selectedWidgetId
                            lifecycleScope.launch {
                                settingsOperationMessage.value = "表示スタイルを保存しています…"
                                try {
                                    if (targetWidgetId > 0) saveInstanceConfig(targetWidgetId, state.settings) { it.copy(displayStyle = style) }
                                    else preferences.updateDisplayStyle(style)
                                    settingsOperationMessage.value = if (safeUpdateAll(this@MainActivity)) {
                                        "表示スタイルを保存しました"
                                    } else {
                                        "表示スタイルを保存しましたが、ウィジェット表示を更新できませんでした"
                                    }
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    settingsOperationMessage.value = "表示スタイルを保存できませんでした"
                                    android.util.Log.w("MainActivity", "Could not save display style")
                                }
                            }
                        },
                        onIntervalSelected = { minutes, report ->
                            val targetWidgetId = selectedWidgetId
                            lifecycleScope.launch {
                                try {
                                    if (targetWidgetId > 0) {
                                        saveInstanceConfig(targetWidgetId, state.settings) { it.copy(updateIntervalMinutesOverride = minutes) }
                                    } else if (minutes != null) preferences.updateInterval(minutes)
                                    if (this@MainActivity.hasPlacedWidgets()) {
                                        RefreshWorker.schedulePeriodicFromSettingsOutcome(this@MainActivity).requireAcceptable()
                                        if (targetWidgetId > 0) RefreshWorker.enqueueImmediateForWidget(this@MainActivity, targetWidgetId)
                                        report("更新間隔を保存しました。実行時刻はAndroidの制約により前後します。")
                                    } else {
                                        report("更新間隔を保存しました。ウィジェット未配置のため定期更新は登録していません。")
                                    }
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    report("更新間隔を保存または予約できませんでした")
                                }
                            }
                        },
                        onWeatherLocationModeSelected = { mode ->
                            val targetWidgetId = selectedWidgetId
                            lifecycleScope.launch {
                                settingsOperationMessage.value = "天気地域設定を保存しています…"
                                try {
                                    if (targetWidgetId > 0) {
                                        saveInstanceConfig(targetWidgetId, state.settings) {
                                            it.copy(
                                                weatherLocationModeOverride = mode,
                                                fixedLocationQueryOverride = if (mode == null) null else it.fixedLocationQueryOverride,
                                            )
                                        }
                                        RefreshWorker.schedulePeriodicFromSettingsOutcome(this@MainActivity).requireAcceptable()
                                        RefreshWorker.enqueueImmediateForWidget(this@MainActivity, targetWidgetId)
                                        RainAlertWorker.scheduleFromSettingsOutcome(this@MainActivity).requireAcceptable()
                                        safeUpdateAll(this@MainActivity)
                                    } else if (mode != null) preferences.updateWeatherLocationMode(mode)
                                    settingsOperationMessage.value = if (mode == WeatherLocationMode.Disabled) {
                                        RainAlertWorker.scheduleFromSettingsOutcome(this@MainActivity).requireAcceptable()
                                        if (safeUpdateAll(this@MainActivity)) "天気表示を無効にしました"
                                        else "設定を保存しましたが、ウィジェット表示を更新できませんでした"
                                    } else if (targetWidgetId > 0) {
                                        "個別の天気地域を保存し、更新を予約しました"
                                    } else {
                                        enqueueImmediateRefresh() ?: "天気地域設定を保存しました"
                                    }
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    settingsOperationMessage.value = "天気地域設定を保存または予約できませんでした"
                                    android.util.Log.w("MainActivity", "Could not apply weather location mode")
                                }
                            }
                        },
                        onRainAlertEnabledChanged = { enabled ->
                            val targetWidgetId = selectedWidgetId
                            lifecycleScope.launch {
                                settingsOperationMessage.value = "雨予報設定を保存しています…"
                                try {
                                    if (targetWidgetId > 0) {
                                        saveInstanceConfig(targetWidgetId, state.settings) {
                                            it.copy(rainAlertEnabledOverride = enabled)
                                        }
                                        RainAlertWorker.scheduleFromSettingsOutcome(this@MainActivity).requireAcceptable()
                                        if (enabled == true) RefreshWorker.enqueueImmediateForWidget(this@MainActivity, targetWidgetId)
                                    } else {
                                        if (enabled != null) preferences.updateRainAlertEnabled(enabled)
                                    }
                                    if (targetWidgetId == 0 && enabled == true) {
                                        RainAlertWorker.enqueueImmediateIfConfiguredOutcome(this@MainActivity).requireAcceptable()
                                    } else if (targetWidgetId == 0 && enabled == false) {
                                        RainAlertWorker.scheduleFromSettingsOutcome(this@MainActivity).requireAcceptable()
                                    }
                                    settingsOperationMessage.value = if (safeUpdateAll(this@MainActivity)) {
                                        if (enabled == true) "雨予報を有効にしました" else "雨予報を無効にしました"
                                    } else {
                                        "設定を保存しましたが、ウィジェット表示を更新できませんでした"
                                    }
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    settingsOperationMessage.value = "雨予報設定を保存または予約できませんでした"
                                    android.util.Log.w("MainActivity", "Could not apply rain alert setting")
                                }
                            }
                        },
                        onWeatherForecastEnabledChanged = { enabled ->
                            lifecycleScope.launch {
                                settingsOperationMessage.value = "天気予報設定を保存しています…"
                                try {
                                    if (selectedWidgetId > 0) {
                                        saveInstanceConfig(selectedWidgetId, state.settings) {
                                            it.copy(weatherForecastEnabledOverride = enabled)
                                        }
                                        if (enabled == true) RefreshWorker.enqueueImmediateForWidget(this@MainActivity, selectedWidgetId)
                                    } else {
                                        if (enabled != null) preferences.updateWeatherForecastEnabled(enabled)
                                        if (enabled == true && hasPlacedWidgets()) enqueueImmediateRefresh()
                                    }
                                    settingsOperationMessage.value = if (safeUpdateAll(this@MainActivity))
                                        if (enabled == true) "時間別・週間予報を有効にしました" else "天気予報を更新しました"
                                    else "設定を保存しましたが、ウィジェット表示を更新できませんでした"
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    settingsOperationMessage.value = "天気予報設定を保存または更新予約できませんでした"
                                }
                            }
                        },
                        onFixedLocationSaved = { query, report ->
                            val targetWidgetId = selectedWidgetId
                            lifecycleScope.launch {
                                var settingsSaved = false
                                try {
                                    if (query.isBlank()) {
                                        report(FixedLocationSaveResult(saved = false, scheduled = false, rendered = false, message = "固定地域を入力してください"))
                                        return@launch
                                    }
                                    if (targetWidgetId > 0) {
                                        saveInstanceConfig(targetWidgetId, state.settings) {
                                            it.copy(weatherLocationModeOverride = WeatherLocationMode.Fixed, fixedLocationQueryOverride = query.trim())
                                        }
                                        settingsSaved = true
                                        RefreshWorker.schedulePeriodicFromSettingsOutcome(this@MainActivity).requireAcceptable()
                                        RefreshWorker.enqueueImmediateForWidget(this@MainActivity, targetWidgetId)
                                        RainAlertWorker.scheduleFromSettingsOutcome(this@MainActivity).requireAcceptable()
                                        safeUpdateAll(this@MainActivity)
                                    } else if (!preferences.updateFixedLocationSettings(query)) {
                                        report(FixedLocationSaveResult(saved = false, scheduled = false, rendered = false, message = "固定地域を入力してください"))
                                        return@launch
                                    } else {
                                        settingsSaved = true
                                    }
                                    val refreshOutcome = if (targetWidgetId > 0) {
                                        ImmediateRefreshOutcome(REFRESH_ENQUEUED_MESSAGE, true, safeUpdateAll(this@MainActivity))
                                    } else enqueueImmediateRefreshDetailed()
                                    val message = when {
                                        refreshOutcome.message == REFRESH_ENQUEUED_MESSAGE && refreshOutcome.rendered -> "固定地域を保存し、更新を予約しました。"
                                        refreshOutcome.message == NO_WIDGETS_MESSAGE -> "固定地域を保存しました。ウィジェット未配置のため更新は予約していません。"
                                        refreshOutcome.scheduled -> "固定地域を保存し、更新を予約しましたが、ウィジェット表示を更新できませんでした。"
                                        else -> "固定地域を保存しましたが、更新を予約できませんでした。通信状態を確認してください。"
                                    }
                                    report(FixedLocationSaveResult(saved = true, scheduled = refreshOutcome.scheduled, rendered = refreshOutcome.rendered, message = message))
                                } catch (error: CancellationException) {
                                    report(FixedLocationSaveResult(
                                        saved = settingsSaved,
                                        scheduled = false,
                                        rendered = false,
                                        message = if (settingsSaved) "固定地域は保存しましたが、更新予約処理が中断されました" else "固定地域の保存処理が中断されました",
                                    ))
                                    throw error
                                } catch (_: Exception) {
                                    report(FixedLocationSaveResult(
                                        saved = settingsSaved,
                                        scheduled = false,
                                        rendered = false,
                                        message = if (settingsSaved) "固定地域は保存しましたが、更新予約に失敗しました" else "固定地域を保存できませんでした",
                                    ))
                                }
                            }
                        },
                        onLauncherAppSlotsChanged = { slots, report ->
                            val targetWidgetId = selectedWidgetId
                            lifecycleScope.launch {
                                try {
                                    if (targetWidgetId > 0) {
                                        saveInstanceConfig(targetWidgetId, state.settings) { it.copy(launcherAppSlots = slots) }
                                        if (!safeUpdateAll(this@MainActivity)) report("設定を保存しましたが、ウィジェット表示を更新できませんでした") else report(null)
                                    } else if (!preferences.updateLauncherAppSlots(slots)) {
                                        report("ランチャー設定を保存できませんでした")
                                    } else if (!safeUpdateAll(this@MainActivity)) {
                                        report("設定を保存しましたが、ウィジェット表示を更新できませんでした")
                                    } else {
                                        report(null)
                                    }
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    report("ランチャー設定を保存できませんでした")
                                }
                            }
                        },
                        onRefreshStateReset = {
                            lifecycleScope.launch {
                                settingsOperationMessage.value = "更新状態をリセットしています…"
                                try {
                                    preferences.clearRefreshState()
                                    settingsOperationMessage.value = if (safeUpdateAll(this@MainActivity)) {
                                        "更新状態をリセットしました"
                                    } else {
                                        "状態をリセットしましたが、ウィジェット表示を更新できませんでした"
                                    }
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    settingsOperationMessage.value = "更新状態をリセットできませんでした"
                                    android.util.Log.w("MainActivity", "Could not clear refresh state")
                                }
                            }
                        },

                        onRefreshNow = { report ->
                            val targetWidgetId = selectedWidgetId
                            lifecycleScope.launch {
                                settingsOperationMessage.value = "更新を予約しています…"
                                val message = try {
                                    if (targetWidgetId > 0) {
                                        RefreshWorker.enqueueImmediateForWidget(this@MainActivity, targetWidgetId)
                                        "このウィジェットのニュース更新を予約しました"
                                    } else enqueueImmediateRefresh()
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    "ニュース更新を予約できませんでした"
                                }
                                settingsOperationMessage.value = message
                                report(message)
                            }
                        },
                    )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        widgetLaunchRequest.value = readWidgetLaunchRequest(intent)
    }

    private fun readWidgetLaunchRequest(intent: Intent?): Triple<Int, String, String?> {
        val id = intent?.getIntExtra(EXTRA_WIDGET_ID, 0)?.takeIf { it > 0 } ?: 0
        val detail = intent?.getStringExtra(EXTRA_DETAIL)?.takeIf { id > 0 && (it == "weather" || it == "rain") }.orEmpty()
        val incarnation = intent?.getStringExtra(EXTRA_WIDGET_INCARNATION)?.takeIf { id > 0 }
        return Triple(id, detail, incarnation)
    }

    private suspend fun enqueueImmediateRefresh(): String? {
        return enqueueImmediateRefreshDetailed().message
    }

    private suspend fun enqueueImmediateRefreshDetailed(): ImmediateRefreshOutcome {
        val placedWidgets = try {
            hasPlacedWidgets()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return ImmediateRefreshOutcome("ウィジェット配置を確認できず、更新を予約できませんでした。設定は保存されています。", false, false)
        }
        if (!placedWidgets) return ImmediateRefreshOutcome(NO_WIDGETS_MESSAGE, scheduled = false, rendered = false)
        try {
            RefreshWorker.enqueueImmediateByUser(this)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return ImmediateRefreshOutcome(
                "ニュース・天気の更新を予約できませんでした。通信状態を確認して再度お試しください。",
                scheduled = false,
                rendered = safeUpdateAll(this),
            )
        }
        val rendered = safeUpdateAll(this)
        return ImmediateRefreshOutcome(
            message = if (rendered) REFRESH_ENQUEUED_MESSAGE
                else "ニュース・天気・雨予報の更新を予約しましたが、ウィジェット表示を更新できませんでした。",
            scheduled = true,
            rendered = rendered,
        )
    }
}

private const val REFRESH_ENQUEUED_MESSAGE = "更新を予約しました。通信可能時に実行されます。"
private const val NO_WIDGETS_MESSAGE = "ウィジェットが配置されていません"

private data class ImmediateRefreshOutcome(
    val message: String,
    val scheduled: Boolean,
    val rendered: Boolean,
)

internal data class FixedLocationSaveResult(
    val saved: Boolean,
    val scheduled: Boolean,
    val rendered: Boolean,
    val message: String,
)

internal fun shouldApplyFixedLocationSaveResult(
    operationId: Long,
    latestOperationId: Long,
    requestedQuery: String,
    currentInput: String,
): Boolean = operationId == latestOperationId && requestedQuery == currentInput

internal fun shouldClearFixedLocationEditedFlag(
    result: FixedLocationSaveResult,
    operationId: Long,
    latestOperationId: Long,
    requestedQuery: String,
    currentInput: String,
): Boolean = result.saved && shouldApplyFixedLocationSaveResult(
    operationId,
    latestOperationId,
    requestedQuery,
    currentInput,
)

internal fun shouldRollbackCategoryFailure(operationId: Long, latestOperationId: Long): Boolean =
    operationId == latestOperationId

private sealed interface SettingsLoadState {
    data object Loading : SettingsLoadState
    data class Loaded(val settings: WidgetSettings) : SettingsLoadState
    data object Failed : SettingsLoadState
}

@Composable
private fun SettingsScreen(
    settings: WidgetSettings,
    requestedDetail: String,
    widgetIds: IntArray,
    selectedWidgetId: Int,
    onSelectedWidgetId: (Int) -> Unit,
    onPersonalizationChanged: (Boolean) -> Unit,
    operationMessageState: androidx.compose.runtime.MutableState<String?>,
    onCategoriesChanged: (Set<NewsCategory>, Long, (Boolean) -> Unit) -> Unit,
    onDisplayCountSelected: (Int) -> Unit,
    onDisplayStyleSelected: (DisplayStyle) -> Unit,
    onIntervalSelected: (Long?, (String?) -> Unit) -> Unit,
    onWeatherLocationModeSelected: (WeatherLocationMode?) -> Unit,
    onRainAlertEnabledChanged: (Boolean?) -> Unit,
    onWeatherForecastEnabledChanged: (Boolean?) -> Unit,
    onFixedLocationSaved: (String, (FixedLocationSaveResult) -> Unit) -> Unit,
    onLauncherAppSlotsChanged: (List<LauncherAppSlot>, (String?) -> Unit) -> Unit,
    onRefreshStateReset: () -> Unit,
    onRefreshNow: ((String?) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val uiScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val canEditNewsWidgetSettings = selectedWidgetId == 0 || settings.personalizationEnabled
    var screenScopeToken by rememberSaveable { mutableIntStateOf(0) }
    var appRefreshKey by remember { mutableStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) appRefreshKey++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var launcherAppOptions by remember { mutableStateOf(emptyList<LauncherAppShortcut>()) }
    LaunchedEffect(context, appRefreshKey) {
        try {
            launcherAppOptions = withContext(Dispatchers.IO) { loadLauncherAppOptions(context) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            launcherAppOptions = emptyList()
        }
    }
    var fixedLocationInput by rememberSaveable { mutableStateOf(settings.fixedLocationQuery) }
    var fixedLocationEdited by rememberSaveable { mutableStateOf(false) }
    var fixedLocationSaveOperation by rememberSaveable { mutableStateOf(0L) }
    androidx.compose.runtime.LaunchedEffect(settings.fixedLocationQuery) {
        if (!fixedLocationEdited) fixedLocationInput = settings.fixedLocationQuery
    }
    androidx.compose.runtime.LaunchedEffect(selectedWidgetId) {
        screenScopeToken++
        fixedLocationEdited = false
        fixedLocationInput = settings.fixedLocationQuery
    }
    var operationMessage by operationMessageState
    var includeKeywordInput by rememberSaveable(selectedWidgetId) { mutableStateOf(settings.newsIncludeKeywords) }
    var excludeKeywordInput by rememberSaveable(selectedWidgetId) { mutableStateOf(settings.newsExcludeKeywords) }
    var includeKeywordDirty by rememberSaveable(selectedWidgetId) { mutableStateOf(false) }
    var excludeKeywordDirty by rememberSaveable(selectedWidgetId) { mutableStateOf(false) }
    val newsOperationMutex = remember(selectedWidgetId) { Mutex() }
    var newsHistoryScope by rememberSaveable(selectedWidgetId) { mutableStateOf("all") }
    var newsHistoryQuery by rememberSaveable(selectedWidgetId) { mutableStateOf("") }
    var newsHistoryPage by rememberSaveable(selectedWidgetId) { mutableIntStateOf(1) }
    LaunchedEffect(selectedWidgetId, settings.newsIncludeKeywords, settings.newsExcludeKeywords) {
        if (includeKeywordDirty && includeKeywordInput == settings.newsIncludeKeywords) includeKeywordDirty = false
        if (excludeKeywordDirty && excludeKeywordInput == settings.newsExcludeKeywords) excludeKeywordDirty = false
        if (!includeKeywordDirty) includeKeywordInput = settings.newsIncludeKeywords
        if (!excludeKeywordDirty) excludeKeywordInput = settings.newsExcludeKeywords
    }
    fun saveNewsManagement(enabled: Boolean, unreadOnly: Boolean, include: String, exclude: String, useCommon: Boolean = false) {
        val targetId = selectedWidgetId
        val targetToken = screenScopeToken
        val expectedIncarnation = settings.widgetInstanceIncarnation
        val expectedRevision = settings.widgetConfigRevision
        uiScope.launch {
            val ok = try {
                newsOperationMutex.withLock {
                    WidgetPreferences(context).updateNewsManagementOptions(
                        appWidgetId = targetId,
                        expectedIncarnation = expectedIncarnation,
                        expectedRevision = expectedRevision,
                        enabled = enabled,
                        unreadOnly = unreadOnly,
                        includeKeywords = include,
                        excludeKeywords = exclude,
                        useCommon = useCommon,
                        activeWidgetIds = widgetIds.toSet(),
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            }
            if (targetToken == screenScopeToken && targetId == selectedWidgetId) {
                operationMessage = if (ok) "ニュース管理設定を保存しました" else "ニュース管理設定を保存できませんでした。内容を確認してください"
            }
            if (ok) safeUpdateAll(context)
        }
    }
    var locationGranted by rememberSaveable {
        mutableStateOf(context.hasLocationPermission())
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) locationGranted = context.hasLocationPermission()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var diagnosticsExpanded by remember { mutableStateOf(false) }
    var forecastDetailsVisible by rememberSaveable(selectedWidgetId, requestedDetail) {
        mutableStateOf(requestedDetail == "weather" && (settings.weatherLocationMode != WeatherLocationMode.Current || locationGranted))
    }
    var rainDetailsVisible by rememberSaveable(selectedWidgetId, requestedDetail) {
        mutableStateOf(requestedDetail == "rain" && (settings.weatherLocationMode != WeatherLocationMode.Current || locationGranted))
    }
    LaunchedEffect(settings.weatherLocationMode, locationGranted) {
        if (settings.weatherLocationMode == WeatherLocationMode.Current && !locationGranted) {
            forecastDetailsVisible = false
            rainDetailsVisible = false
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        locationGranted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            context.hasLocationPermission()
        if (locationGranted && settings.weatherLocationMode == WeatherLocationMode.Current) {
            onWeatherLocationModeSelected(WeatherLocationMode.Current)
        }
    }
    var backupPreview by remember { mutableStateOf<SettingsBackupDocument?>(null) }
    var backupSnapshot by remember { mutableStateOf<SettingsBackupPreviewSnapshot?>(null) }
    var backupProfileAssignments by remember { mutableStateOf<Map<Int, Int>>(emptyMap()) }
    var backupApplying by remember { mutableStateOf(false) }
    val backupApplyGuard = remember { AtomicBoolean(false) }
    val exportBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) uiScope.launch {
            try {
                val payload = WidgetPreferences(context).encodeSettingsBackup(widgetIds)
                    ?: error("設定をバックアップできませんでした")
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "wt")?.use {
                        it.write(payload.toByteArray(StandardCharsets.UTF_8))
                    } ?: error("選択した保存先へ書き込めませんでした")
                }
                operationMessage = "設定バックアップを書き出しました"
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                operationMessage = "バックアップを書き出せませんでした"
            }
        }
    }
    val importBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) uiScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        readSettingsBackupBytes(input) ?: error("バックアップが上限を超えているか読み取れません")
                    } ?: error("選択したファイルを読み取れませんでした")
                }
                val decoded = decodeSettingsBackup(bytes)
                    ?: error("形式または設定値を確認してください")
                val prefs = WidgetPreferences(context)
                val currentLiveIds = AppWidgetManager.getInstance(context)
                    .getAppWidgetIds(ComponentName(context, YWidgetReceiver::class.java)).filter { it > 0 }.toSet()
                backupSnapshot = prefs.currentSettingsBackupPreviewSnapshot(currentLiveIds)
                backupProfileAssignments = emptyMap()
                backupPreview = decoded
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                operationMessage = "バックアップを検証できませんでした。設定は変更していません"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text(
            text = "YWidget 設定",
            style = MaterialTheme.typography.titleLarge,
        )

        var targetMenuExpanded by remember { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("設定対象", modifier = Modifier.weight(1f))
            Box {
                OutlinedButton(onClick = { targetMenuExpanded = true }) {
                    Text(if (selectedWidgetId == 0) "全ウィジェット共通" else "ウィジェット #$selectedWidgetId")
                }
                DropdownMenu(expanded = targetMenuExpanded, onDismissRequest = { targetMenuExpanded = false }) {
                    DropdownMenuItem(text = { Text("全ウィジェット共通") }, onClick = {
                        targetMenuExpanded = false
                        onSelectedWidgetId(0)
                    })
                    widgetIds.sorted().forEach { id ->
                        DropdownMenuItem(text = { Text("ウィジェット #$id") }, onClick = {
                            targetMenuExpanded = false
                            onSelectedWidgetId(id)
                        })
                    }
                }
            }
        }
        if (selectedWidgetId > 0) {
            Row(
                modifier = Modifier.fillMaxWidth().toggleable(
                    value = settings.personalizationEnabled,
                    role = Role.Switch,
                    onValueChange = onPersonalizationChanged,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = settings.personalizationEnabled, onCheckedChange = null)
                Text("このウィジェットに個別設定を使う")
            }
            Text(
                if (settings.personalizationEnabled) "ニュース、天気、雨予報、更新間隔を項目ごとに個別設定できます。共通設定に戻した項目は共通値を継承します。"
                else "個別設定を有効にすると、現在の共通設定を初期値としてこのウィジェット専用に保存します。",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        operationMessage?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = if (message.contains("失敗") || message.contains("できません")) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        }

        SettingBlock(label = "設定バックアップ・復元") {
            Text("JSONには共通設定と個別設定profileを保存します。地域検索語、ニュース語句、ランチャー選択には個人情報が含まれる場合があります。位置座標、記事履歴、キャッシュ、認証情報、Widget IDは含めません。ファイルの共有先はご自身で選択してください。")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { exportBackupLauncher.launch("ywidget-settings.json") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("書き出す") }
                OutlinedButton(onClick = { importBackupLauncher.launch(arrayOf("application/json", "text/json", "text/plain")) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("復元ファイルを選ぶ") }
            }
        }
        backupPreview?.let { backup ->
            AlertDialog(
                onDismissRequest = { backupPreview = null },
                title = { Text("設定を復元しますか？") },
                text = {
                    Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("共通設定を復元します。個別profile ${backup.personalProfiles.size}件は、割当てたWidgetだけに適用し、保存済みで無効化中の個別設定も復元時は有効になります。未割当profileは無視します。保存記事・履歴・座標は変更しません。地域検索語などの内容を確認してから続けてください。")
                        if (backup.schemaVersion == 1) {
                            Text("この旧形式には共通設定を継承していたかの情報がありません。記録された実効値を個別設定として復元します。失われた継承情報は推測しません。")
                        }
                        Text("共通: ${backup.common.selectedCategories.joinToString()} · ${backup.common.displayStyle} · ${backup.common.displayCount}件 · ${backup.common.updateIntervalMinutes}分 · ${backup.common.weatherLocationMode} · 節約 ${if (backup.common.economyModeEnabled) "ON" else "OFF"}")
                        val commonChanges = backupSnapshot?.common?.profile?.let { settingsBackupChangeSummary(it, backup.common) }.orEmpty()
                        Text(if (commonChanges.isEmpty()) "共通設定の差分: 変更なし" else "共通設定の差分:\n${commonChanges.joinToString("\n")}")
                        backup.personalProfiles.indices.forEach { profileIndex ->
                            var expanded by remember(profileIndex) { mutableStateOf(false) }
                            val currentTarget = backupProfileAssignments[profileIndex]
                            Box {
                                OutlinedButton(onClick = { expanded = true }) {
                                    Text("profile ${profileIndex + 1}: ${currentTarget?.let { "Widget #$it" } ?: "割当てない"}")
                                }
                                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                    DropdownMenuItem(text = { Text("割当てない") }, onClick = {
                                        backupProfileAssignments = backupProfileAssignments - profileIndex
                                        expanded = false
                                    })
                                    backupSnapshot?.widgets?.keys.orEmpty().sorted().forEach { id ->
                                        DropdownMenuItem(text = { Text("Widget #$id") }, onClick = {
                                            backupProfileAssignments = backupProfileAssignments.filterValues { it != id } + (profileIndex to id)
                                            expanded = false
                                        })
                                    }
                                }
                            }
                            val profile = backup.personalProfiles[profileIndex]
                            Text("内容: ${profile.selectedCategories.joinToString()} · ${profile.displayStyle} · ${profile.displayCount}件 · ${profile.updateIntervalMinutes}分 · ${profile.weatherLocationMode} ${profile.fixedLocationQuery}", style = MaterialTheme.typography.bodySmall)
                            if (profile.overrides != null) {
                                val inherited = settingsBackupInheritanceSummary(profile)
                                Text(if (inherited.isEmpty()) "個別profile: 全て明示設定" else "共通設定を継承: ${inherited.joinToString()}", style = MaterialTheme.typography.bodySmall)
                            }
                            currentTarget?.let { id ->
                                val changes = backupSnapshot?.widgets?.get(id)?.profile?.let { settingsBackupChangeSummary(it, profile) }.orEmpty()
                                Text(if (changes.isEmpty()) "割当Widget差分: 変更なし" else "割当Widget差分:\n${changes.joinToString("\n")}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        if (!backupApplyGuard.compareAndSet(false, true)) return@Button
                        val assignments = backupProfileAssignments.entries.associate { (profile, id) -> id to profile }
                        val selectedBackup = backup
                        val previewSnapshot = backupSnapshot
                        val previewLiveIds = previewSnapshot?.liveWidgetIds.orEmpty()
                        val expectedCommon = previewSnapshot?.common
                        val expected = assignments.keys.mapNotNull { id ->
                            previewSnapshot?.widgets?.get(id)?.scope?.let { id to it }
                        }.toMap()
                        backupPreview = null
                        backupApplying = true
                        uiScope.launch {
                            try {
                                val liveIds = AppWidgetManager.getInstance(context)
                                    .getAppWidgetIds(ComponentName(context, YWidgetReceiver::class.java)).filter { it > 0 }.toSet()
                                val prefs = WidgetPreferences(context)
                                val ok = try {
                                    expectedCommon != null && liveIds == previewLiveIds &&
                                        assignments.keys == expected.keys &&
                                        prefs.applySettingsBackup(selectedBackup, assignments, expected, liveIds, expectedCommon)
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    false
                                }
                                if (ok) {
                                val scheduling = combineWorkSchedulingOutcomes(
                                    RefreshWorker.schedulePeriodicFromSettingsOutcome(context),
                                    RainAlertWorker.scheduleFromSettingsOutcome(context),
                                )
                                val schedulesRestored = scheduling.isAcceptable
                                val widgetsRendered = try {
                                    safeUpdateAll(context)
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    false
                                }
                                operationMessage = when {
                                    !schedulesRestored && !widgetsRendered -> "設定は復元しましたが、${scheduling.userMessage()}。ウィジェット描画にも失敗しました"
                                    !schedulesRestored -> "設定は復元し、ウィジェットを描画しましたが、${scheduling.userMessage()}"
                                    !widgetsRendered -> "設定と更新予約を復元しましたが、ウィジェット描画に失敗しました"
                                    scheduling.status == WorkSchedulingStatus.NotRequired -> "設定を復元し、再描画しました。自動更新の対象がないため予約していません"
                                    else -> "設定・更新予約を復元し、ウィジェットを再描画しました"
                                }
                                } else operationMessage = "対象Widgetまたは設定がプレビュー後に変更されたか、ファイルを適用できませんでした。変更は適用していません"
                            } finally {
                                backupApplyGuard.set(false)
                                backupApplying = false
                            }
                        }
                    }, enabled = !backupApplying) { Text(if (backupApplying) "復元しています…" else "この内容で復元") }
                },
                dismissButton = { OutlinedButton(onClick = { backupPreview = null }) { Text("キャンセル") } },
            )
        }

        Text("ニュース表示", style = MaterialTheme.typography.titleMedium)

        if (canEditNewsWidgetSettings) {
            SettingBlock(label = "表示カテゴリ") {
                CategorySelector(
                    selected = settings.selectedCategories,
                    onChanged = onCategoriesChanged,
                )
            }

            SettingRow(label = "表示スタイル") {
                DisplayStyleMenu(
                    selected = settings.displayStyle,
                    onSelected = onDisplayStyleSelected,
                )
            }

            SettingRow(label = "表示件数") {
                CountMenu(
                    selected = settings.displayCount,
                    onSelected = onDisplayCountSelected,
                )
            }
        } else {
            Text("個別設定が無効です。編集するには上のスイッチを有効にするか、設定対象を共通へ切り替えてください。")
        }

        SettingBlock(label = "新着・既読・キーワード管理") {
            val canManage = selectedWidgetId == 0 || settings.personalizationEnabled
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                    value = settings.newsManagementEnabled,
                    enabled = canManage,
                    role = Role.Switch,
                    onValueChange = { saveNewsManagement(it, settings.newsUnreadOnly, includeKeywordInput, excludeKeywordInput) },
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = settings.newsManagementEnabled, onCheckedChange = null, enabled = canManage)
                Text("新着・既読管理を使う")
            }
            Text("初期設定はOFFです。記事URLごとに状態を共有し、見出しを開くと既読にします。閲覧完了を意味するものではありません。")
            if (selectedWidgetId > 0 && settings.personalizationEnabled) {
                Text(if (settings.newsManagementEnabledOverride == null) "共通設定を継承中" else "このウィジェットの個別設定")
                if (settings.newsManagementEnabledOverride != null || settings.newsUnreadOnlyOverride != null ||
                    settings.newsIncludeKeywordsOverride != null || settings.newsExcludeKeywordsOverride != null) {
                    OutlinedButton(onClick = {
                        saveNewsManagement(settings.newsManagementEnabled, settings.newsUnreadOnly, settings.newsIncludeKeywords, settings.newsExcludeKeywords, useCommon = true)
                    }, modifier = Modifier.heightIn(min = 48.dp)) { Text("ニュース管理を共通設定に戻す") }
                }
            }
            if (settings.newsManagementEnabled) {
                Text("新着 ${settings.newsNewUrls.size}件 · 未読 ${settings.newsManagementRecords.count { !it.isRead }}件 · 保存 ${settings.newsManagementRecords.count { it.isSaved }}件")
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                        value = settings.newsUnreadOnly,
                        role = Role.Switch,
                        onValueChange = { saveNewsManagement(settings.newsManagementEnabled, it, includeKeywordInput, excludeKeywordInput) },
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = settings.newsUnreadOnly, onCheckedChange = null)
                    Text("未読記事のみ表示")
                }
                OutlinedTextField(includeKeywordInput, { includeKeywordInput = it; includeKeywordDirty = true }, label = { Text("含める語句 (カンマ区切り、最大20件)") }, modifier = Modifier.fillMaxWidth(), minLines = 1, maxLines = 2)
                OutlinedTextField(excludeKeywordInput, { excludeKeywordInput = it; excludeKeywordDirty = true }, label = { Text("除外する語句 (カンマ区切り、最大20件)") }, modifier = Modifier.fillMaxWidth(), minLines = 1, maxLines = 2)
                if (!isValidNewsKeywordList(includeKeywordInput) || !isValidNewsKeywordList(excludeKeywordInput)) {
                    Text("語句はカンマ区切りで最大20件、各欄512文字までです。改行・制御文字は使えません。", color = MaterialTheme.colorScheme.error)
                }
                Text("キーワードはNFKC正規化後の大文字小文字を区別しない部分一致です。正規表現は使いません。記事本文・画像は取得しません。")
                OutlinedButton(onClick = {
                    saveNewsManagement(settings.newsManagementEnabled, settings.newsUnreadOnly, includeKeywordInput, excludeKeywordInput)
                }, enabled = isValidNewsKeywordList(includeKeywordInput) && isValidNewsKeywordList(excludeKeywordInput), modifier = Modifier.heightIn(min = 48.dp)) { Text("キーワードを適用") }
                if (!settings.newsManagementStoreAvailable) Text("履歴を読み書きできません。保存領域を確認してください。", color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("all" to "全記事", "unread" to "未読", "saved" to "保存済み").forEach { (key, label) ->
                        OutlinedButton(onClick = { newsHistoryScope = key; newsHistoryPage = 1 }) { Text(if (newsHistoryScope == key) "✓ $label" else label) }
                    }
                }
                OutlinedTextField(value = newsHistoryQuery, onValueChange = { newsHistoryQuery = it; newsHistoryPage = 1 }, label = { Text("履歴を検索") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                val historyPage = managedNewsPage(settings.newsManagementRecords, newsHistoryScope, newsHistoryQuery, newsHistoryPage)
                Text("${(historyPage.page - 1) * historyPage.pageSize + historyPage.items.size} / ${historyPage.total}件")
                historyPage.items.forEach { article ->
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(article.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                        Text("${if (article.isNew && !article.isRead) "新着・" else ""}${if (article.isRead) "既読" else "未読"} · ${if (article.isSaved) "保存済み" else "未保存"}", style = MaterialTheme.typography.bodySmall)
                        Row {
                            OutlinedButton(onClick = {
                                uiScope.launch {
                                    val ok = try {
                                        WidgetPreferences(context).setManagedNewsState(article.url, readState = !article.isRead)
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (_: Exception) {
                                        false
                                    }
                                    operationMessage = if (ok) "既読状態を更新しました" else "既読状態を更新できませんでした"
                                    if (ok) safeUpdateAll(context)
                                }
                            }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(if (article.isRead) "未読にする" else "既読にする") }
                            OutlinedButton(onClick = {
                                uiScope.launch {
                                    val ok = try {
                                        WidgetPreferences(context).setManagedNewsState(article.url, savedState = !article.isSaved)
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (_: Exception) {
                                        false
                                    }
                                    operationMessage = if (ok) "保存状態を更新しました" else "保存状態を更新できませんでした。容量またはデータを確認してください"
                                    if (ok) safeUpdateAll(context)
                                }
                            }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(if (article.isSaved) "保存解除" else "保存") }
                            OutlinedButton(onClick = {
                                uiScope.launch {
                                    val prefs = WidgetPreferences(context)
                                    val outcome = openNewsArticleAndRecordRead(
                                        article.url, settings.newsManagementEnabled,
                                        launch = { value ->
                                            if (!isAllowedExternalUrl(value)) false else try {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(value)))
                                                true
                                            } catch (_: Exception) { false }
                                        },
                                        saveRead = { value -> prefs.setManagedNewsState(value, readState = true) },
                                        redraw = { safeUpdateAll(context) },
                                    )
                                    operationMessage = when (outcome) {
                                        com.tksapec.ywidget.data.NewsArticleOpenResult.OpenedHistorySaved -> "記事を開き、既読にしました"
                                        com.tksapec.ywidget.data.NewsArticleOpenResult.OpenedHistorySaveFailed -> "記事を開きましたが既読を保存できませんでした"
                                        com.tksapec.ywidget.data.NewsArticleOpenResult.LaunchFailed -> "記事を開けませんでした"
                                        else -> "記事を開けませんでした"
                                    }
                                }
                            }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("記事を開く") }
                        }
                    }
                }
                if (historyPage.page * historyPage.pageSize < historyPage.total) {
                    OutlinedButton(onClick = { newsHistoryPage++ }, modifier = Modifier.heightIn(min = 48.dp)) { Text("さらに表示") }
                }
            }
        }

        SettingBlock(label = "ウィジェットプレビュー") {
            Text("設定対象の保存済み表示を使った参考表示です。実Glance描画の完全再現ではなく、プレビュー操作で保存・通信・記事起動はしません。")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WidgetPreviewCard(settings, 110.dp, "最小 250×110dp 相当")
                WidgetPreviewCard(settings, 180.dp, "大きめ表示の例")
            }
        }

        SettingRow(label = "更新間隔") {
            IntervalMenu(
                selected = settings.updateIntervalMinutes,
                enabled = selectedWidgetId == 0 || settings.personalizationEnabled,
                onSelected = { minutes ->
                    operationMessage = "更新間隔を保存しています…"
                    onIntervalSelected(minutes) { operationMessage = it }
                },
            )
        }
        if (selectedWidgetId > 0 && settings.personalizationEnabled) {
            Text(
                if (settings.updateIntervalMinutesOverride == null) "共通値を継承中 (${settings.updateIntervalMinutes}分)"
                else "個別値 (${settings.updateIntervalMinutes}分)",
                style = MaterialTheme.typography.bodySmall,
            )
            if (settings.updateIntervalMinutesOverride != null) {
                OutlinedButton(onClick = { onIntervalSelected(null) { operationMessage = it } }) { Text("更新間隔を共通に戻す") }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                value = settings.economyModeEnabled,
                role = Role.Switch,
                onValueChange = { enabled ->
                    uiScope.launch {
                        val ok = try {
                            WidgetPreferences(context).updateEconomyMode(enabled)
                            true
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            false
                        }
                        if (ok) {
                            val scheduling = RefreshWorker.schedulePeriodicFromSettingsOutcome(context)
                            operationMessage = when {
                                !scheduling.isAcceptable -> "節約設定は保存しましたが、${scheduling.userMessage()}"
                                scheduling.status == WorkSchedulingStatus.NotRequired -> "節約設定を保存しました。ウィジェット未配置のため定期更新は登録していません"
                                enabled -> "節約モードを有効にしました。希望間隔は維持し、定期更新を最長2倍へ延長します"
                                else -> "節約モードを解除し、希望間隔 ${settings.updateIntervalMinutes}分へ戻しました"
                            }
                        } else operationMessage = "節約設定を保存できませんでした"
                    }
                },
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = settings.economyModeEnabled, onCheckedChange = null)
            Text("節約モード (共通)")
        }
        Text(
            "希望 ${settings.updateIntervalMinutes}分 · 実効 ${effectiveUpdateIntervalMinutes(settings.updateIntervalMinutes, settings.economyModeEnabled)}分。手動更新は抑止せず、雨予報の約15分周期は変更しません。WorkManagerの実行時刻と電池削減率は保証されません。",
            style = MaterialTheme.typography.bodySmall,
        )

        if (canEditNewsWidgetSettings) {
            SettingBlock(label = "ランチャーボタン") {
                LauncherAppSelector(
                    selectedSlots = settings.launcherAppSlots,
                    availableApps = launcherAppOptions,
                    onChanged = { slots ->
                        operationMessage = "ランチャー設定を保存しています…"
                        onLauncherAppSlotsChanged(slots) { operationMessage = it }
                    },
                )
            }
        }

        Text("天気・雨予報", style = MaterialTheme.typography.titleMedium)

        SettingBlock(label = "時間別・週間天気予報") {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                    value = settings.weatherForecastEnabled,
                    enabled = settings.weatherLocationMode != WeatherLocationMode.Disabled &&
                        (selectedWidgetId == 0 || settings.personalizationEnabled),
                    role = Role.Switch,
                    onValueChange = onWeatherForecastEnabledChanged,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = settings.weatherForecastEnabled, onCheckedChange = null,
                    enabled = settings.weatherLocationMode != WeatherLocationMode.Disabled &&
                        (selectedWidgetId == 0 || settings.personalizationEnabled))
                Text("時間別・週間予報を取得")
            }
            Text("初期設定はOFFです。ONにすると、既存の天気更新時に同じ地域の予報を共有取得します。現在のウィジェット表示領域は変更しません。")
            if (selectedWidgetId > 0 && settings.personalizationEnabled) {
                Text(if (settings.weatherForecastEnabledOverride == null) "共通設定を継承中" else "このウィジェットの個別設定")
                if (settings.weatherForecastEnabledOverride != null) {
                    OutlinedButton(onClick = { onWeatherForecastEnabledChanged(null) }) { Text("共通設定に戻す") }
                }
            }
            if (settings.weatherForecastEnabled) {
                OutlinedButton(onClick = { forecastDetailsVisible = true }, enabled = settings.weatherLocationMode != WeatherLocationMode.Current || locationGranted) { Text("時間別・週間予報の詳細") }
                settings.weatherForecastError?.let { Text("予報を更新できませんでした: $it", color = MaterialTheme.colorScheme.error) }
            }
        }

        if (forecastDetailsVisible) {
            ForecastDetailsDialog(
                settings = settings,
                onDismiss = { forecastDetailsVisible = false },
                onOpenFailure = { operationMessage = it },
            )
        }
        if (rainDetailsVisible) {
            RainTimelineDetailsDialog(settings = settings, onDismiss = { rainDetailsVisible = false })
        }

        SettingBlock(label = "天気地域") {
            WeatherLocationSelector(
                selected = settings.weatherLocationMode,
                locationGranted = locationGranted,
                enabled = selectedWidgetId == 0 || settings.personalizationEnabled,
                onSelected = onWeatherLocationModeSelected,
            )
            if (selectedWidgetId > 0 && settings.personalizationEnabled) {
                Text(
                    if (settings.weatherLocationModeOverride == null && settings.fixedLocationQueryOverride == null) "天気地域: 共通設定を継承中"
                    else "天気地域: このウィジェットの個別設定",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (settings.weatherLocationModeOverride != null || settings.fixedLocationQueryOverride != null) {
                    OutlinedButton(onClick = { onWeatherLocationModeSelected(null) }) { Text("天気地域を共通設定に戻す") }
                }
            }
            if (settings.weatherLocationMode == WeatherLocationMode.Current) {
                Text(
                    text = "現在地は端末状態により取得できない場合があります。安定運用には固定地域をおすすめします。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        SettingBlock(label = "Yahoo!雨予報") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(
                            value = settings.rainAlertEnabled,
                            enabled = settings.weatherLocationMode != WeatherLocationMode.Disabled && (selectedWidgetId == 0 || settings.personalizationEnabled),
                            role = Role.Checkbox,
                            onValueChange = onRainAlertEnabledChanged,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = settings.rainAlertEnabled,
                        onCheckedChange = null,
                        enabled = settings.weatherLocationMode != WeatherLocationMode.Disabled && (selectedWidgetId == 0 || settings.personalizationEnabled),
                    )
                    Text(if (settings.rainAlertEnabled) "有効" else "無効")
                }
            }
            Text(
                text = if (settings.weatherLocationMode == WeatherLocationMode.Disabled) {
                    "現在地または固定地域を選択すると有効にできます。"
                } else {
                    "有効にすると、約15分間隔で選択地域と周辺8地点の座標をYahoo!気象情報APIへ送信して雨予報を確認します。"
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (selectedWidgetId > 0 && settings.personalizationEnabled) {
                Text(if (settings.rainAlertEnabledOverride == null) "雨予報: 共通設定を継承中" else "雨予報: このウィジェットの個別設定", style = MaterialTheme.typography.bodySmall)
                if (settings.rainAlertEnabledOverride != null) {
                    OutlinedButton(onClick = { onRainAlertEnabledChanged(null) }) { Text("雨予報を共通設定に戻す") }
                }
            }
            if (settings.rainAlertEnabled) {
                OutlinedButton(onClick = { rainDetailsVisible = true }) { Text("降雨予測・雨量グラフ") }
            }
        }

        SettingBlock(label = "気象警報・注意報 (公式情報)") {
            Text("このアプリは警報を自動取得・判定・通知しません。地域別の発表状況と訂正・解除を、気象庁の公式ページで確認してください。")
            OutlinedButton(onClick = {
                val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.jma.go.jp/bosai/warning/"))
                try {
                    context.startActivity(intent)
                    operationMessage = "気象庁の公式警報ページを開きました"
                } catch (_: Exception) {
                    operationMessage = "公式ページを開けませんでした"
                }
            }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("気象庁の警報・注意報を開く")
            }
            Text("表示する警報データの自動取得は、区域・訂正・取消・配信遅延を安全に扱う仕様と保守体制を確認できるまで実装しません。", style = MaterialTheme.typography.bodySmall)
        }

        SettingRow(label = "位置情報権限") {
            Button(
                onClick = {
                    permissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                        ),
                    )
                },
            ) {
                Text(if (locationGranted) "許可済み" else "許可する")
            }
        }

        SettingBlock(label = "固定地域") {
            OutlinedTextField(
                value = fixedLocationInput,
                enabled = selectedWidgetId == 0 || settings.personalizationEnabled,
                onValueChange = {
                    fixedLocationInput = it
                    fixedLocationEdited = true
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("例: 東京都新宿区") },
            )
            Button(
                enabled = (selectedWidgetId == 0 || settings.personalizationEnabled) && fixedLocationInput.isNotBlank(),
                onClick = {
                    operationMessage = "固定地域を保存しています…"
                    val requestId = ++fixedLocationSaveOperation
                    val requestedQuery = fixedLocationInput
                    onFixedLocationSaved(requestedQuery) { result ->
                        if (shouldApplyFixedLocationSaveResult(
                                operationId = requestId,
                                latestOperationId = fixedLocationSaveOperation,
                                requestedQuery = requestedQuery,
                                currentInput = fixedLocationInput,
                            )
                        ) {
                            operationMessage = result.message
                            if (shouldClearFixedLocationEditedFlag(
                                    result,
                                    requestId,
                                    fixedLocationSaveOperation,
                                    requestedQuery,
                                    fixedLocationInput,
                                )
                            ) fixedLocationEdited = false
                        }
                    }
                },
            ) {
                Text("保存して更新")
            }
            settings.locationLabel?.takeIf { it.isNotBlank() }?.let { label ->
                Text(
                    text = "表示中: $label",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            settings.lastWeatherError?.takeIf { it.isNotBlank() }?.let { error ->
                Text(
                    text = "天気更新エラー: $error",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            settings.lastRainAlertError?.takeIf { it.isNotBlank() }?.let { error ->
                Text(
                    text = "雨予報エラー: $error",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "更新間隔の10分は設定として保存しますが、WorkManagerの定期実行は15分以上で、実行時刻はAndroidの制約により前後します。雨予報は有効時のみ別の約15分周期で確認します。",
            style = MaterialTheme.typography.bodySmall,
        )

        SettingBlock(label = "更新操作") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    operationMessage = "更新を予約しています…"
                    onRefreshNow { operationMessage = it }
                }) {
                    Text("今すぐ再取得")
                }
                OutlinedButton(onClick = onRefreshStateReset) {
                    Text("状態をリセット")
                }
            }
            Text(
                text = "更新状態と結果表示のみをリセットします。設定や取得済みデータは保持します。",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Text("診断", style = MaterialTheme.typography.titleMedium)

        SettingBlock(label = "更新診断") {
            OutlinedButton(onClick = { diagnosticsExpanded = !diagnosticsExpanded }) {
                Text(if (diagnosticsExpanded) "診断を閉じる" else "診断を表示")
            }
            if (diagnosticsExpanded) {
                RefreshDiagnostics(settings)
            }
        }
    }
}

@Composable
private fun ForecastDetailsDialog(settings: WidgetSettings, onDismiss: () -> Unit, onOpenFailure: (String) -> Unit) {
    val context = LocalContext.current
    val forecast = settings.weatherForecast
    val timeZone = remember(forecast?.timezone) { TimeZone.getTimeZone(forecast?.timezone ?: "UTC") }
    val hourFormat = remember(timeZone) { SimpleDateFormat("M/d (E) HH:mm", Locale.JAPAN).apply { this.timeZone = timeZone } }
    val dayFormat = remember(timeZone) { SimpleDateFormat("M/d (E)", Locale.JAPAN).apply { this.timeZone = timeZone } }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("天気予報", style = MaterialTheme.typography.titleLarge)
                Text("${settings.locationLabel ?: settings.fixedLocationQuery.ifBlank { "選択地域" }} · ${forecast?.timezone ?: "時刻未取得"}")
                if (forecast == null) {
                    Text(settings.weatherForecastError ?: "予報を読み込んでいます。次の天気更新後に表示します。")
                } else {
                    Text("出典 Open-Meteo · 更新 ${hourFormat.format(Date(forecast.fetchedAtMillis))} · 気温 ℃ · 降水確率 %")
                    Text("Open-Meteoの予報データを要約して表示しています。ライセンス条件に従い、出典と変更の有無を明示してください。",
                        style = MaterialTheme.typography.bodySmall)
                    Text("時間別（最大24時間）", style = MaterialTheme.typography.titleMedium)
                    forecast.hourly.forEach { hour ->
                        Text("${hourFormat.format(Date(hour.validAtMillis))}  ${hour.weatherCode?.let { "${com.tksapec.ywidget.data.weatherIconForCode(it)} ${com.tksapec.ywidget.data.weatherDescriptionForCode(it)} (WMO $it)" } ?: "天気 —"}  " +
                            "${hour.temperatureCelsius?.let { "%.1f℃".format(Locale.ROOT, it) } ?: "気温 —"}  " +
                            "${hour.precipitationProbabilityPercent?.let { "降水確率 $it%" } ?: "降水確率 —"}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Text("週間（最大7日）", style = MaterialTheme.typography.titleMedium)
                    forecast.daily.forEach { day ->
                        Text("${dayFormat.format(Date(day.validAtMillis))}  ${day.weatherCode?.let { "${com.tksapec.ywidget.data.weatherIconForCode(it)} ${com.tksapec.ywidget.data.weatherDescriptionForCode(it)} (WMO $it)" } ?: "天気 —"}  " +
                            "${day.minimumCelsius?.let { "最低 %.1f℃".format(Locale.ROOT, it) } ?: "最低 —"}  " +
                            "${day.maximumCelsius?.let { "最高 %.1f℃".format(Locale.ROOT, it) } ?: "最高 —"}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Weather code は WMO番号です。Open-Meteoの予報値であり、降雨開始・終了の雨量予測とは異なります。",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://open-meteo.com/en/license")))
                        }.onFailure {
                            onOpenFailure("ライセンス情報を開けませんでした")
                        }
                    }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Open-Meteoの出典・ライセンス") }
                }
                Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("閉じる") }
            }
        }
    }
}

@Composable
private fun RainTimelineDetailsDialog(settings: WidgetSettings, onDismiss: () -> Unit) {
    val zone = remember { TimeZone.getTimeZone("Asia/Tokyo") }
    val timeFormat = remember { SimpleDateFormat("M/d HH:mm", Locale.JAPAN).apply { timeZone = zone } }
    val points = settings.rainTimeline.filter { it.probeId == "center" }.sortedBy { it.timestampMillis }
    val now = System.currentTimeMillis()
    val stale = settings.rainAlertUpdatedAtMillis <= 0L || settings.rainAlertUpdatedAtMillis > now || now - settings.rainAlertUpdatedAtMillis > 45 * 60_000L
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("降雨予測・雨量グラフ", style = MaterialTheme.typography.titleLarge)
                Text("${settings.locationLabel ?: settings.fixedLocationQuery.ifBlank { "選択地域" }} · Yahoo! 気象情報 · 更新 ${settings.rainAlertUpdatedAtMillis.takeIf { it > 0L }?.let { timeFormat.format(Date(it)) } ?: "時刻不明"}")
                if (stale) Text("データが古いか未取得のため、開始・終了時刻は不明です。")
                else {
                    val start = settings.rainPredictedStartAtMillis
                    val end = settings.rainPredictedEndAtMillis
                    Text("中心地点: ${start?.let { "開始見込み ${timeFormat.format(Date(it))}" } ?: if (settings.rainAlertLevel == com.tksapec.ywidget.data.RainAlertLevel.Raining) "現在降雨中" else "開始見込み 不明"}")
                    Text("中心地点: ${end?.let { "終了見込み ${timeFormat.format(Date(it))}" } ?: "終了見込み 不明 (予報内に弱雨への変化なし)"}")
                    Text("閾値 0.5 mm/h · 予報範囲 最大60分 · 降水強度であり実雨量ではありません。")
                }
                Text("中心地点の時系列 (mm/h)", style = MaterialTheme.typography.titleMedium)
                if (points.isEmpty()) Text("中心地点の時系列は未取得です。")
                (if (stale) emptyList() else points).forEach { point ->
                    val barCount = (point.rainfallMmPerHour * 2).toInt().coerceIn(0, 24)
                    val seriesType = if (point.type == "Observation") "観測" else "予測"
                    Text("${timeFormat.format(Date(point.timestampMillis))} $seriesType  ${"█".repeat(barCount)} " +
                        "%.2f mm/h".format(Locale.ROOT, point.rainfallMmPerHour), style = MaterialTheme.typography.bodySmall)
                }
                Text(if (stale) "周辺地点の判定は古いため不明です。"
                    else when (settings.rainNearbyForecast) {
                        true -> "周辺8地点では0.5 mm/h以上の予報値があります。中心地点の値には合算していません。"
                        false -> "取得できた周辺8地点に0.5 mm/h以上の予報値はありません。"
                        null -> "周辺地点の予報が一部欠けているため判定できません。"
                    }, style = MaterialTheme.typography.bodySmall)
                Text("█の長さは中心地点の降水強度を表します。観測と予測はラベルで区別します。周辺地点の値を中心地点の雨量として扱いません。",
                    style = MaterialTheme.typography.bodySmall)
                Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("閉じる") }
            }
        }
    }
}

@Composable
private fun RefreshDiagnostics(settings: WidgetSettings) {
    val rows = listOf(
        "最終ニュース取得" to formatDiagnosticTime(settings.newsUpdatedAtMillis),
        "最終天気取得" to formatDiagnosticTime(settings.weatherUpdatedAtMillis),
        "雨予報有効" to settings.rainAlertEnabled.toString(),
        "最終雨予報取得" to formatDiagnosticTime(settings.rainAlertUpdatedAtMillis),
        "雨予報状態" to "${settings.rainAlertLevel.name}, rainAt=${formatDiagnosticTime(settings.rainAlertRainAtMillis ?: 0L)}, nearby=${settings.rainAlertNearbyOnly}",
        "雨予報エラー" to settings.lastRainAlertError.orEmpty().ifBlank { "なし" },
        "最終更新開始" to formatDiagnosticTime(settings.lastRefreshStartedAtMillis),
        "最終更新終了" to formatDiagnosticTime(settings.lastRefreshFinishedAtMillis),
        "更新世代" to settings.refreshGeneration.toString(),
        "現在状態" to "queued=${settings.refreshQueued}, news=${settings.newsRefreshing}, weather=${settings.weatherRefreshing}",
        "最終結果" to (settings.lastRefreshResult?.label ?: "未実行"),
        "結果メッセージ" to settings.lastRefreshMessage.orEmpty().ifBlank { "なし" },
        "ニュースエラー" to settings.lastNewsError.orEmpty().ifBlank { "なし" },
        "天気エラー" to settings.lastWeatherError.orEmpty().ifBlank { "なし" },
        "最終現在地" to formatDiagnosticTime(settings.lastCurrentLocationAtMillis),
        "最終ウィジェット反映" to formatDiagnosticTime(settings.lastWidgetUpdatedAtMillis),
        "ウィジェット反映エラー" to settings.lastWidgetUpdateError.orEmpty().ifBlank { "なし" },
    )
    rows.forEach { (label, value) ->
        Text("$label: $value", style = MaterialTheme.typography.bodySmall)
    }
}

private fun formatDiagnosticTime(value: Long): String {
    if (value <= 0L) return "未記録"
    return SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.JAPAN).format(Date(value))
}

@Composable
private fun SettingBlock(
    label: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyLarge)
        content()
    }
}

@Composable
private fun WidgetPreviewCard(settings: WidgetSettings, height: androidx.compose.ui.unit.Dp, label: String) {
    Card(modifier = Modifier.fillMaxWidth().height(height)) {
        Column(modifier = Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Yahoo!ニュース", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                val weather = com.tksapec.ywidget.widget.weatherDisplay(settings, System.currentTimeMillis())
                weather?.let { Text(it.text, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
            }
            com.tksapec.ywidget.widget.rainAlertDisplay(settings, System.currentTimeMillis())?.let {
                Text(it.text, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
            Text(label, style = MaterialTheme.typography.labelSmall)
            val items = settings.news.take(settings.displayCount).take(when {
                height <= 110.dp -> 3
                else -> 6
            })
            if (items.isEmpty()) Text("架空の見出し例 · 条件を満たす記事なし", style = MaterialTheme.typography.bodySmall, maxLines = 1)
            else items.forEach { article ->
                Text("${if (settings.newsNewUrls.contains(article.url)) "NEW · " else "・"}${article.title}",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = settings.displayStyle.itemFontSp.sp), maxLines = 1)
            }
        }
    }
}

@Composable
private fun SettingRow(
    label: String,
    content: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyLarge)
        content()
    }
}

@Composable
private fun CategorySelector(
    selected: Set<NewsCategory>,
    onChanged: (Set<NewsCategory>, Long, (Boolean) -> Unit) -> Unit,
) {
    var currentSelected by remember { mutableStateOf(selected) }
    var lastPersisted by remember { mutableStateOf(selected) }
    var latestOperationId by rememberSaveable { mutableStateOf(0L) }
    var pendingOperations by remember { mutableStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(selected) {
        lastPersisted = selected
        if (pendingOperations == 0) currentSelected = selected
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        NewsCategory.entries.forEach { category ->
            val canChange = canToggleCategory(currentSelected, category)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(
                        value = category in currentSelected,
                        enabled = canChange,
                        role = Role.Checkbox,
                        onValueChange = { checked ->
                            val previous = currentSelected
                            val next = updateCategorySelection(previous, category, checked)
                            if (next != previous) {
                                currentSelected = next
                                val operationId = ++latestOperationId
                                pendingOperations++
                                onChanged(next, operationId) { saved ->
                                    pendingOperations = (pendingOperations - 1).coerceAtLeast(0)
                                    if (saved) lastPersisted = next
                                    if (shouldRollbackCategoryFailure(operationId, latestOperationId) && !saved) {
                                        currentSelected = lastPersisted
                                    }
                                }
                            }
                        },
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = category in currentSelected,
                    onCheckedChange = null,
                    enabled = canChange,
                )
                Text(category.label, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun LauncherAppSelector(
    selectedSlots: List<LauncherAppSlot>,
    availableApps: List<LauncherAppShortcut>,
    onChanged: (List<LauncherAppSlot>) -> Unit,
) {
    if (availableApps.isEmpty() && selectedSlots.none { it.app != null }) {
        Text(
            text = "起動可能なアプリが見つかりません",
            style = MaterialTheme.typography.bodySmall,
        )
        return
    }

    val installedPackageNames = availableApps.map { it.packageName }.toSet()
    repeat(3) { slotIndex ->
        val selected = selectedSlots.firstOrNull { it.slotIndex == slotIndex }?.app
        val selectedInstalled = selected == null || selected.packageName in installedPackageNames
        SettingRow(label = "スロット${slotIndex + 1}") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LauncherAppMenu(
                    slotIndex = slotIndex,
                    selected = selected,
                    selectedInstalled = selectedInstalled,
                    selectedSlots = selectedSlots,
                    availableApps = availableApps,
                    onSelected = { app ->
                        onChanged(updateLauncherAppSlot(selectedSlots, slotIndex, app))
                    },
                )
                Button(
                    onClick = { onChanged(updateLauncherAppSlot(selectedSlots, slotIndex, null)) },
                    enabled = selected != null,
                ) {
                    Text("解除")
                }
            }
        }
    }
}

@Composable
private fun LauncherAppMenu(
    slotIndex: Int,
    selected: LauncherAppShortcut?,
    selectedInstalled: Boolean,
    selectedSlots: List<LauncherAppSlot>,
    availableApps: List<LauncherAppShortcut>,
    onSelected: (LauncherAppShortcut) -> Unit,
) {
    val usedByOtherSlots = selectedSlots
        .filter { it.slotIndex != slotIndex }
        .mapNotNull { it.app?.packageName }
        .toSet()
    val selectableApps = availableApps.filter { it.packageName !in usedByOtherSlots }
    var expanded by remember { mutableStateOf(false) }

    OutlinedButton(onClick = { expanded = true }) {
        Text(
            text = when {
                selected == null -> "未登録"
                selectedInstalled -> selected.displayName
                else -> "未インストール: ${selected.displayName}"
            },
            color = if (selectedInstalled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.error
            },
        )
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        selectableApps.forEach { app ->
            DropdownMenuItem(
                text = { Text(app.displayName) },
                onClick = {
                    expanded = false
                    onSelected(app)
                },
            )
        }
    }
}

private fun updateLauncherAppSlot(
    selectedSlots: List<LauncherAppSlot>,
    slotIndex: Int,
    app: LauncherAppShortcut?,
): List<LauncherAppSlot> {
    val usedPackages = mutableSetOf<String>()
    return (0..2).map { index ->
        val nextApp = if (index == slotIndex) {
            app
        } else {
            selectedSlots.firstOrNull { it.slotIndex == index }?.app
        }?.takeIf {
            it.displayName.isNotBlank() &&
                it.packageName.isNotBlank() &&
                usedPackages.add(it.packageName)
        }
        LauncherAppSlot(slotIndex = index, app = nextApp)
    }
}

@Composable
private fun WeatherLocationSelector(
    selected: WeatherLocationMode,
    locationGranted: Boolean,
    enabled: Boolean,
    onSelected: (WeatherLocationMode?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        WeatherLocationMode.entries.forEach { mode ->
            val rowEnabled = enabled && (mode != WeatherLocationMode.Current || locationGranted)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(
                        selected = selected == mode,
                        enabled = rowEnabled,
                        role = Role.RadioButton,
                        onClick = { onSelected(mode) },
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = selected == mode,
                    onClick = null,
                    enabled = rowEnabled,
                )
                Text(mode.label, modifier = Modifier.weight(1f))
            }
        }
    }
}

private fun loadLauncherAppOptions(context: Context): List<LauncherAppShortcut> {
    val packageManager = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
    }
    return packageManager.queryIntentActivities(intent, 0)
        .mapNotNull { resolveInfo ->
            val packageName = resolveInfo.activityInfo?.packageName ?: return@mapNotNull null
            val displayName = resolveInfo.loadLabel(packageManager)?.toString()?.trim().orEmpty()
            if (displayName.isBlank()) return@mapNotNull null
            LauncherAppShortcut(displayName = displayName, packageName = packageName)
        }
        .distinctBy { it.packageName }
        .sortedBy { it.displayName.lowercase() }
}

private fun Context.hasPlacedWidgets(): Boolean {
    val appWidgetManager = AppWidgetManager.getInstance(this)
    val componentName = ComponentName(this, YWidgetReceiver::class.java)
    return appWidgetManager.getAppWidgetIds(componentName).isNotEmpty()
}

private fun Context.hasLocationPermission(): Boolean {
    return ContextCompat.checkSelfPermission(
        this,
        Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
}

@Composable
private fun DisplayStyleMenu(
    selected: DisplayStyle,
    onSelected: (DisplayStyle) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { expanded = true }) {
        Text(selected.label)
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DisplayStyle.entries.forEach { style ->
            DropdownMenuItem(
                text = { Text(style.label) },
                onClick = {
                    expanded = false
                    onSelected(style)
                },
            )
        }
    }
}

@Composable
private fun CountMenu(
    selected: Int,
    onSelected: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { expanded = true }) {
        Text("${selected}件")
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        (3..8).forEach { count ->
            DropdownMenuItem(
                text = { Text("${count}件") },
                onClick = {
                    expanded = false
                    onSelected(count)
                },
            )
        }
    }
}

@Composable
private fun IntervalMenu(
    selected: Long,
    enabled: Boolean = true,
    onSelected: (Long) -> Unit,
) {
    val intervals = listOf(
        10L to "10分",
        15L to "15分",
        30L to "30分",
        60L to "1時間",
    )
    val selectedLabel = intervals.firstOrNull { it.first == selected }?.second ?: "1時間"
    var expanded by remember { mutableStateOf(false) }

    OutlinedButton(enabled = enabled, onClick = { expanded = true }) {
        Text(selectedLabel)
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        intervals.forEach { (minutes, label) ->
            DropdownMenuItem(
                text = { Text(label) },
                onClick = {
                    expanded = false
                    onSelected(minutes)
                },
            )
        }
    }
}
