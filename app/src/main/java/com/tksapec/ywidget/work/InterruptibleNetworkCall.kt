package com.tksapec.ywidget.work

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

internal suspend fun <T> runInterruptibleNetworkCall(block: () -> T): T =
    runInterruptible(Dispatchers.IO, block)
