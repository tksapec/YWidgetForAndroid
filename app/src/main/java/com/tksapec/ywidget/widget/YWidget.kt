package com.tksapec.ywidget.widget

import android.appwidget.AppWidgetManager
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.tksapec.ywidget.data.HEAVY_RAIN_THRESHOLD_MM_PER_HOUR
import com.tksapec.ywidget.data.LauncherAppShortcut
import com.tksapec.ywidget.data.NewsItem
import com.tksapec.ywidget.data.openNewsArticleAndRecordRead
import com.tksapec.ywidget.data.RainAlertLevel
import com.tksapec.ywidget.data.RefreshResult
import com.tksapec.ywidget.data.WeatherLocationMode
import com.tksapec.ywidget.data.WidgetPreferences
import com.tksapec.ywidget.data.WidgetSettings
import com.tksapec.ywidget.data.CURRENT_LOCATION_UNAVAILABLE_MESSAGE
import com.tksapec.ywidget.data.LOCATION_PERMISSION_DENIED_MESSAGE
import com.tksapec.ywidget.data.effectiveRainAlertLevel
import com.tksapec.ywidget.data.effectiveUpdateIntervalMinutes
import com.tksapec.ywidget.data.hasStaleRefreshState
import com.tksapec.ywidget.data.isAllowedExternalUrl
import com.tksapec.ywidget.data.isEffectiveRainAlertFresh
import com.tksapec.ywidget.data.isNewsRefreshingActive
import com.tksapec.ywidget.data.isRefreshQueuedActive
import com.tksapec.ywidget.data.isWeatherRefreshingActive
import com.tksapec.ywidget.data.rainIntensityLabel
import com.tksapec.ywidget.data.refreshDiagnosticSummary
import com.tksapec.ywidget.data.remainingRainMinutes
import com.tksapec.ywidget.data.weatherIconForCode
import com.tksapec.ywidget.work.RefreshWorker
import com.tksapec.ywidget.work.WidgetRefreshSetupWorker
import java.text.BreakIterator
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class YWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val preferences = WidgetPreferences(context)
        val storedSettings = preferences.currentSettingsForWidget(appWidgetId)
        val settingsFlow = glanceSettingsFlow(preferences.settingsFlowForWidget(appWidgetId)) {
            context.hasCurrentLocationPermission()
        }
        val initialSettings = storedSettings.forGlanceDisplay(context.hasCurrentLocationPermission())
        provideContent {
            val latestSettings = settingsFlow.collectAsState(initial = initialSettings).value
            YWidgetContent(settings = latestSettings, appWidgetId = appWidgetId)
        }
    }
}

internal fun glanceSettingsFlow(
    source: Flow<WidgetSettings>,
    hasCurrentLocationPermission: () -> Boolean,
): Flow<WidgetSettings> = source.map { settings ->
    settings.forGlanceDisplay(hasCurrentLocationPermission())
}

private fun WidgetSettings.forGlanceDisplay(hasCurrentLocationPermission: Boolean): WidgetSettings {
    if (weatherLocationMode != WeatherLocationMode.Current || hasCurrentLocationPermission) return this
    return copy(
        weatherCode = null,
        temperatureCelsius = null,
        weatherUpdatedAtMillis = 0L,
        locationLabel = null,
        lastWeatherError = LOCATION_PERMISSION_DENIED_LABEL,
        rainAlertLevel = RainAlertLevel.None,
        rainAlertMinutesUntilRain = null,
        rainAlertRainAtMillis = null,
        rainAlertRainfallMmPerHour = null,
        rainAlertUpdatedAtMillis = 0L,
        lastRainAlertError = "雨予報用の位置情報を取得できません",
    )
}

private fun Context.hasCurrentLocationPermission(): Boolean =
    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

suspend fun safeUpdateAll(context: Context): Boolean {
    val preferences = WidgetPreferences(context)
    logWidgetState("before updateAll", preferences)
    val result = performWidgetUpdate(
        updateAll = { YWidget().updateAll(context) },
        saveSuccess = { preferences.saveWidgetUpdateSuccess() },
        saveError = { preferences.saveWidgetUpdateError(it) },
        logUpdateError = { Log.e("YWidget", "Failed to update Glance widgets (${it.javaClass.simpleName})") },
        logPersistenceError = { Log.w("YWidget", "Failed to persist widget update diagnostics (${it.javaClass.simpleName})") },
    )
    logWidgetState(if (result) "after updateAll success" else "after updateAll failure", preferences)
    return result
}

