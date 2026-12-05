package com.tksapec.ywidget.network

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.zip.GZIPInputStream

internal const val USER_AGENT = "YWidgetForAndroid/1.2"
private const val CONNECT_TIMEOUT_MILLIS = 10_000
private const val READ_TIMEOUT_MILLIS = 10_000
private const val MAX_REQUEST_MILLIS = 30_000L
private const val MAX_REDIRECTS = 5

internal class ResponseTooLargeException : IOException("HTTP response exceeded its size limit")
internal class RedirectException(message: String) : RuntimeException(message)
internal class HttpProtocolException(message: String) : RuntimeException(message)

private class SourceTrackingInputStream(input: InputStream, private val expectedBytes: Long) : FilterInputStream(input) {
    var lastFailure: IOException? = null
        private set
    private var bytesRead = 0L

    override fun read(): Int = try {
        super.read().also { value -> if (value >= 0) bytesRead++ else recordTruncation() }
    } catch (error: IOException) { lastFailure = error; throw error }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = try {
        super.read(buffer, offset, length).also { count -> if (count > 0) bytesRead += count else if (count < 0) recordTruncation() }
    } catch (error: IOException) { lastFailure = error; throw error }
    override fun skip(count: Long): Long = try {
        super.skip(count).also { bytesRead += it }
    } catch (error: IOException) { lastFailure = error; throw error }

    private fun recordTruncation() {
        if (expectedBytes >= 0L && bytesRead < expectedBytes) {
            lastFailure = java.io.EOFException("HTTP response ended before declared content length")
        }
    }
}

internal class BoundedInputStream(input: InputStream, private val maxBytes: Long) : FilterInputStream(input) {
    private var bytesRead = 0L
    internal val consumedBytes: Long get() = bytesRead
    internal var oversized: Boolean = false
        private set
    init { require(maxBytes >= 0L) }

    override fun read(): Int {
        if (bytesRead == maxBytes) {
            val extra = super.read()
            if (extra < 0) return -1
            oversized = true
            throw ResponseTooLargeException()
        }
        val value = super.read()
        if (value >= 0) bytesRead++
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (offset < 0 || length < 0 || length > buffer.size - offset) throw IndexOutOfBoundsException()
        if (length == 0) return 0
        if (bytesRead == maxBytes) {
            val extra = super.read()
            if (extra < 0) return -1
            oversized = true
            throw ResponseTooLargeException()
        }
        val allowed = minOf(length.toLong(), maxBytes - bytesRead).toInt()
        val count = super.read(buffer, offset, allowed)
        if (count > 0) bytesRead += count
        return count
    }

    override fun skip(count: Long): Long {
        if (count <= 0L) return 0L
        val remaining = maxBytes - bytesRead
        if (remaining == 0L) {
            val extra = super.read()
            if (extra < 0) return 0L
            oversized = true
            throw ResponseTooLargeException()
        }
        val skipped = super.skip(minOf(count, remaining))
        bytesRead += skipped
        return skipped
    }

    override fun markSupported(): Boolean = false
    override fun mark(readLimit: Int) = Unit
    override fun reset() { throw IOException("mark/reset is not supported on bounded streams") }
}

internal class HttpResponse(
    val connection: HttpURLConnection,
    val responseCode: Int,
    private val maxBytes: Long,
    private val deadlineNanos: Long,
) : AutoCloseable {
    fun openBody(): InputStream {
        require(responseCode in 200..299)
        val encodings = connection.contentEncoding.orEmpty().split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() && it != "identity" }
        if (encodings.any { it != "gzip" } || encodings.size > 1) {
            throw HttpProtocolException("Unsupported HTTP content encoding")
        }
        val source = SourceTrackingInputStream(connection.inputStream, connection.contentLengthLong)
        val budgeted = object : FilterInputStream(source) {
            private fun checkBudget() {
                val remainingMillis = (deadlineNanos - System.nanoTime()) / 1_000_000L
                if (remainingMillis <= 0L) throw java.net.SocketTimeoutException("HTTP request budget exceeded")
                connection.readTimeout = minOf(READ_TIMEOUT_MILLIS.toLong(), remainingMillis).toInt().coerceAtLeast(1)
            }
            override fun read(): Int { checkBudget(); return super.read() }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int { checkBudget(); return super.read(buffer, offset, length) }
            override fun skip(count: Long): Long { checkBudget(); return super.skip(count) }
        }
        val decoded = try {
            if (encodings.singleOrNull() == "gzip") GZIPInputStream(budgeted) else budgeted
        } catch (error: IOException) {
            try { budgeted.close() } catch (closeError: IOException) { error.addSuppressed(closeError) }
            if (encodings.singleOrNull() == "gzip" && isMalformedCompression(error, source.lastFailure)) {
                throw HttpProtocolException("Invalid compressed HTTP response")
            }
            throw error
        }
        val checkedDecoded = if (encodings.singleOrNull() == "gzip") object : FilterInputStream(decoded) {
            override fun read(): Int = try { super.read() } catch (error: IOException) {
                if (isMalformedCompression(error, source.lastFailure)) throw HttpProtocolException("Invalid compressed HTTP response")
                throw error
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = try { super.read(buffer, offset, length) } catch (error: IOException) {
                if (isMalformedCompression(error, source.lastFailure)) throw HttpProtocolException("Invalid compressed HTTP response")
                throw error
            }
            override fun skip(count: Long): Long = try { super.skip(count) } catch (error: IOException) {
                if (isMalformedCompression(error, source.lastFailure)) throw HttpProtocolException("Invalid compressed HTTP response")
                throw error
            }
        } else decoded
        return BoundedInputStream(checkedDecoded, maxBytes)
    }
    override fun close() { connection.disconnect() }
}

