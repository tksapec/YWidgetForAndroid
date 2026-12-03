package com.tksapec.ywidget.network

import com.tksapec.ywidget.data.isRetryableHttpStatus
import java.io.IOException

internal fun isTransientNetworkFailure(error: Throwable): Boolean = when (error) {
    is RssHttpException -> isRetryableHttpStatus(error.responseCode)
    is WeatherHttpException -> isRetryableHttpStatus(error.responseCode)
    is YahooRainHttpException -> isRetryableHttpStatus(error.responseCode)
    is RssParseException,
    is EmptyRssException,
    is WeatherDataException,
    is YahooRainParseException,
    -> false
    is IOException -> true
    else -> false
}
