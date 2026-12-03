package com.tksapec.ywidget.network

import com.tksapec.ywidget.data.NewsCategory
import com.tksapec.ywidget.data.NewsItem
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.HttpURLConnection
import java.net.URL
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

class RssClient {
    fun fetch(category: NewsCategory): List<NewsItem> {
        return fetch(category, URL(category.rssUrl).openConnection() as HttpURLConnection)
    }

    internal fun fetch(category: NewsCategory, connection: HttpURLConnection): List<NewsItem> {
        val items = try {
            executeHttpRequest(URL(category.rssUrl), MAX_RSS_BYTES) { connection }.use { response ->
                if (response.responseCode !in 200..299) throw RssHttpException(response.responseCode)
                try { response.openBody().use { parse(it) } }
                catch (_: ResponseTooLargeException) { throw RssResponseTooLargeException() }
            }
        } catch (error: RedirectException) {
            connection.disconnect()
            throw RssRedirectException()
        } catch (error: IOException) {
            if (error is RssException) throw error
            connection.disconnect()
            throw RssTransportException(error)
        }
        if (items.isEmpty()) throw EmptyRssException(category.name)
        return items
    }

    internal fun parse(inputStream: InputStream): List<NewsItem> {
        val bounded = BoundedInputStream(inputStream, MAX_RSS_BYTES)
        var streamReadFailure: IOException? = null
        try {
            val probe = ByteArray(1)
            var probeCount: Int
            do {
                probeCount = try {
                    bounded.read(probe)
                } catch (error: IOException) {
                    throw RssTransportException(error)
                }
            } while (probeCount == 0)
            if (probeCount < 0) return emptyList()
            val parserInput = object : InputStream() {
                private var first = probe[0].toInt() and 0xff
                override fun read(): Int {
                    if (first >= 0) {
                        val value = first
                        first = -1
                        return value
                    }
                    return try {
                        bounded.read()
                    } catch (error: IOException) {
                        streamReadFailure = error
                        if (error is ResponseTooLargeException) throw IOException("RSS size limit", error)
                        throw error
                    }
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (length == 0) return 0
                    if (first >= 0) {
                        buffer[offset] = first.toByte()
                        first = -1
                        return 1
                    }
                    return try {
                        bounded.read(buffer, offset, length)
                    } catch (error: IOException) {
                        streamReadFailure = error
                        if (error is ResponseTooLargeException) throw IOException("RSS size limit", error)
                        throw error
                    }
                }
            }
            val items = mutableListOf<NewsItem>()
            val parser = try {
                secureXmlReader()
            } catch (_: Exception) {
                throw RssParseException("RSS parser security features are unavailable")
            }
            parser.contentHandler = object : DefaultHandler() {
                private var insideItem = false
                private var currentTitle: String? = null
                private var currentLink: String? = null
                private var itemsSeen = 0
                private var titleSeen = false
                private var linkSeen = false
                private var depth = 0
                private var activeField: String? = null
                private var fieldText: StringBuilder? = null

                override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                    depth++
                    if (depth > MAX_XML_DEPTH) throw SAXException("RSS XML nesting limit exceeded")
                    val name = localName.orEmpty().ifBlank { qName.orEmpty() }
                    when (name) {
                        "item" -> {
                            if (insideItem) throw SAXException("Nested RSS item")
                            if (++itemsSeen > MAX_RSS_ITEMS) throw SAXException("RSS item limit exceeded")
                            insideItem = true
                        }
                        "title" -> if (insideItem) {
                            if (titleSeen) throw SAXException("Duplicate RSS item title")
                            titleSeen = true
                            activeField = name
                            fieldText = StringBuilder()
                        }
                        "link" -> if (insideItem) {
                            if (linkSeen) throw SAXException("Duplicate RSS item link")
                            linkSeen = true
                            activeField = name
                            fieldText = StringBuilder()
                        }
                    }
                }

                override fun characters(characters: CharArray, start: Int, length: Int) {
                    val text = fieldText ?: return
                    val fieldLimit = if (activeField == "title") MAX_RSS_FIELD_CHARS else MAX_RSS_URL_CHARS
                    val remaining = fieldLimit + 1 - text.length
                    if (remaining > 0) text.append(characters, start, minOf(length, remaining))
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    val name = localName.orEmpty().ifBlank { qName.orEmpty() }
                    if (name == activeField) {
                        val value = fieldText?.toString()?.trim()
                        if (name == "title") currentTitle = value else if (name == "link") currentLink = value
                        activeField = null
                        fieldText = null
                    }
                    if (name == "item") {
                        val title = currentTitle
                        val link = currentLink
                        if (!title.isNullOrBlank() && title.length <= MAX_RSS_FIELD_CHARS && !link.isNullOrBlank() &&
                            link.length <= MAX_RSS_URL_CHARS && isSafeArticleUrl(link)) {
                            items += NewsItem(title = title, url = link)
                        }
                        insideItem = false
                        currentTitle = null
                        currentLink = null
                        titleSeen = false
                        linkSeen = false
                    }
                    depth--
                }
            }
            parser.entityResolver = org.xml.sax.EntityResolver { _, _ ->
                throw SAXException("External XML entities are prohibited")
            }
            parser.errorHandler = object : DefaultHandler() {
                override fun error(error: org.xml.sax.SAXParseException) = throw error
                override fun fatalError(error: org.xml.sax.SAXParseException) = throw error
            }
            parser.parse(InputSource(parserInput).apply { encoding = "UTF-8" })
            if (bounded.consumedBytes == MAX_RSS_BYTES) bounded.read()
            return items
        } catch (error: Exception) {
            if (error is RssException) throw error
            if (bounded.oversized || error is ResponseTooLargeException || hasResponseTooLargeCause(error)) {
                throw RssResponseTooLargeException()
            }
            streamReadFailure?.let { throw RssTransportException(it) }
            throw RssParseException(error)
        }
    }

    private fun hasResponseTooLargeCause(error: Throwable): Boolean {
        var cause = error.cause
        while (cause != null) {
            if (cause is ResponseTooLargeException) return true
            cause = cause.cause
        }
        return false
    }

    private fun isSafeArticleUrl(value: String): Boolean {
        if (value.any { it.code < 0x20 || it.code == 0x7f }) return false
        return try {
            val uri = URI(value)
            uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
                (uri.port == -1 || uri.port in 1..65535)
        } catch (_: Exception) { false }
    }

    private fun secureXmlReader() = SAXParserFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        setFeature(DISALLOW_DOCTYPE, true)
        setFeature(EXTERNAL_GENERAL_ENTITIES, false)
        setFeature(EXTERNAL_PARAMETER_ENTITIES, false)
        setFeature(LOAD_EXTERNAL_DTD, false)
    }.newSAXParser().xmlReader

    companion object {
        private const val MAX_RSS_BYTES = 2L * 1024 * 1024
        private const val MAX_RSS_ITEMS = 200
        private const val MAX_XML_DEPTH = 64
        private const val MAX_RSS_FIELD_CHARS = 16 * 1024
        private const val MAX_RSS_URL_CHARS = 4 * 1024
        private const val DISALLOW_DOCTYPE = "http://apache.org/xml/features/disallow-doctype-decl"
        private const val EXTERNAL_GENERAL_ENTITIES = "http://xml.org/sax/features/external-general-entities"
        private const val EXTERNAL_PARAMETER_ENTITIES = "http://xml.org/sax/features/external-parameter-entities"
        private const val LOAD_EXTERNAL_DTD = "http://apache.org/xml/features/nonvalidating/load-external-dtd"
    }
}

sealed class RssException(message: String, cause: Throwable? = null) : IOException(message, cause)

class RssHttpException(val responseCode: Int) : RssException("RSS HTTP $responseCode")

open class RssParseException(message: String = "RSS XML parse error", @Suppress("UNUSED_PARAMETER") cause: Throwable? = null) :
    RssException(message) {
    constructor(cause: Throwable) : this("RSS XML parse error", cause)
}

class RssResponseTooLargeException : RssParseException("RSS response exceeded its size limit")

class RssRedirectException : RssParseException("RSS redirect rejected")

class RssTransportException(@Suppress("UNUSED_PARAMETER") cause: Throwable) : RssException("RSS request failed")

class EmptyRssException(category: String) : RssException("RSS empty: $category")
