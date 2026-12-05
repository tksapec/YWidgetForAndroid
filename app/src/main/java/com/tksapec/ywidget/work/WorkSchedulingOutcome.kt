package com.tksapec.ywidget.work

import kotlinx.coroutines.CancellationException

internal enum class WorkSchedulingStatus {
    Scheduled,
    NotRequired,
    Unavailable,
    Failed,
}

internal enum class WorkSchedulingUnavailableReason {
    YahooClientIdMissing,
}

internal data class WorkSchedulingOutcome(
    val status: WorkSchedulingStatus,
    val unavailableReason: WorkSchedulingUnavailableReason? = null,
) {
    val isAcceptable: Boolean
        get() = status == WorkSchedulingStatus.Scheduled || status == WorkSchedulingStatus.NotRequired

    fun userMessage(): String = when (status) {
        WorkSchedulingStatus.Scheduled -> "バックグラウンド更新を予約しました"
        WorkSchedulingStatus.NotRequired -> "自動更新の対象がないため予約していません"
        WorkSchedulingStatus.Unavailable -> when (unavailableReason) {
            WorkSchedulingUnavailableReason.YahooClientIdMissing -> "雨予報はYahoo Client ID未設定のため予約できません"
            null -> "バックグラウンド更新を予約できる状態ではありません"
        }
        WorkSchedulingStatus.Failed -> "バックグラウンド更新の予約に失敗しました"
    }

    fun requireAcceptable() {
        check(isAcceptable) { userMessage() }
    }

    companion object {
        val Scheduled = WorkSchedulingOutcome(WorkSchedulingStatus.Scheduled)
        val NotRequired = WorkSchedulingOutcome(WorkSchedulingStatus.NotRequired)
        val Failed = WorkSchedulingOutcome(WorkSchedulingStatus.Failed)
        val YahooClientIdMissing = WorkSchedulingOutcome(
            WorkSchedulingStatus.Unavailable,
            WorkSchedulingUnavailableReason.YahooClientIdMissing,
        )
    }
}

internal fun combineWorkSchedulingOutcomes(vararg outcomes: WorkSchedulingOutcome): WorkSchedulingOutcome = when {
    outcomes.any { it.status == WorkSchedulingStatus.Failed } -> WorkSchedulingOutcome.Failed
    outcomes.any { it.status == WorkSchedulingStatus.Unavailable } ->
        outcomes.first { it.status == WorkSchedulingStatus.Unavailable }
    outcomes.any { it.status == WorkSchedulingStatus.Scheduled } -> WorkSchedulingOutcome.Scheduled
    else -> WorkSchedulingOutcome.NotRequired
}

/** Converts WorkManager operation failures to an explicit result without swallowing coroutine cancellation. */
internal suspend fun captureWorkSchedulingOutcome(
    action: suspend () -> WorkSchedulingOutcome,
): WorkSchedulingOutcome = try {
    action()
} catch (error: CancellationException) {
    throw error
} catch (_: Exception) {
    WorkSchedulingOutcome.Failed
}

internal suspend fun awaitWorkSchedulingOperation(
    awaitOperation: suspend () -> Unit,
): WorkSchedulingOutcome = captureWorkSchedulingOutcome {
    awaitOperation()
    WorkSchedulingOutcome.Scheduled
}
