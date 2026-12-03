package com.tksapec.ywidget.work

import com.tksapec.ywidget.data.NewsCategory
import com.tksapec.ywidget.data.NewsItem
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun fetchNewsBatchPreservingPartial(
    categories: List<NewsCategory>,
    categoryTimeoutMillis: Long,
    totalTimeoutMillis: Long,
    fetchCategory: suspend (NewsCategory) -> List<NewsItem>,
): List<Result<List<NewsItem>>> = supervisorScope {
    val requests = categories.map { category ->
        async(Dispatchers.IO) {
            try {
                val result = withTimeoutOrNull(categoryTimeoutMillis) { fetchCategory(category) }
                    ?: throw SocketTimeoutException("RSS category timeout: ${category.name}")
                Result.success(result)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            }
        }
    }

    val allResults = withTimeoutOrNull(totalTimeoutMillis) {
        requests.awaitAll()
    }
    if (allResults != null) return@supervisorScope allResults

    requests.mapIndexed { index, request ->
        if (request.isCompleted && !request.isCancelled) {
            runCatching { request.await() }.getOrElse { Result.failure(it) }
        } else {
            request.cancel()
            Result.failure(SocketTimeoutException("RSS total timeout: ${categories[index].name}"))
        }
    }
}
