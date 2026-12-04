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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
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
import com.tksapec.ywidget.data.canToggleCategory
import com.tksapec.ywidget.data.updateCategorySelection
import com.tksapec.ywidget.widget.YWidgetReceiver
import com.tksapec.ywidget.widget.safeUpdateAll
import com.tksapec.ywidget.work.RainAlertWorker
import com.tksapec.ywidget.work.RefreshWorker
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

class MainActivity : ComponentActivity() {
    private val preferences by lazy { WidgetPreferences(this) }
    private val settingsOperationMessage = mutableStateOf<String?>(null)
    private val settingsOperationMutex = Mutex()
    private var latestCategoryOperationId = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (hasPlacedWidgets()) {
            lifecycleScope.launch {
                try {
                    RefreshWorker.schedulePeriodicFromSettings(this@MainActivity)
                    RainAlertWorker.scheduleFromSettings(this@MainActivity)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    settingsOperationMessage.value = "バックグラウンド更新を予約できませんでした"
                    android.util.Log.w("MainActivity", "Could not restore background schedules")
                }
            }
        }

        setContent {
            val settingsState by preferences.settingsFlow
                .map<WidgetSettings, SettingsLoadState> { SettingsLoadState.Loaded(it) }
                .catch { emit(SettingsLoadState.Failed) }
                .collectAsStateWithLifecycle(initialValue = SettingsLoadState.Loading)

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
                        is SettingsLoadState.Loaded -> SettingsScreen(
                        settings = state.settings,
                        operationMessageState = settingsOperationMessage,
                        onCategoriesChanged = { categories, operationId, report ->
                            latestCategoryOperationId = maxOf(latestCategoryOperationId, operationId)
                            lifecycleScope.launch {
                                if (operationId == latestCategoryOperationId) {
                                    settingsOperationMessage.value = "カテゴリ設定を保存しています…"
                                }
                                try {
                                    settingsOperationMutex.withLock {
                                        preferences.updateSelectedCategories(categories)
                                    }
                                    report(true)
                                    val message = enqueueImmediateRefresh()
                                    if (operationId == latestCategoryOperationId) {
                                        settingsOperationMessage.value = message ?: "カテゴリ設定を保存しました"
                                    }
                                } catch (error: CancellationException) {
                                    report(false)
                                    throw error
                                } catch (_: Exception) {
                                    report(false)
                                    if (operationId == latestCategoryOperationId) {
                                        settingsOperationMessage.value = "カテゴリ設定を保存できませんでした"
                                    }
                                    android.util.Log.w("MainActivity", "Could not save categories")
                                }
                            }
                        },
                        onDisplayCountSelected = { count ->
                            lifecycleScope.launch {
                                settingsOperationMessage.value = "表示件数を保存しています…"
                                try {
                                    preferences.updateDisplayCount(count)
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
                            lifecycleScope.launch {
                                settingsOperationMessage.value = "表示スタイルを保存しています…"
                                try {
                                    preferences.updateDisplayStyle(style)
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
                            lifecycleScope.launch {
                                try {
                                    preferences.updateInterval(minutes)
                                    if (this@MainActivity.hasPlacedWidgets()) {
                                        RefreshWorker.schedulePeriodicFromSettings(this@MainActivity)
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
                            lifecycleScope.launch {
                                settingsOperationMessage.value = "天気地域設定を保存しています…"
                                try {
                                    preferences.updateWeatherLocationMode(mode)
                                    settingsOperationMessage.value = if (mode == WeatherLocationMode.Disabled) {
                                        RainAlertWorker.scheduleFromSettings(this@MainActivity)
                                        if (safeUpdateAll(this@MainActivity)) "天気表示を無効にしました"
                                        else "設定を保存しましたが、ウィジェット表示を更新できませんでした"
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
                            lifecycleScope.launch {
                                settingsOperationMessage.value = "雨予報設定を保存しています…"
                                try {
                                    preferences.updateRainAlertEnabled(enabled)
                                    if (enabled) {
                                        RainAlertWorker.enqueueImmediateIfConfigured(this@MainActivity)
                                    } else {
                                        RainAlertWorker.cancelAndAwait(this@MainActivity)
                                    }
                                    settingsOperationMessage.value = if (safeUpdateAll(this@MainActivity)) {
                                        if (enabled) "雨予報を有効にしました" else "雨予報を無効にしました"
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
                        onFixedLocationSaved = { query, report ->
                            lifecycleScope.launch {
                                var settingsSaved = false
                                try {
                                    if (!preferences.updateFixedLocationSettings(query)) {
                                        report(FixedLocationSaveResult(saved = false, scheduled = false, rendered = false, message = "固定地域を入力してください"))
                                        return@launch
                                    }
                                    settingsSaved = true
                                    val refreshOutcome = enqueueImmediateRefreshDetailed()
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
                                    report(FixedLocationSaveResult(saved = false, scheduled = false, rendered = false, message = "固定地域を保存できませんでした"))
                                }
                            }
                        },
                        onLauncherAppSlotsChanged = { slots, report ->
                            lifecycleScope.launch {
                                try {
                                    if (!preferences.updateLauncherAppSlots(slots)) {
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
                            lifecycleScope.launch {
                                settingsOperationMessage.value = "更新を予約しています…"
                                val message = enqueueImmediateRefresh()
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

    private suspend fun enqueueImmediateRefresh(): String? {
        return enqueueImmediateRefreshDetailed().message
    }

    private suspend fun enqueueImmediateRefreshDetailed(): ImmediateRefreshOutcome {
        try {
            if (!hasPlacedWidgets()) {
                return ImmediateRefreshOutcome(NO_WIDGETS_MESSAGE, scheduled = false, rendered = false)
            }
            RefreshWorker.enqueueImmediateByUser(this)
            RainAlertWorker.enqueueImmediateIfConfigured(this)
            return ImmediateRefreshOutcome(
                message = REFRESH_ENQUEUED_MESSAGE,
                scheduled = true,
                rendered = safeUpdateAll(this),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return ImmediateRefreshOutcome(
                message = "更新を予約できませんでした。通信状態を確認して再度お試しください。",
                scheduled = false,
                rendered = safeUpdateAll(this),
            )
        }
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
    operationMessageState: androidx.compose.runtime.MutableState<String?>,
    onCategoriesChanged: (Set<NewsCategory>, Long, (Boolean) -> Unit) -> Unit,
    onDisplayCountSelected: (Int) -> Unit,
    onDisplayStyleSelected: (DisplayStyle) -> Unit,
    onIntervalSelected: (Long, (String?) -> Unit) -> Unit,
    onWeatherLocationModeSelected: (WeatherLocationMode) -> Unit,
    onRainAlertEnabledChanged: (Boolean) -> Unit,
    onFixedLocationSaved: (String, (FixedLocationSaveResult) -> Unit) -> Unit,
    onLauncherAppSlotsChanged: (List<LauncherAppSlot>, (String?) -> Unit) -> Unit,
    onRefreshStateReset: () -> Unit,
    onRefreshNow: ((String?) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var appRefreshKey by remember { mutableStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) appRefreshKey++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val launcherAppOptions by produceState(emptyList(), context, appRefreshKey) {
        try {
            value = withContext(Dispatchers.IO) { loadLauncherAppOptions(context) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            value = emptyList()
        }
    }
    var fixedLocationInput by rememberSaveable { mutableStateOf(settings.fixedLocationQuery) }
    var fixedLocationEdited by rememberSaveable { mutableStateOf(false) }
    var fixedLocationSaveOperation by rememberSaveable { mutableStateOf(0L) }
    androidx.compose.runtime.LaunchedEffect(settings.fixedLocationQuery) {
        if (!fixedLocationEdited) fixedLocationInput = settings.fixedLocationQuery
    }
    var operationMessage by operationMessageState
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text(
            text = "YWidget 設定",
            style = MaterialTheme.typography.titleLarge,
        )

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

        Text("ニュース表示", style = MaterialTheme.typography.titleMedium)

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

        SettingRow(label = "更新間隔") {
            IntervalMenu(
                selected = settings.updateIntervalMinutes,
                onSelected = { minutes ->
                    operationMessage = "更新間隔を保存しています…"
                    onIntervalSelected(minutes) { operationMessage = it }
                },
            )
        }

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

        Text("天気・雨予報", style = MaterialTheme.typography.titleMedium)

        SettingBlock(label = "天気地域") {
            WeatherLocationSelector(
                selected = settings.weatherLocationMode,
                locationGranted = locationGranted,
                onSelected = onWeatherLocationModeSelected,
            )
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
                            enabled = settings.weatherLocationMode != WeatherLocationMode.Disabled,
                            role = Role.Checkbox,
                            onValueChange = onRainAlertEnabledChanged,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = settings.rainAlertEnabled,
                        onCheckedChange = null,
                        enabled = settings.weatherLocationMode != WeatherLocationMode.Disabled,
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
                onValueChange = {
                    fixedLocationInput = it
                    fixedLocationEdited = true
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("例: 東京都新宿区") },
            )
            Button(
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
                enabled = fixedLocationInput.isNotBlank(),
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
    onSelected: (WeatherLocationMode) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        WeatherLocationMode.entries.forEach { mode ->
            val enabled = mode != WeatherLocationMode.Current || locationGranted
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(
                        selected = selected == mode,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = { onSelected(mode) },
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = selected == mode,
                    onClick = null,
                    enabled = enabled,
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

    OutlinedButton(onClick = { expanded = true }) {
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
