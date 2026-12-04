package com.tksapec.ywidget.data

/** Stable semantic identity shared by storage projection and refresh owners. */
internal fun effectiveWeatherSettingsFingerprint(settings: WidgetSettings): String = listOf(
    settings.weatherLocationMode.name, settings.fixedLocationQuery.trim(),
    settings.fixedLatitude?.toString().orEmpty(), settings.fixedLongitude?.toString().orEmpty(),
).joinToString("|")

internal fun effectiveWeatherSettingsFingerprint(common: WidgetSettings, personalized: Boolean, config: UserWidgetConfig?): String {
    val mode = config?.weatherLocationModeOverride ?: common.weatherLocationMode
    val query = config?.fixedLocationQueryOverride ?: common.fixedLocationQuery
    val inheritsCommonFixedPoint = mode == common.weatherLocationMode && query.trim() == common.fixedLocationQuery.trim()
    return listOf(mode.name, query.trim(),
        common.fixedLatitude.takeIf { inheritsCommonFixedPoint }?.toString().orEmpty(),
        common.fixedLongitude.takeIf { inheritsCommonFixedPoint }?.toString().orEmpty()).joinToString("|")
}

internal fun effectiveRainSettingsFingerprint(settings: WidgetSettings): String =
    "${effectiveWeatherSettingsFingerprint(settings)}|${settings.rainAlertEnabled}"

internal fun effectiveRainSettingsFingerprint(common: WidgetSettings, personalized: Boolean, config: UserWidgetConfig?): String =
    "${effectiveWeatherSettingsFingerprint(common, personalized, config)}|${config?.rainAlertEnabledOverride ?: common.rainAlertEnabled}"

internal fun settingsUseCommonWeatherCache(common: WidgetSettings, effective: WidgetSettings): Boolean =
    effectiveWeatherSettingsFingerprint(common) == effectiveWeatherSettingsFingerprint(effective)

internal fun settingsUseCommonRainCache(common: WidgetSettings, effective: WidgetSettings): Boolean =
    effectiveRainSettingsFingerprint(common) == effectiveRainSettingsFingerprint(effective)
