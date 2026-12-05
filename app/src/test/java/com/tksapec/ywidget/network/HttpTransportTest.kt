package com.tksapec.ywidget.network

import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpTransportTest {
    @Test fun boundedStreamAllowsExactLimitAndFailsOnNextByte() {
        assertEquals("abc", BoundedInputStream(ByteArrayInputStream("abc".toByteArray()), 3).readBytes().decodeToString())
        val error = runCatching { BoundedInputStream(ByteArrayInputStream("abcd".toByteArray()), 3).readBytes() }.exceptionOrNull()
        assertTrue(error is ResponseTooLargeException)
    }

    @Test fun boundedStreamBoundsSkipAndBulkReads() {
        val stream = BoundedInputStream(ByteArrayInputStream("abcdef".toByteArray()), 3)
        assertEquals(2L, stream.skip(2))
        assertEquals('c'.code, stream.read())
        assertTrue(runCatching { stream.read() }.exceptionOrNull() is ResponseTooLargeException)
    }

    @Test fun boundedStreamHandlesZeroLengthEofCloseAndReadFailure() {
        val exact = BoundedInputStream(ByteArrayInputStream("ab".toByteArray()), 2)
        assertEquals(0, exact.read(ByteArray(0)))
        assertEquals("ab", exact.readBytes().decodeToString())
        assertEquals(-1, exact.read())
        assertTrue(!exact.markSupported())
        assertTrue(runCatching { exact.reset() }.exceptionOrNull() is IOException)

        val closed = object : ByteArrayInputStream(byteArrayOf(1)) {
            var didClose = false
            override fun close() { didClose = true; super.close() }
        }
        BoundedInputStream(closed, 1).close()
        assertTrue(closed.didClose)

        val failed = BoundedInputStream(object : InputStream() {
            override fun read(): Int = throw IOException("upstream read failed")
        }, 4)
        assertTrue(runCatching { failed.read() }.exceptionOrNull() is IOException)
    }

    @Test fun gzipIsBoundedAfterExpansion() {
        val bytes = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write("expanded".toByteArray()) } }.toByteArray()
        val error = runCatching { BoundedInputStream(java.util.zip.GZIPInputStream(ByteArrayInputStream(bytes)), 4).readBytes() }.exceptionOrNull()
        assertTrue(error is ResponseTooLargeException)
    }

    @Test fun rejectsUnsafeRedirectLocations() {
        val source = URL("https://api.example.test/path")
        listOf("http://api.example.test/x", "https://other.example.test/x", "//other.example.test/x", "https://u:p@api.example.test/x", "https://api.example.test:444/x")
            .forEach { assertTrue(it, runCatching { validateRedirect(source, it) }.isFailure) }
        assertEquals(URL("https://api.example.test/next"), validateRedirect(source, "/next"))
    }

    @Test fun redirectExecutorStopsLoopsAndDisconnects() {
        val first = FakeConnection(URL("https://api.example.test/start"), 302, "/start")
        val error = runCatching {
            executeHttpRequest(URL("https://api.example.test/start"), 1024, { first })
        }.exceptionOrNull()
        assertTrue(error is RedirectException)
        assertTrue(first.disconnected)
    }

    @Test fun requestUsesUnifiedUserAgentAndExistingTimeouts() {
        val connection = FakeConnection(URL("https://api.example.test/start"), 200, null)
        executeHttpRequest(URL("https://api.example.test/start"), 1024) { connection }.use { response ->
            assertEquals(200, response.responseCode)
        }
        assertEquals(USER_AGENT, connection.getRequestProperty("User-Agent"))
        assertEquals(10_000, connection.connectTimeout)
        assertEquals(10_000, connection.readTimeout)
        assertTrue(!connection.instanceFollowRedirects)
        assertTrue(connection.disconnected)
    }

    private class FakeConnection(url: URL, private val code: Int, private val location: String?) : HttpURLConnection(url) {
        var disconnected = false
        override fun connect() = Unit
        override fun disconnect() { disconnected = true }
        override fun usingProxy() = false
        override fun getResponseCode() = code
        override fun getHeaderField(name: String): String? = if (name.equals("Location", true)) location else null
    }
}