suspend fun redrawAllWidgetsAfterRefreshFinished(context: Context): Boolean {
    val preferences = WidgetPreferences(context)
    logWidgetState("before refresh-finished redraw", preferences)
    return safeUpdateAll(context)
}

private suspend fun logWidgetState(stage: String, preferences: WidgetPreferences) {
    try {
        Log.d("YWidget", "$stage: ${preferences.currentSettings().refreshDiagnosticSummary()}")
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w("YWidget", "Failed to read widget state for $stage (${error.javaClass.simpleName})")
    }
}

internal suspend fun performWidgetUpdate(
    updateAll: suspend () -> Unit,
    saveSuccess: suspend () -> Unit,
    saveError: suspend (String) -> Unit,
    logUpdateError: (Throwable) -> Unit = {},
    logPersistenceError: (Throwable) -> Unit = {},
): Boolean {
    val updateError = try {
        updateAll()
        null
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        error
    }
    if (updateError != null) {
        logUpdateError(updateError)
        try {
            saveError(WIDGET_UPDATE_ERROR_MESSAGE)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logPersistenceError(error)
        }
        return false
    }
    try {
        saveSuccess()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        logPersistenceError(error)
    }
    return true
}

internal const val WIDGET_UPDATE_ERROR_MESSAGE = "ウィジェット更新失敗"

@Composable
private fun YWidgetContent(settings: WidgetSettings, appWidgetId: Int) {
    val style = settings.displayStyle
    val widgetWidthDp = LocalSize.current.width.value
    val compactVerticalSpacing = shouldUseCompactVerticalSpacing(LocalSize.current.height.value)
    val now = System.currentTimeMillis()
    val rainDisplay = rainAlertDisplay(settings, now)
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ColorProvider(Color(0xFF151515)))
            .cornerRadius(16.dp)
            .padding(
                horizontal = 12.dp,
                vertical = if (compactVerticalSpacing) 2.dp else (8 + style.verticalPaddingDp).dp,
            ),
    ) {
        Header(settings, now, appWidgetId)
        Spacer(GlanceModifier.height(if (compactVerticalSpacing) 1.dp else 4.dp))
        Divider()
        if (rainDisplay != null) {
            Spacer(GlanceModifier.height(if (compactVerticalSpacing) 1.dp else 4.dp))
            RainAlertBar(rainDisplay, compactVerticalSpacing, appWidgetId, settings.widgetInstanceIncarnation)
            Spacer(GlanceModifier.height(if (compactVerticalSpacing) 1.dp else 4.dp))
        } else {
            Spacer(GlanceModifier.height(if (compactVerticalSpacing) 1.dp else 2.dp))
        }
        NewsList(
            settings = settings,
            now = now,
        )
        BottomActions(settings, now, widgetWidthDp)
    }
}

