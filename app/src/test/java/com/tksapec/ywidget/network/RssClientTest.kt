package com.tksapec.ywidget.network

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import com.tksapec.ywidget.data.NewsCategory
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.SAXNotRecognizedException
import org.xml.sax.XMLReader
import org.xml.sax.helpers.XMLFilterImpl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RssClientTest {
    private val client = RssClient()

    private class FakeRssConnection(
        url: URL = URL("https://example.com/rss"),
        var responseCodeValue: Int = 200,
        private val redirectLocation: String? = null,
        private val body: ByteArray = RSS_BODY.toByteArray(),
    ) : HttpURLConnection(url) {
        var responseCodeReadCount = 0
        var errorStreamRead = false
        var disconnected = false
        var inputFailure = false
        var streamClosed = false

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
            return object : ByteArrayInputStream(body) {
                override fun close() {
                    streamClosed = true
                    super.close()
                }
            }
        }
        override fun getHeaderField(name: String): String? = if (name.equals("Location", true)) redirectLocation else null
    }

    private class AndroidApi35LikeReader(delegate: XMLReader) : XMLFilterImpl(delegate) {
        val configuredFeatures = mutableMapOf<String, Boolean>()
        var resolverInvocations = 0
        var resolverInstalled = false

        override fun setFeature(name: String, value: Boolean) {
            if (name !in SUPPORTED_EXTERNAL_ENTITY_FEATURES || value) throw SAXNotRecognizedException(name)
            configuredFeatures[name] = value
            super.setFeature(name, value)
        }

        override fun getFeature(name: String): Boolean {
            if (name !in SUPPORTED_EXTERNAL_ENTITY_FEATURES) throw SAXNotRecognizedException(name)
            return configuredFeatures[name] ?: false
        }

        override fun setEntityResolver(resolver: org.xml.sax.EntityResolver?) {
            resolverInstalled = resolver != null
            super.setEntityResolver(if (resolver == null) null else org.xml.sax.EntityResolver { publicId, systemId ->
                resolverInvocations++
                resolver.resolveEntity(publicId, systemId)
            })
        }
    }

    @Test
    fun fetchAppliesConnectionTimeoutsBeforeReadingResponse() {
        val connection = FakeRssConnection()

        client.fetch(NewsCategory.Top) { connection }

        assertEquals(10_000, connection.connectTimeout)
        assertEquals(10_000, connection.readTimeout)
        assertTrue(connection.disconnected)
    }

    @Test
    fun nonSuccessResponseDoesNotReadErrorBodyAndDisconnects() {
        val connection = FakeRssConnection(responseCodeValue = 503)

        val error = runCatching { client.fetch(NewsCategory.Top) { connection } }.exceptionOrNull()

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

        val error = runCatching { client.fetch(NewsCategory.Top) { connection } }.exceptionOrNull()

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

    @Test
    fun androidApi35LikeSaxReaderAcceptsNamespacedRssWithoutApacheFeatures() {
        val reader = AndroidApi35LikeReader(SAXParserFactory.newInstance().newSAXParser().xmlReader)
        val androidApiCompatibleClient = RssClient { reader }
        val xml = """<rss xmlns="http://purl.org/rss/1.0/"><channel><item><title>日本語 &amp; &#x898B;&#x51FA;&#x3057; <![CDATA[記事]]></title><link>https://example.com/a</link></item></channel></rss>"""

        val items = androidApiCompatibleClient.parse(ByteArrayInputStream(xml.toByteArray()))

        assertEquals("日本語 & 見出し 記事", items.single().title)
        assertEquals(mapOf(EXTERNAL_GENERAL_ENTITIES to false, EXTERNAL_PARAMETER_ENTITIES to false), reader.configuredFeatures)
        assertTrue(reader.resolverInstalled)
        assertEquals(0, reader.resolverInvocations)
    }

    @Test
    fun androidApi35LikeSaxReaderRejectsDoctypesBeforeExternalResolutionOrEntityExpansion() {
        val payloads = listOf(
            """<!DOCTYPE rss [<!ENTITY x "expanded">]><rss><channel><item><title>&x;</title><link>https://example.com/a</link></item></channel></rss>""",
            """<!DOCTYPE rss SYSTEM "file:///not-opened"><rss><channel><item><title>external</title><link>https://example.com/a</link></item></channel></rss>""",
            """<!DOCTYPE rss [<!ENTITY % p "<!ENTITY x 'nested'>">%p;]><rss><channel><item><title>&x;</title><link>https://example.com/a</link></item></channel></rss>""",
            """<!DOCTYPE rss [<!ENTITY a "1234567890"><!ENTITY b "&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;"><!ENTITY c "&b;&b;&b;&b;&b;&b;&b;&b;&b;&b;">]><rss><channel><item><title>&c;</title><link>https://example.com/a</link></item></channel></rss>""",
        )

        for (xml in payloads) {
            val reader = AndroidApi35LikeReader(SAXParserFactory.newInstance().newSAXParser().xmlReader)
            val error = runCatching { RssClient { reader }.parse(ByteArrayInputStream(xml.toByteArray())) }.exceptionOrNull()
            assertTrue("DOCTYPE accepted or parser error escaped: $error", error is RssParseException)
            assertEquals(0, reader.resolverInvocations)
        }
    }

    @Test
    fun productionFetchCreatesFreshConnectionsPerRelativeAndAbsoluteRedirectHop() {
        val initial = URL(NewsCategory.Top.rssUrl)
        val first = FakeRssConnection(initial, responseCodeValue = 302, redirectLocation = "/rss/relative.xml")
        val secondUrl = URL(initial, "/rss/relative.xml")
        val second = FakeRssConnection(secondUrl, responseCodeValue = 307, redirectLocation = "https://news.yahoo.co.jp/rss/final.xml")
        val finalUrl = URL("https://news.yahoo.co.jp/rss/final.xml")
        val last = FakeRssConnection(finalUrl)
        val connections = listOf(first, second, last)
        val requestedUrls = mutableListOf<URL>()
        var index = 0

        val items = client.fetch(NewsCategory.Top) { url ->
            requestedUrls += url
            connections[index++]
        }

        assertEquals(listOf(initial, secondUrl, finalUrl), requestedUrls)
        assertEquals(3, index)
        assertEquals("Title", items.single().title)
        assertTrue(connections.all { it.disconnected })
        assertTrue(last.streamClosed)
    }

    @Test
    fun productionFetchRejectsRedirectLoopAndDisconnectsEveryHop() {
        val initial = URL(NewsCategory.Top.rssUrl)
        val first = FakeRssConnection(initial, responseCodeValue = 302, redirectLocation = "/rss/next.xml")
        val secondUrl = URL(initial, "/rss/next.xml")
        val second = FakeRssConnection(secondUrl, responseCodeValue = 302, redirectLocation = initial.toExternalForm())
        val connections = listOf(first, second)
        var index = 0

        val error = runCatching { client.fetch(NewsCategory.Top) { connections[index++] } }.exceptionOrNull()

        assertTrue(error is RssRedirectException)
        assertEquals(2, index)
        assertTrue(connections.all { it.disconnected })
    }

    @Test
    fun productionFetchRejectsCrossHostRedirectAndRedirectLimit() {
        val initial = URL(NewsCategory.Top.rssUrl)
        val crossHost = FakeRssConnection(initial, responseCodeValue = 302, redirectLocation = "https://example.com/rss.xml")
        val crossHostError = runCatching { client.fetch(NewsCategory.Top) { crossHost } }.exceptionOrNull()
        assertTrue(crossHostError is RssRedirectException)
        assertTrue(crossHost.disconnected)

        val hops = (0..5).map { i ->
            val current = if (i == 0) initial else URL(initial, "/hop-$i.xml")
            FakeRssConnection(current, responseCodeValue = 302, redirectLocation = "/hop-${i + 1}.xml")
        }
        var index = 0
        val limitError = runCatching { client.fetch(NewsCategory.Top) { hops[index++] } }.exceptionOrNull()
        assertTrue(limitError is RssRedirectException)
        assertEquals(6, index)
        assertTrue(hops.all { it.disconnected })
    }

    @Test
    fun rssFieldsIgnoreNestedAndForeignNamespaceTitleElements() {
        val xml = """<rss><channel><item><extension><title>wrong nested</title></extension><ext:title xmlns:ext="urn:extension">wrong foreign</ext:title><title>right</title><link>https://example.com/a</link></item></channel></rss>"""

        val items = client.parse(ByteArrayInputStream(xml.toByteArray()))

        assertEquals("right", items.single().title)
    }

    @Test
    fun rssFieldOverflowIsRejectedEvenWhenTrimmingWouldHideIt() {
        val hugeWhitespaceTitle = "ok" + " ".repeat((16 * 1024) + 2)
        val xml = "<rss><channel><item><title>$hugeWhitespaceTitle</title><link>https://example.com/a</link></item></channel></rss>"

        val error = runCatching { client.parse(ByteArrayInputStream(xml.toByteArray())) }.exceptionOrNull()

        assertTrue(error is RssParseException)
    }

    companion object {
        private const val EXTERNAL_GENERAL_ENTITIES = "http://xml.org/sax/features/external-general-entities"
        private const val EXTERNAL_PARAMETER_ENTITIES = "http://xml.org/sax/features/external-parameter-entities"
        private val SUPPORTED_EXTERNAL_ENTITY_FEATURES = setOf(EXTERNAL_GENERAL_ENTITIES, EXTERNAL_PARAMETER_ENTITIES)
        private const val RSS_BODY = "<rss><channel><item><title>Title</title><link>https://example.com/a</link></item></channel></rss>"
    }
}
