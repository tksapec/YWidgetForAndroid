package com.tksapec.ywidget.network

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import com.tksapec.ywidget.data.NewsCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RssClientTest {
    private val client = RssClient()

    private class FakeRssConnection : HttpURLConnection(java.net.URL("https://example.com/rss")) {
        var responseCodeValue = 200
        var responseCodeReadCount = 0
        var errorStreamRead = false
        var disconnected = false
        var inputFailure = false

        override fun connect() = Unit
        override fun disconnect() {
            disconnected = true
        }
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int {
            responseCodeReadCount += 1
            return responseCodeValue
        }
        override fun getErrorStream(): InputStream? {
            errorStreamRead = true
            return ByteArrayInputStream("private upstream body".toByteArray())
        }
        override fun getInputStream(): InputStream {
            if (inputFailure) {
                return object : InputStream() {
                    override fun read(): Int = throw IOException("upstream body must not be exposed")
                }
            }
            return ByteArrayInputStream(
                "<rss><channel><item><title>Title</title><link>https://example.com/a</link></item></channel></rss>"
                    .toByteArray(),
            )
        }
    }

    @Test
    fun fetchAppliesConnectionTimeoutsBeforeReadingResponse() {
        val connection = FakeRssConnection()

        client.fetch(NewsCategory.Top, connection)

        assertEquals(10_000, connection.connectTimeout)
        assertEquals(10_000, connection.readTimeout)
        assertTrue(connection.disconnected)
    }

    @Test
    fun nonSuccessResponseDoesNotReadErrorBodyAndDisconnects() {
        val connection = FakeRssConnection().apply { responseCodeValue = 503 }

        val error = runCatching { client.fetch(NewsCategory.Top, connection) }.exceptionOrNull()

        assertTrue(!connection.errorStreamRead)
        assertEquals(1, connection.responseCodeReadCount)
        assertTrue(error is RssHttpException)
        assertEquals(503, (error as RssHttpException).responseCode)
        assertEquals("RSS HTTP 503", error.message)
        assertTrue(!error.message.orEmpty().contains("private upstream body"))
        assertTrue(connection.disconnected)
    }

    @Test
    fun inputFailureStillDisconnects() {
        val connection = FakeRssConnection().apply {
            inputFailure = true
        }

        val error = runCatching { client.fetch(NewsCategory.Top, connection) }.exceptionOrNull()

        assertTrue(error is RssTransportException)
        assertTrue(connection.disconnected)
    }

    @Test
    fun parseReturnsNewsItems() {
        val xml = """<rss><channel><item><title>日本語 &amp; <![CDATA[見出し]]></title><link>https://example.com/a</link></item></channel></rss>"""

        val items = client.parse(ByteArrayInputStream(xml.toByteArray()))

        assertEquals(1, items.size)
        assertEquals("日本語 & 見出し", items.single().title)
    }

    @Test
    fun malformedXmlIsReportedAsParseError() {
        val error = runCatching {
            client.parse(ByteArrayInputStream("<rss><item></rss>".toByteArray()))
        }.exceptionOrNull()

        assertTrue(error is RssParseException)
    }

    @Test
    fun rssFailureTypesRemainDistinct() {
        assertEquals("RSS HTTP 500", RssHttpException(500).message)
        assertEquals("RSS empty: Top", EmptyRssException("Top").message)
    }

    @Test fun rejectsDoctypeAndOversizedDocument() {
        val doctype = """<!DOCTYPE rss [<!ENTITY x "local-entity">]><rss><channel><item><title>&x;</title><link>https://example.com/</link></item></channel></rss>"""
        assertTrue(runCatching { client.parse(ByteArrayInputStream(doctype.toByteArray())) }.exceptionOrNull() is RssParseException)
        val large = "<rss><channel>" + " ".repeat(2 * 1024 * 1024) + "</channel></rss>"
        assertTrue(runCatching { client.parse(ByteArrayInputStream(large.toByteArray())) }.exceptionOrNull() is RssResponseTooLargeException)
    }

    @Test fun rejectsExcessiveItemsAndUnsafeExternalUrls() {
        val many = (0..200).joinToString(prefix = "<rss><channel>", postfix = "</channel></rss>") { "<item><title>$it</title><link>https://example.com/$it</link></item>" }
        assertTrue(runCatching { client.parse(ByteArrayInputStream(many.toByteArray())) }.exceptionOrNull() is RssParseException)
        for (url in listOf("https://u:p@example.com/a", "https://example.com:bad/a", "https://example.com/a\nheader:x")) {
            val xml = "<rss><channel><item><title>A</title><link>$url</link></item></channel></rss>"
            assertTrue(url, runCatching { client.parse(ByteArrayInputStream(xml.toByteArray())) }.getOrNull().isNullOrEmpty())
        }
    }

    @Test fun rejectsDuplicateItemFieldsAndKeepsMissingFieldsOutOfResults() {
        val duplicate = "<rss><channel><item><title>One</title><title>Two</title><link>https://example.com/a</link></item></channel></rss>"
        assertTrue(runCatching { client.parse(ByteArrayInputStream(duplicate.toByteArray())) }.exceptionOrNull() is RssParseException)
        val missing = "<rss><channel><item><title>One</title></item><item><link>https://example.com/b</link></item></channel></rss>"
        assertTrue(client.parse(ByteArrayInputStream(missing.toByteArray())).isEmpty())
    }
}