@Composable
private fun Header(settings: WidgetSettings, now: Long, appWidgetId: Int) {
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderTitle(settings)
        WeatherText(settings, now, appWidgetId)
        Box(
            modifier = GlanceModifier.size(48.dp).clickable(actionRunCallback<RefreshAction>()),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "\u21BB",
                style = TextStyle(
                    color = ColorProvider(Color.White),
                    fontSize = 18.sp,
                    textAlign = TextAlign.Center,
                ),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun RowScope.HeaderTitle(settings: WidgetSettings) {
    val categories = truncateWidgetLabel(
        settings.selectedCategories.joinToString("/") { it.label },
        maxClusters = 14,
    )
    Text(
        text = "Yahoo!\u30CB\u30E5\u30FC\u30B9  $categories",
        modifier = GlanceModifier
            .defaultWeight()
            .clickable(actionRunCallback<OpenYahooAppAction>()),
        style = TextStyle(
            color = ColorProvider(Color.White),
            fontSize = settings.displayStyle.headerFontSp.sp,
            fontWeight = FontWeight.Bold,
        ),
        maxLines = 1,
    )
}

@Composable
private fun RowScope.WeatherText(settings: WidgetSettings, now: Long, appWidgetId: Int) {
    val display = weatherDisplay(settings, now) ?: return
    val context = LocalContext.current
    val currentPermission = settings.weatherLocationMode != WeatherLocationMode.Current ||
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    Text(
        text = display.text,
        modifier = GlanceModifier
            .padding(end = 4.dp)
            .let { base ->
                if (currentPermission) {
                    base.clickable(
                        actionStartActivity(
                            intent = Intent(LocalContext.current, com.tksapec.ywidget.MainActivity::class.java)
                                .putExtra("com.tksapec.ywidget.EXTRA_WIDGET_ID", appWidgetId)
                                .putExtra("com.tksapec.ywidget.EXTRA_WIDGET_INCARNATION", settings.widgetInstanceIncarnation)
                                .putExtra("com.tksapec.ywidget.EXTRA_DETAIL", "weather"),
                            parameters = actionParametersOf(),
                        ),
                    )
                } else {
                    base
                }
            },
        style = TextStyle(
            color = ColorProvider(if (display.isWarning) Color(0xFFFFC268) else Color(0xFFE4E4E4)),
            fontSize = display.fontSizeSp.sp,
        ),
        maxLines = 1,
    )
}

internal data class WeatherDisplay(
    val text: String,
    val isWarning: Boolean,
    val fontSizeSp: Int,
)

private const val LOCATION_PERMISSION_DENIED_LABEL = "位置情報が許可されていません"

internal fun weatherDisplay(settings: WidgetSettings, now: Long): WeatherDisplay? {
    if (settings.weatherLocationMode == WeatherLocationMode.Disabled) return null
    if (!settings.weatherEnabled) return WeatherDisplay("天気OFF", isWarning = false, fontSizeSp = 11)
    val code = settings.weatherCode
    val temperature = settings.temperatureCelsius
    val error = settings.lastWeatherError
    val refreshing = settings.isWeatherRefreshingActive(now)
    if (code == null || temperature == null) {
        if (refreshing) {
            return WeatherDisplay("\u5929\u6C17\u66F4\u65B0\u4E2D...", isWarning = false, fontSizeSp = 11)
        }
        val message = when (error) {
            LOCATION_PERMISSION_DENIED_LABEL, LOCATION_PERMISSION_DENIED_MESSAGE -> "位置権限なし"
            CURRENT_LOCATION_UNAVAILABLE_MESSAGE, "現在地取得失敗", "現在地を取得できませんでした" -> "現在地未取得"
            null -> "天気未取得"
            else -> "天気取得失敗"
        }
        return WeatherDisplay(message, isWarning = error != null, fontSizeSp = 11)
    }

    val location = settings.locationLabel?.takeIf { it.isNotBlank() }
        ?.let { "${truncateWidgetLabel(it, maxClusters = 5)} " }.orEmpty()
    val weather = "$location${weatherIconForCode(code)} ${temperature.toInt()}\u2103"
    val intervalMillis = effectiveUpdateIntervalMinutes(
        settings.updateIntervalMinutes,
        settings.economyModeEnabled,
    ).coerceAtMost(Long.MAX_VALUE / 60_000L) * 60_000L
    val weatherIsStale = settings.weatherUpdatedAtMillis <= 0L ||
        settings.weatherUpdatedAtMillis > now ||
        now - settings.weatherUpdatedAtMillis >= intervalMillis
    return when {
        error == LOCATION_PERMISSION_DENIED_LABEL || error == LOCATION_PERMISSION_DENIED_MESSAGE -> WeatherDisplay("$weather / \u6A29\u9650\u306A\u3057", isWarning = true, fontSizeSp = 10)
        error != null -> WeatherDisplay("$weather / \u66F4\u65B0\u5931\u6557", isWarning = true, fontSizeSp = 10)
        weatherIsStale -> WeatherDisplay("$weather / \u53E4\u3044", isWarning = true, fontSizeSp = 10)
        else -> WeatherDisplay(weather, isWarning = false, fontSizeSp = 12)
    }
}

internal fun truncateWidgetLabel(value: String, maxClusters: Int = 5): String {
    if (maxClusters <= 0 || value.isEmpty()) return ""
    val iterator = BreakIterator.getCharacterInstance(Locale.ROOT)
    iterator.setText(value)
    val clusters = mutableListOf<StringBuilder>()
    var start = iterator.first()
    var end = iterator.next()
    while (end != BreakIterator.DONE) {
        val segment = value.substring(start, end)
        val first = segment.codePointAt(0)
        val lastCluster = clusters.lastOrNull()?.toString().orEmpty()
        val lastCodePoint = if (lastCluster.isNotEmpty()) lastCluster.codePointBefore(lastCluster.length) else null
        val type = Character.getType(first)
        val isExtend = type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt() ||
            first in 0xFE00..0xFE0F || first in 0xE0100..0xE01EF || first in 0x1F3FB..0x1F3FF ||
            first in 0xE0020..0xE007F
        val isRegionalPair = first in 0x1F1E6..0x1F1FF &&
            lastCluster.codePointCount(0, lastCluster.length) == 1 &&
            lastCluster.codePointAt(0) in 0x1F1E6..0x1F1FF
        val joinsCurrent = clusters.isNotEmpty() &&
            (isExtend || first == 0x200D || lastCodePoint == 0x200D || isRegionalPair)
        if (joinsCurrent) {
            clusters.last().append(segment)
        } else {
            if (clusters.size == maxClusters) return clusters.joinToString("") { it.toString() } + "…"
            clusters += StringBuilder(segment)
        }
        start = end
        end = iterator.next()
    }
    return clusters.joinToString("") { it.toString() }
}

internal data class RainAlertDisplay(
    val text: String,
    val level: RainAlertLevel,
    val isHeavy: Boolean,
)

internal fun rainAlertDisplay(settings: WidgetSettings, now: Long): RainAlertDisplay? {
    if (!settings.rainAlertEnabled) return null
    val storedLevel = settings.rainAlertLevel
    if (storedLevel == RainAlertLevel.None) return null

    val minutes = remainingRainMinutes(settings.rainAlertRainAtMillis, now)
        ?: settings.rainAlertMinutesUntilRain
    val effectiveLevel = effectiveRainAlertLevel(
        storedLevel = storedLevel,
        rainAtMillis = settings.rainAlertRainAtMillis,
        fallbackMinutesUntilRain = settings.rainAlertMinutesUntilRain,
        nowMillis = now,
    )
    if (
        !isEffectiveRainAlertFresh(
            storedLevel = storedLevel,
            updatedAtMillis = settings.rainAlertUpdatedAtMillis,
            rainAtMillis = settings.rainAlertRainAtMillis,
            fallbackMinutesUntilRain = settings.rainAlertMinutesUntilRain,
            nowMillis = now,
        )
    ) {
        return null
    }

    val rainfallValue = settings.rainAlertRainfallMmPerHour
    val rainfall = rainfallValue
        ?.let { String.format(Locale.US, "%.1f mm/h", it) }
        .orEmpty()
    val suffix = rainfall.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
    val intensity = rainIntensityLabel(rainfallValue)
    val rainWording = intensity ?: "雨"
    val timing = when {
        minutes == null || minutes <= 0 -> "まもなく"
        else -> "${minutes}分以内に"
    }
    val text = when (effectiveLevel) {
        RainAlertLevel.Raining -> "☔ 現在${rainWording}が降っています$suffix"
        RainAlertLevel.Imminent,
        RainAlertLevel.Soon,
        -> if (settings.rainAlertNearbyOnly) {
            "☔ 周辺で${timing}${rainWording}$suffix"
        } else {
            "☔ ${timing}${rainWording}$suffix"
        }
        RainAlertLevel.Watch -> "☂ ${timing}${rainWording}の可能性$suffix"
        RainAlertLevel.None -> return null
    }
    return RainAlertDisplay(
        text = text,
        level = effectiveLevel,
        isHeavy = rainfallValue != null && rainfallValue >= HEAVY_RAIN_THRESHOLD_MM_PER_HOUR,
    )
}

internal fun rainAlertUsesDarkForeground(level: RainAlertLevel, isHeavy: Boolean): Boolean =
    !isHeavy && (level == RainAlertLevel.Soon || level == RainAlertLevel.Watch)

@Composable
private fun RainAlertBar(display: RainAlertDisplay, compactVerticalSpacing: Boolean, appWidgetId: Int, incarnation: String?) {
    val background = when {
        display.isHeavy -> Color(0xFFC62828)
        display.level == RainAlertLevel.Raining -> Color(0xFFC62828)
        display.level == RainAlertLevel.Imminent -> Color(0xFFBF360C)
        display.level == RainAlertLevel.Soon -> Color(0xFFEF6C00)
        display.level == RainAlertLevel.Watch -> Color(0xFFF9A825)
        else -> Color.Transparent
    }
    val foreground = if (rainAlertUsesDarkForeground(display.level, display.isHeavy)) {
        Color(0xFF151515)
    } else {
        Color.White
    }
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .clickable(actionStartActivity(
                intent = Intent(LocalContext.current, com.tksapec.ywidget.MainActivity::class.java)
                    .putExtra("com.tksapec.ywidget.EXTRA_WIDGET_ID", appWidgetId)
                    .putExtra("com.tksapec.ywidget.EXTRA_WIDGET_INCARNATION", incarnation)
                    .putExtra("com.tksapec.ywidget.EXTRA_DETAIL", "rain"),
                parameters = actionParametersOf(),
            ))
            .background(ColorProvider(background))
            .cornerRadius(7.dp)
            .padding(horizontal = 8.dp, vertical = if (compactVerticalSpacing) 2.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = display.text,
            style = TextStyle(
                color = ColorProvider(foreground),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun BottomActions(settings: WidgetSettings, now: Long, widgetWidthDp: Float) {
    val packageManager = LocalContext.current.packageManager
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val launcherApps = settings.launcherAppSlots
            .sortedBy { it.slotIndex }
            .mapNotNull { it.app }
            .filter { app ->
                try {
                    packageManager.getPackageInfo(app.packageName, 0)
                    true
                } catch (_: PackageManager.NameNotFoundException) {
                    false
                }
            }
        val launcherLabelClusters = launcherLabelClustersForCount(launcherApps.size, widgetWidthDp)
        launcherApps.forEach { app -> LauncherAppButton(app, launcherLabelClusters) }
        Text(
            text = widgetFooterStatus(settings, now),
            modifier = GlanceModifier
                .defaultWeight()
                .padding(horizontal = 6.dp),
            style = TextStyle(
                color = ColorProvider(
                    if (
                        settings.lastNewsError == null &&
                        settings.lastWeatherError == null &&
                        settings.lastRefreshResult !in setOf(RefreshResult.PartialSuccess, RefreshResult.Failed, RefreshResult.Cancelled) &&
                        !settings.isNewsRefreshingActive(now) &&
                        !settings.isRefreshQueuedActive(now) &&
                        !settings.hasStaleRefreshState(now)
                    ) {
                        Color(0xFFB8B8B8)
                    } else {
                        Color(0xFFFFC268)
                    },
                ),
                fontSize = 10.sp,
                textAlign = TextAlign.End,
            ),
            maxLines = 1,
        )
        TodayButton(now)
    }
}

internal fun launcherLabelClustersForCount(appCount: Int, widgetWidthDp: Float): Int {
    if (widgetWidthDp >= 360f) {
        return when (appCount) {
            3 -> 7
            2 -> 8
            1 -> 9
            else -> 5
        }
    }
    if (widgetWidthDp >= 300f) {
        return when (appCount) {
            3 -> 4
            2 -> 5
            1 -> 6
            else -> 5
        }
    }
    return when (appCount) {
        3 -> 3
        2 -> 4
        1 -> 5
        else -> 5
    }
}

@Composable
private fun RowScope.LauncherAppButton(app: LauncherAppShortcut, maxClusters: Int) {
    Text(
        text = truncateWidgetLabel(app.displayName, maxClusters),
        modifier = GlanceModifier
            .padding(horizontal = 2.dp, vertical = 4.dp)
            .defaultWeight()
            .clickable(openLauncherAppAction(app.packageName)),
        style = TextStyle(
            color = ColorProvider(Color(0xFFE4E4E4)),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        ),
        maxLines = 1,
    )
}

@Composable
private fun RowScope.TodayButton(nowMillis: Long) {
    Text(
        text = "${todayDateLabel(nowMillis)} \u4F55\u306E\u65E5",
        modifier = GlanceModifier
            .padding(horizontal = 2.dp, vertical = 4.dp)
            .clickable(actionRunCallback<OpenTodayWikipediaAction>()),
        style = TextStyle(
            color = ColorProvider(Color(0xFFE4E4E4)),
            fontSize = 11.sp,
        ),
        maxLines = 1,
    )
}

@Composable
private fun ColumnScope.NewsList(settings: WidgetSettings, now: Long) {
    val modifier = GlanceModifier.defaultWeight().fillMaxWidth()
    val news = newsForDisplay(settings)

    if (news.isEmpty()) {
        Box(
            modifier = modifier,
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (settings.newsFilteredEmpty) "条件に一致する記事がありません" else emptyNewsText(settings, now),
                style = TextStyle(
                    color = ColorProvider(Color(0xFFE4E4E4)),
                    fontSize = 13.sp,
                ),
                maxLines = 1,
            )
        }
        return
    }

    LazyColumn(modifier = modifier) {
        items(news) { item ->
            Text(
                text = "${if (settings.newsNewUrls.contains(item.url)) "NEW · " else "\u30FB"}${item.title}",
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .padding(vertical = if (shouldUseCompactVerticalSpacing(LocalSize.current.height.value)) {
                        0.dp
                    } else {
                        settings.displayStyle.verticalPaddingDp.dp
                    })
                    .clickable(openUrlAction(item.url)),
                style = TextStyle(
                    color = ColorProvider(Color(0xFFF2F2F2)),
                    fontSize = settings.displayStyle.itemFontSp.sp,
                ),
                maxLines = 1,
            )
        }
    }
}

internal fun newsForDisplay(settings: WidgetSettings): List<NewsItem> {
    return settings.news.take(settings.displayCount)
}

@Composable
private fun Divider() {
    Box(
        modifier = GlanceModifier
            .fillMaxWidth()
            .height(1.dp)
            .background(ColorProvider(Color(0xFF2A2A2A))),
    ) {}
}

private val UrlParameterKey = ActionParameters.Key<String>("url")
private val PackageNameParameterKey = ActionParameters.Key<String>("package_name")
private const val YAHOO_APP_PACKAGE = "jp.co.yahoo.android.yjtop"
private const val YAHOO_TOP_URL = "https://www.yahoo.co.jp/"

private fun openUrlAction(url: String) = actionRunCallback<OpenUrlAction>(
    actionParametersOf(UrlParameterKey to url),
)

private fun openLauncherAppAction(packageName: String) = actionRunCallback<OpenLauncherAppAction>(
    actionParametersOf(PackageNameParameterKey to packageName),
)

internal fun statusText(settings: WidgetSettings, now: Long): String {
    if (settings.refreshQueued) {
        return if (settings.pendingNewsRetryCategories.isNotEmpty() || settings.pendingWeatherRetry) {
            "\u518D\u8A66\u884C\u5F85\u3061"
        } else {
            "\u66F4\u65B0\u4E88\u7D04\u4E2D..."
        }
    }
    if (settings.hasStaleRefreshState(now)) return "\u524D\u56DE\u66F4\u65B0\u304C\u4E2D\u65AD\u3055\u308C\u307E\u3057\u305F"
    if (settings.lastRefreshResult == RefreshResult.Stale) return "\u524D\u56DE\u66F4\u65B0\u304C\u4E2D\u65AD\u3055\u308C\u307E\u3057\u305F"
    if (settings.isNewsRefreshingActive(now) || settings.isWeatherRefreshingActive(now)) {
        return if (settings.lastRefreshFinishedAtMillis > 0L) {
            "\u66F4\u65B0\u4E2D / \u6700\u7D42: ${formatUpdatedAt(settings.lastRefreshFinishedAtMillis)}"
        } else when {
            settings.newsRefreshing && !settings.weatherRefreshing -> "\u30CB\u30E5\u30FC\u30B9\u66F4\u65B0\u4E2D..."
            settings.weatherRefreshing && !settings.newsRefreshing -> "\u5929\u6C17\u66F4\u65B0\u4E2D..."
            else -> "\u66F4\u65B0\u4E2D..."
        }
    }
    when (settings.lastRefreshResult) {
        RefreshResult.PartialSuccess -> return "\u4E00\u90E8\u5931\u6557 / \u6700\u7D42: ${formatUpdatedAt(settings.lastRefreshFinishedAtMillis)}"
        RefreshResult.Failed -> return if (settings.newsUpdatedAtMillis > 0L) {
            "\u66F4\u65B0\u5931\u6557 / \u6700\u7D42\u6210\u529F: ${formatUpdatedAt(settings.newsUpdatedAtMillis)}"
        } else {
            settings.lastRefreshMessage?.takeIf { it.isNotBlank() } ?: "\u66F4\u65B0\u5931\u6557"
        }
        RefreshResult.Cancelled -> return "\u66F4\u65B0\u4E2D\u65AD"
        else -> Unit
    }
    if (settings.news.isEmpty()) {
        if (settings.isRefreshQueuedActive(now)) return "\u66F4\u65B0\u4E88\u7D04\u4E2D..."
        if (settings.isNewsRefreshingActive(now)) return "\u30CB\u30E5\u30FC\u30B9\u66F4\u65B0\u4E2D..."
    }
    if (settings.lastNewsError != null && settings.newsUpdatedAtMillis <= 0L) return "\u30CB\u30E5\u30FC\u30B9\u53D6\u5F97\u5931\u6557"
    if (settings.newsUpdatedAtMillis <= 0L) return "\u672A\u53D6\u5F97 / \u21BB\u3067\u66F4\u65B0"
    val updatedAt = formatUpdatedAt(settings.newsUpdatedAtMillis)
    return if (settings.lastNewsError == null) {
        "\u66F4\u65B0: $updatedAt"
    } else {
        "\u6700\u7D42\u6210\u529F: $updatedAt / \u66F4\u65B0\u5931\u6557"
    }
}

internal fun emptyNewsText(settings: WidgetSettings, now: Long): String {
    if (settings.isNewsRefreshingActive(now)) return "\u30CB\u30E5\u30FC\u30B9\u66F4\u65B0\u4E2D..."
    if (settings.isRefreshQueuedActive(now)) {
        return if (settings.pendingNewsRetryCategories.isNotEmpty() || settings.pendingWeatherRetry) {
            "\u518D\u8A66\u884C\u5F85\u3061"
        } else {
            "\u66F4\u65B0\u4E88\u7D04\u4E2D..."
        }
    }
    if (settings.hasStaleRefreshState(now)) return "\u524D\u56DE\u66F4\u65B0\u304C\u4E2D\u65AD\u3055\u308C\u307E\u3057\u305F"
    if (settings.lastRefreshResult == RefreshResult.Stale) return "\u524D\u56DE\u66F4\u65B0\u304C\u4E2D\u65AD\u3055\u308C\u307E\u3057\u305F"
    if (settings.lastNewsError != null) return "\u30CB\u30E5\u30FC\u30B9\u53D6\u5F97\u5931\u6557"
    return "\u672A\u53D6\u5F97 / \u21BB\u3067\u66F4\u65B0"
}

internal fun widgetFooterStatus(settings: WidgetSettings, now: Long): String {
    if (settings.refreshQueued) {
        return if (settings.pendingNewsRetryCategories.isNotEmpty() || settings.pendingWeatherRetry) "再試行" else "予約中"
    }
    if (settings.hasStaleRefreshState(now) || settings.lastRefreshResult == RefreshResult.Stale) return "中断"
    if (settings.isNewsRefreshingActive(now) || settings.isWeatherRefreshingActive(now)) return "更新中"
    return when (settings.lastRefreshResult) {
        RefreshResult.Success -> "完了 ${formatUpdatedAt(settings.lastRefreshFinishedAtMillis)}"
        RefreshResult.PartialSuccess -> "一部失敗"
        RefreshResult.Failed -> "取得失敗"
        RefreshResult.Cancelled -> "中断"
        RefreshResult.Stale -> "中断"
        null -> when {
            settings.lastNewsError != null || settings.lastWeatherError != null -> "取得失敗"
            settings.newsUpdatedAtMillis > 0L -> "更新 ${formatUpdatedAt(settings.newsUpdatedAtMillis)}"
            else -> "未取得"
        }
    }
}

private fun formatUpdatedAt(updatedAtMillis: Long): String {
    if (updatedAtMillis <= 0L) return "--:--"
    return SimpleDateFormat("HH:mm", Locale.JAPAN).format(Date(updatedAtMillis))
}

internal fun todayDateLabel(nowMillis: Long): String = SimpleDateFormat("M/d", Locale.JAPAN).apply {
    timeZone = TimeZone.getTimeZone("Asia/Tokyo")
}.format(Date(nowMillis))

private fun todayWikipediaUri(): Uri {
    val today = Calendar.getInstance(TimeZone.getTimeZone("Asia/Tokyo"), Locale.JAPAN)
    val title = "${today.get(Calendar.MONTH) + 1}\u6708${today.get(Calendar.DAY_OF_MONTH)}\u65E5"
    return Uri.Builder()
        .scheme("https")
        .authority("ja.wikipedia.org")
        .appendPath("wiki")
        .appendPath(title)
        .build()
}

class RefreshAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val appContext = context.applicationContext
        try {
            val appWidgetId = GlanceAppWidgetManager(appContext).getAppWidgetId(glanceId)
            RefreshWorker.enqueueImmediateForWidget(appContext, appWidgetId)
            safeUpdateAll(appContext)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            safeUpdateAll(appContext)
        }
    }
}

class OpenTodayWikipediaAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        context.tryStartActivity(
            Intent(Intent.ACTION_VIEW, todayWikipediaUri()).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }
}

class OpenUrlAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val url = parameters[UrlParameterKey] ?: return
        if (!isAllowedExternalUrl(url)) return
        var managementEnabled = false
        val id = try {
            val id = GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
            val settings = WidgetPreferences(context).currentSettingsForWidget(id)
            managementEnabled = settings.newsManagementEnabled
            id
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            0
        }
        val preferences = WidgetPreferences(context)
        openNewsArticleAndRecordRead(
            url = url,
            historyEnabled = managementEnabled,
            launch = { context.openYahooUrlWithFallback(it) },
            saveRead = { preferences.setManagedNewsState(it, readState = true) },
            redraw = { if (id > 0) safeUpdateAll(context) },
        )
    }
}

class OpenYahooAppAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(YAHOO_APP_PACKAGE)
            ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        if (!context.tryStartActivity(launchIntent)) {
            context.openYahooUrlWithFallback(YAHOO_TOP_URL)
        }
    }
}

class OpenLauncherAppAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val packageName = parameters[PackageNameParameterKey] ?: return
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        context.tryStartActivity(launchIntent)
    }
}

class YWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = YWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetRefreshSetupWorker.enqueue(context, refreshImmediately = true)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        WidgetRefreshSetupWorker.enqueue(context, refreshImmediately = false)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        // Reconcile after every deletion, including removal of a non-final instance.
        WidgetRefreshSetupWorker.enqueue(context, refreshImmediately = false)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetRefreshSetupWorker.enqueue(context, refreshImmediately = false)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (shouldRunWidgetRefreshSetup(intent.action)) {
            WidgetRefreshSetupWorker.enqueue(context, refreshImmediately = false)
        }
    }
}

