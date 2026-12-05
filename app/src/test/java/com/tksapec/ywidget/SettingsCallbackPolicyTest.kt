package com.tksapec.ywidget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCallbackPolicyTest {
    @Test
    fun fixedLocationFailureTextDoesNotClearUnsavedInput() {
        val failure = FixedLocationSaveResult(
            saved = false,
            scheduled = false,
            rendered = false,
            message = "固定地域を保存できませんでした",
        )
        assertFalse(shouldClearFixedLocationEditedFlag(failure, 1L, 1L, "京都市", "京都市"))
    }

    @Test
    fun fixedLocationSuccessOnlyAppliesToTheSameOperationAndInput() {
        val success = FixedLocationSaveResult(true, true, true, "固定地域を保存しました")
        assertTrue(shouldClearFixedLocationEditedFlag(success, 3L, 3L, "京都市", "京都市"))
        assertFalse(shouldClearFixedLocationEditedFlag(success, 2L, 3L, "京都市", "京都市"))
        assertFalse(shouldClearFixedLocationEditedFlag(success, 3L, 3L, "京都市", "大阪市"))
    }

    @Test
    fun anOlderCategoryFailureCannotRollBackTheNewestSelection() {
        assertFalse(shouldRollbackCategoryFailure(4L, 5L))
        assertTrue(shouldRollbackCategoryFailure(5L, 5L))
    }
}
