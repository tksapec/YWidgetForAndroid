package com.tksapec.ywidget.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.ByteArrayInputStream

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
        val backup = SettingsBackupDocument(
            common = profile,
            personalProfiles = listOf(profile.copy(
                updateIntervalMinutes = 30L,
                overrides = SettingsBackupOverrides(updateIntervalMinutes = 30L),
            )),
        )
        val encoded = encodeSettingsBackup(backup)!!
        assertEquals(backup, decodeSettingsBackup(encoded))
        assertNull(decodeSettingsBackup(encoded.replace("\"schemaVersion\":2", "\"schemaVersion\":3")))
        assertNull(decodeSettingsBackup(encoded.replace("\"common\":", "\"unknownCredential\":\"x\",\"common\":")))
    }

    @Test
    fun v1ValuesRemainLegacyEffectiveValuesAndStrictInputRejectsMalformedStructure() {
        val legacy = SettingsBackupDocument(schemaVersion = 1, common = profile, personalProfiles = listOf(profile))
        val encoded = encodeSettingsBackup(legacy)!!
        assertEquals(legacy, decodeSettingsBackup(encoded))
        val duplicateEscapedKey = "\"schemaVersion\":1,\"schemaV" + "\\" + "u0065rsion\":1"
        assertNull(decodeSettingsBackup(encoded.replaceFirst("\"schemaVersion\":1", duplicateEscapedKey)))
        assertNull(decodeSettingsBackup(byteArrayOf(0xC3.toByte(), 0x28)))
        assertNull(readSettingsBackupBytes(ByteArrayInputStream(ByteArray(MAX_SETTINGS_BACKUP_BYTES + 1))))
        assertNull(decodeSettingsBackup("[".repeat(MAX_SETTINGS_BACKUP_JSON_DEPTH + 2) + "0" + "]".repeat(MAX_SETTINGS_BACKUP_JSON_DEPTH + 2)))
        assertNull(decodeSettingsBackup("{\"extra\":[" + (0 until MAX_SETTINGS_BACKUP_JSON_ELEMENTS).joinToString(",") { "0" } + "]}"))
        assertNull(readSettingsBackupBytes(object : ByteArrayInputStream(byteArrayOf(1, 2, 3)) {
            override fun read(target: ByteArray, offset: Int, length: Int): Int {
                if (pos >= 2) throw java.io.IOException("interrupted")
                return super.read(target, offset, minOf(length, 2 - pos))
            }
        }))
    }

    @Test
    fun boundedReaderHandlesZeroLengthReadsWithoutLosingBytes() {
        val bytes = "{\"value\":1}".toByteArray()
        val input = object : ByteArrayInputStream(bytes) {
            private var first = true
            override fun read(target: ByteArray, offset: Int, length: Int): Int {
                if (first) { first = false; return 0 }
                return super.read(target, offset, length)
            }
        }
        assertEquals(bytes.toList(), readSettingsBackupBytes(input)?.toList())
        assertFalse(readSettingsBackupBytes(object : ByteArrayInputStream(ByteArray(0)) {
            override fun read(): Int = -1
        })!!.isNotEmpty())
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
        val commonInterval = profile.copy(updateIntervalMinutes = 60L)
        assertNull(encodeSettingsBackup(SettingsBackupDocument(
            common = commonInterval,
            personalProfiles = listOf(profile.copy(
                updateIntervalMinutes = 30L,
                overrides = SettingsBackupOverrides(updateIntervalMinutes = null),
            )),
        )))
        assertNull(encodeSettingsBackup(SettingsBackupDocument(
            common = commonInterval,
            personalProfiles = listOf(profile.copy(
                updateIntervalMinutes = 30L,
                overrides = SettingsBackupOverrides(updateIntervalMinutes = 60L),
            )),
        )))
    }
}
