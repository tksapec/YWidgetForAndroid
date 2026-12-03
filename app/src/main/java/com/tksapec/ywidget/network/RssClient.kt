package com.tksapec.ywidget.network

import com.tksapec.ywidget.data.NewsCategory
import com.tksapec.ywidget.data.NewsItem
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.HttpURLConnection
import java.net.URL
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.XMLReader
import org.xml.sax.ext.DefaultHandler2
import org.xml.sax.helpers.DefaultHandler
import kotlinx.coroutines.CancellationException

class RssClient internal constructor(
    private val xmlReaderProvider: () -> XMLReader = { createAndroidCompatibleXmlReader() },
) {
    fun fetch(category: NewsCategory): List<NewsItem> {
        return fetch(category) { url -> url.openConnection() as HttpURLConnection }
    }

    internal fun fetch(category: NewsCategory, connectionFactory: (URL) -> HttpURLConnection): List<NewsItem> {
        val items = try {
            executeHttpRequest(URL(category.rssUrl), MAX_RSS_BYTES, connectionFactory).use { response ->
                if (response.responseCode !in 200..299) throw RssHttpException(response.responseCode)
                try { response.openBody().use { parse(it) } }
                catch (_: ResponseTooLargeException) { throw RssResponseTooLargeException() }
            }
        } catch (error: RedirectException) {
            throw RssRedirectException()
        } catch (_: HttpProtocolException) {
            throw RssParseException("RSS response encoding or compression is invalid")
        } catch (error: IOException) {
            if (error is RssException) throw error
            if (error is EOFException || error is java.util.zip.ZipException) {
                throw RssParseException("RSS response compression is invalid")
            }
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
                xmlReaderProvider()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                throw RssParseException("RSS parser is unavailable")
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
                private var fieldDepth = -1
                private var itemDepth = -1
                private var itemNamespace = ""

                override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                    depth++
                    if (depth > MAX_XML_DEPTH) throw SAXException("RSS XML nesting limit exceeded")
                    val name = localName.orEmpty().ifBlank { qName.orEmpty() }
                    when (name) {
                        "item" -> {
                            if (insideItem) throw SAXException("Nested RSS item")
                            if (++itemsSeen > MAX_RSS_ITEMS) throw SAXException("RSS item limit exceeded")
                            insideItem = true
                            itemDepth = depth
                            itemNamespace = uri.orEmpty()
                        }
                        "title" -> if (insideItem && depth == itemDepth + 1 && uri.orEmpty() == itemNamespace) {
                            if (titleSeen) throw SAXException("Duplicate RSS item title")
                            titleSeen = true
                            activeField = name
                            fieldDepth = depth
                            fieldText = StringBuilder()
                        }
                        "link" -> if (insideItem && depth == itemDepth + 1 && uri.orEmpty() == itemNamespace) {
                            if (linkSeen) throw SAXException("Duplicate RSS item link")
                            linkSeen = true
                            activeField = name
                            fieldDepth = depth
                            fieldText = StringBuilder()
                        }
                    }
                }

                override fun characters(characters: CharArray, start: Int, length: Int) {
                    val text = fieldText ?: return
                    val fieldLimit = if (activeField == "title") MAX_RSS_FIELD_CHARS else MAX_RSS_URL_CHARS
                    if (length > fieldLimit - text.length) throw SAXException("RSS item field limit exceeded")
                    text.append(characters, start, length)
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    val name = localName.orEmpty().ifBlank { qName.orEmpty() }
                    if (depth == fieldDepth && name == activeField) {
                        val value = fieldText?.toString()?.trim()
                        if (name == "title") currentTitle = value else if (name == "link") currentLink = value
                        activeField = null
                        fieldDepth = -1
                        fieldText = null
                    }
                    if (insideItem && depth == itemDepth && name == "item" && uri.orEmpty() == itemNamespace) {
                        val title = currentTitle
                        val link = currentLink
                        if (!title.isNullOrBlank() && title.length <= MAX_RSS_FIELD_CHARS && !link.isNullOrBlank() &&
                            link.length <= MAX_RSS_URL_CHARS && isSafeArticleUrl(link)) {
                            items += NewsItem(title = title, url = link)
                        }
                        insideItem = false
                        itemDepth = -1
                        itemNamespace = ""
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
            try {
                parser.setFeature(EXTERNAL_GENERAL_ENTITIES, false)
                parser.setFeature(EXTERNAL_PARAMETER_ENTITIES, false)
                if (parser.getFeature(EXTERNAL_GENERAL_ENTITIES) || parser.getFeature(EXTERNAL_PARAMETER_ENTITIES)) {
                    throw SAXException("External XML entities are enabled")
                }
                parser.setProperty(LEXICAL_HANDLER, object : DefaultHandler2() {
                    override fun startDTD(name: String?, publicId: String?, systemId: String?) {
                        throw SAXException("DOCTYPE declarations are prohibited")
                    }
                })
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                throw RssParseException("RSS parser security features are unavailable")
            }
            parser.errorHandler = object : DefaultHandler() {
                override fun error(error: org.xml.sax.SAXParseException) = throw error
                override fun fatalError(error: org.xml.sax.SAXParseException) = throw error
            }
            parser.parse(InputSource(parserInput).apply { encoding = "UTF-8" })
            if (bounded.consumedBytes == MAX_RSS_BYTES) {
                try {
                    bounded.read()
                } catch (error: ResponseTooLargeException) {
                    throw error
                } catch (error: IOException) {
                    throw RssTransportException(error)
                }
            }
            return items
        } catch (error: Exception) {
            if (error is CancellationException) throw error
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

    companion object {
        private const val MAX_RSS_BYTES = 2L * 1024 * 1024
        private const val MAX_RSS_ITEMS = 200
        private const val MAX_XML_DEPTH = 64
        private const val MAX_RSS_FIELD_CHARS = 16 * 1024
        private const val MAX_RSS_URL_CHARS = 4 * 1024
        private const val EXTERNAL_GENERAL_ENTITIES = "http://xml.org/sax/features/external-general-entities"
        private const val EXTERNAL_PARAMETER_ENTITIES = "http://xml.org/sax/features/external-parameter-entities"
        private const val LEXICAL_HANDLER = "http://xml.org/sax/properties/lexical-handler"

        private fun createAndroidCompatibleXmlReader(): XMLReader {
            val factory = SAXParserFactory.newInstance().apply {
                isNamespaceAware = true
                isValidating = false
            }
            val reader = factory.newSAXParser().xmlReader
            reader.setFeature(EXTERNAL_GENERAL_ENTITIES, false)
            reader.setFeature(EXTERNAL_PARAMETER_ENTITIES, false)
            if (reader.getFeature(EXTERNAL_GENERAL_ENTITIES) || reader.getFeature(EXTERNAL_PARAMETER_ENTITIES)) {
                throw SAXException("External XML entities are enabled")
            }
            return reader
        }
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
