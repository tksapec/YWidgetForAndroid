package com.tksapec.ywidget.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupTest {
    private val profile = SettingsBackupProfile(
        selectedCategories = listOf(NewsCategory.Top.name),
        displayCount = 4,
        displayStyle = DisplayStyle.Standard.name,
        launcherAppSlots = emptyLauncherAppSlots(),
        updateIntervalMinutes = 60,
        weatherLocationMode = WeatherLocationMode.Disabled.name,
        fixedLocationQuery = "",
        weatherForecastEnabled = false,
        rainAlertEnabled = false,
        newsManagementEnabled = false,
        newsUnreadOnly = false,
        newsIncludeKeywords = "",
        newsExcludeKeywords = "",
        economyModeEnabled = false,
    )

    @Test
    fun versionedBackupRoundTripsOnlyAllowlistedSettings() {
        val backup = SettingsBackupDocument(common = profile, personalProfiles = listOf(profile))
        val encoded = encodeSettingsBackup(backup)!!
        assertEquals(backup, decodeSettingsBackup(encoded))
        assertNull(decodeSettingsBackup(encoded.replace("\"schemaVersion\":1", "\"schemaVersion\":2")))
        assertNull(decodeSettingsBackup(encoded.replace("\"common\":", "\"unknownCredential\":\"x\",\"common\":")))
    }

    @Test
    fun rejectsOversizedAndInvalidConfigurationWithoutPartialDecode() {
        assertNull(decodeSettingsBackup(" ".repeat(MAX_SETTINGS_BACKUP_BYTES + 1)))
        assertNull(encodeSettingsBackup(SettingsBackupDocument(common = profile.copy(displayCount = 9))))
        assertNull(encodeSettingsBackup(SettingsBackupDocument(common = profile.copy(newsIncludeKeywords = "one\ntwo"))))
        val incompleteFixedRegion = profile.copy(weatherLocationMode = WeatherLocationMode.Fixed.name)
        assertNull(encodeSettingsBackup(SettingsBackupDocument(common = incompleteFixedRegion)))
        assertNull(encodeSettingsBackup(SettingsBackupDocument(
            common = profile,
            personalProfiles = listOf(incompleteFixedRegion),
        )))
        assertTrue(validateSettingsBackup(SettingsBackupDocument(common = profile)))
    }
}