internal fun shouldRunWidgetRefreshSetup(action: String?): Boolean = when (action) {
    "android.appwidget.action.APPWIDGET_ENABLED",
    "android.appwidget.action.APPWIDGET_UPDATE",
    Intent.ACTION_BOOT_COMPLETED,
    Intent.ACTION_MY_PACKAGE_REPLACED,
    Intent.ACTION_TIME_CHANGED,
    Intent.ACTION_TIMEZONE_CHANGED,
    -> true
    else -> false
}

private fun Context.hasPlacedWidgets(): Boolean {
    val appWidgetManager = AppWidgetManager.getInstance(this)
    val componentName = ComponentName(this, YWidgetReceiver::class.java)
    return appWidgetManager.getAppWidgetIds(componentName).isNotEmpty()
}

private fun Context.openYahooUrlWithFallback(url: String): Boolean {
    if (!isAllowedExternalUrl(url)) return false
    val uri = Uri.parse(url)
    val yahooIntent = Intent(Intent.ACTION_VIEW, uri).apply {
        setPackage(YAHOO_APP_PACKAGE)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (tryStartActivity(yahooIntent)) return true
    else {
        val fallbackIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return tryStartActivity(fallbackIntent)
    }
}

private fun Context.tryStartActivity(intent: Intent?): Boolean {
    if (intent == null) return false
    return try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    } catch (_: IllegalStateException) {
        false
    }
}

internal fun shouldUseCompactVerticalSpacing(heightDp: Float): Boolean = heightDp <= 120f
