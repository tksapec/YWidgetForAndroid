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

    @Test
    fun maximumSupportedPersonalProfileCountEncodesAndDecodesSymmetrically() {
        val structurallyLargestProfile = profile.copy(
            selectedCategories = NewsCategory.entries.map { it.name },
            launcherAppSlots = (0..2).map { slot ->
                LauncherAppSlot(slot, LauncherAppShortcut("App $slot", "com.example.app$slot"))
            },
            fixedLocationQuery = "r".repeat(256),
            newsIncludeKeywords = listOf("a".repeat(128), "b".repeat(128), "c".repeat(128), "d".repeat(125)).joinToString(","),
            newsExcludeKeywords = listOf("e".repeat(128), "f".repeat(128), "g".repeat(128), "h".repeat(125)).joinToString(","),
        )
        val personal = structurallyLargestProfile.copy(overrides = SettingsBackupOverrides(
            updateIntervalMinutes = structurallyLargestProfile.updateIntervalMinutes,
            weatherLocationMode = structurallyLargestProfile.weatherLocationMode,
            fixedLocationQuery = structurallyLargestProfile.fixedLocationQuery,
            weatherForecastEnabled = structurallyLargestProfile.weatherForecastEnabled,
            rainAlertEnabled = structurallyLargestProfile.rainAlertEnabled,
            newsManagementEnabled = structurallyLargestProfile.newsManagementEnabled,
            newsUnreadOnly = structurallyLargestProfile.newsUnreadOnly,
            newsIncludeKeywords = structurallyLargestProfile.newsIncludeKeywords,
            newsExcludeKeywords = structurallyLargestProfile.newsExcludeKeywords,
        ))
        val backup = SettingsBackupDocument(
            common = structurallyLargestProfile,
            personalProfiles = List(MAX_SETTINGS_BACKUP_PROFILES) { personal },
        )
        val encoded = encodeSettingsBackup(backup)
        assertTrue("maximum supported profile count must be encodable", encoded != null)
        assertTrue(encoded!!.toByteArray(Charsets.UTF_8).size <= MAX_SETTINGS_BACKUP_BYTES)
        assertEquals(backup, decodeSettingsBackup(encoded))
        assertNull(encodeSettingsBackup(backup.copy(personalProfiles = backup.personalProfiles + personal)))
    }

    @Test
    fun maximumValidUtf8ProfileRoundTripsWithinTheByteLimit() {
        val unicodeProfile = profile.copy(
            fixedLocationQuery = "東京".repeat(128),
            newsIncludeKeywords = listOf("東".repeat(126), "京".repeat(126), "雨".repeat(126), "雲".repeat(126)).joinToString(","),
            newsExcludeKeywords = listOf("西".repeat(126), "北".repeat(126), "南".repeat(126), "風".repeat(126)).joinToString(","),
        )
        val encoded = encodeSettingsBackup(SettingsBackupDocument(common = unicodeProfile))!!
        assertTrue(encoded.toByteArray(Charsets.UTF_8).size <= MAX_SETTINGS_BACKUP_BYTES)
        assertEquals(unicodeProfile, decodeSettingsBackup(encoded)?.common)
        assertNull(decodeSettingsBackup(ByteArray(MAX_SETTINGS_BACKUP_BYTES + 1) { ' '.code.toByte() }))
    }
}
