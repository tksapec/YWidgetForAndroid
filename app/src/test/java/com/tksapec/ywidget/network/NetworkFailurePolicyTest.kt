package com.tksapec.ywidget.network

import java.io.IOException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkFailurePolicyTest {
    @Test
    fun retryClassificationUsesTypedHttpStatusAndPreservesFormatFailurePolicy() {
        assertTrue(isTransientNetworkFailure(RssHttpException(429)))
        assertTrue(isTransientNetworkFailure(WeatherHttpException(503)))
        assertTrue(isTransientNetworkFailure(YahooRainHttpException(408)))
        assertFalse(isTransientNetworkFailure(RssHttpException(404)))
        assertFalse(isTransientNetworkFailure(WeatherDataException("invalid data")))
        assertFalse(isTransientNetworkFailure(RssParseException("invalid xml")))
        assertFalse(isTransientNetworkFailure(EmptyRssException("top")))
        assertFalse(isTransientNetworkFailure(YahooRainParseException("invalid response")))
    }

    @Test
    fun networkIoRemainsRetryableWithoutParsingExceptionMessages() {
        assertTrue(isTransientNetworkFailure(java.net.SocketTimeoutException()))
        assertTrue(isTransientNetworkFailure(IOException("network failure")))
        assertTrue(isTransientNetworkFailure(RssTransportException(IOException("private detail"))))
    }
}