private fun isMalformedCompression(error: IOException, sourceFailure: IOException?): Boolean =
    sourceFailure == null && (error is java.util.zip.ZipException || error is java.io.EOFException)

internal fun executeHttpRequest(
    initialUrl: URL,
    maxResponseBytes: Long,
    connectionFactory: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
): HttpResponse {
    val started = System.nanoTime()
    var url = initialUrl
    val visited = mutableSetOf<String>()
    repeat(MAX_REDIRECTS + 1) { redirectCount ->
        if (!visited.add(url.toExternalForm())) throw RedirectException("HTTP redirect loop")
        val elapsedMillis = (System.nanoTime() - started) / 1_000_000L
        val remaining = MAX_REQUEST_MILLIS - elapsedMillis
        if (remaining <= 0L) throw java.net.SocketTimeoutException("HTTP request budget exceeded")
        val connection = connectionFactory(url)
        try {
            connection.connectTimeout = minOf(CONNECT_TIMEOUT_MILLIS.toLong(), remaining).toInt()
            connection.readTimeout = minOf(READ_TIMEOUT_MILLIS.toLong(), remaining).toInt()
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Accept-Encoding", "gzip")
            when (url.host.lowercase()) {
                "api.open-meteo.com", "map.yahooapis.jp" -> connection.setRequestProperty("Accept", "application/json")
                "news.yahoo.co.jp" -> connection.setRequestProperty("Accept", "application/rss+xml, application/xml, text/xml, */*")
            }
            val code = connection.responseCode
            if (code in REDIRECT_CODES) {
                val location = connection.getHeaderField("Location") ?: throw RedirectException("HTTP redirect missing Location")
                if (redirectCount >= MAX_REDIRECTS) throw RedirectException("HTTP redirect limit exceeded")
                val next = validateRedirect(url, location)
                connection.disconnect()
                url = next
            } else {
                return HttpResponse(connection, code, maxResponseBytes, started + MAX_REQUEST_MILLIS * 1_000_000L)
            }
        } catch (error: Exception) {
            connection.disconnect()
            throw error
        }
    }
    throw RedirectException("HTTP redirect limit exceeded")
}

internal fun validateRedirect(source: URL, location: String): URL {
    if (location.any { it.code < 0x20 || it.code == 0x7f }) throw RedirectException("HTTP redirect Location is invalid")
    val target = try { URL(source, location) } catch (_: Exception) { throw RedirectException("HTTP redirect Location is invalid") }
    val src = source.toURI().normalize()
    val dst = try { target.toURI().normalize() } catch (_: Exception) { throw RedirectException("HTTP redirect Location is invalid") }
    val srcPort = if (src.port == -1) 443 else src.port
    val dstPort = if (dst.port == -1) 443 else dst.port
    if (!dst.scheme.equals("https", true) || dst.userInfo != null || dst.host.isNullOrBlank() || dstPort != 443 ||
        !src.scheme.equals("https", true) || !src.host.equals(dst.host, true) || srcPort != dstPort ||
        dst.rawAuthority.contains('@') || dst.host.any { it.code < 0x21 }) {
        throw RedirectException("HTTP redirect target is not allowed")
    }
    return target
}

private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
