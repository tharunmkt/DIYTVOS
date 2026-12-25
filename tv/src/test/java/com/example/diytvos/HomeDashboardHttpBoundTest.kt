package com.example.diytvos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class HomeDashboardHttpBoundTest {

    // ---------------------------------------------------------------- Pure JVM tests (JVM-01..15)

    @Test
    fun jvm01_emptyResponseReturnsEmptyString() {
        val result = readBoundedUtf8(ByteArrayInputStream(ByteArray(0)), maxBytes = 64)
        assertEquals("", result)
    }

    @Test
    fun jvm02_smallResponseReturnsExactDecodedText() {
        val payload = "{\"ok\":true,\"value\":42}"
        val result = readBoundedUtf8(
            ByteArrayInputStream(payload.toByteArray(Charsets.UTF_8)),
            maxBytes = 64
        )
        assertEquals(payload, result)
    }

    @Test
    fun jvm03_responseBelowLimitSucceeds() {
        val payload = "a".repeat(63)
        val result = readBoundedUtf8(
            ByteArrayInputStream(payload.toByteArray(Charsets.UTF_8)),
            maxBytes = 64
        )
        assertEquals(payload, result)
    }

    @Test
    fun jvm04_responseExactlyAtLimitSucceeds() {
        val payload = "b".repeat(64)
        val result = readBoundedUtf8(
            ByteArrayInputStream(payload.toByteArray(Charsets.UTF_8)),
            maxBytes = 64
        )
        assertEquals(payload, result)
    }

    @Test
    fun jvm05_responseOneByteAboveLimitThrowsIOException() {
        val payload = "c".repeat(65)
        try {
            readBoundedUtf8(
                ByteArrayInputStream(payload.toByteArray(Charsets.UTF_8)),
                maxBytes = 64
            )
            fail("Expected IOException when response exceeds limit by 1 byte")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty().contains("64"))
        }
    }

    @Test
    fun jvm06_multiByteUtf8CountedByBytesNotChars() {
        // Each emoji is 4 UTF-8 bytes (2 UTF-16 chars). 3 emojis = 12 bytes.
        val text = "\uD83D\uDE00\uD83D\uDE00\uD83D\uDE00"
        val bytes = text.toByteArray(Charsets.UTF_8)
        assertEquals(12, bytes.size)

        // Limit of 12 bytes succeeds.
        assertEquals(text, readBoundedUtf8(ByteArrayInputStream(bytes), maxBytes = 12))

        // Limit of 11 bytes must throw even though char length is 6.
        try {
            readBoundedUtf8(ByteArrayInputStream(bytes), maxBytes = 11)
            fail("Expected IOException when UTF-8 byte count exceeds limit")
        } catch (_: IOException) {
            // Expected
        }
    }

    @Test
    fun jvm07_multilineJsonPreserved() {
        val json = "{\n  \"title\": \"Hello\",\n  \"count\": 2\n}"
        val result = readBoundedUtf8(
            ByteArrayInputStream(json.toByteArray(Charsets.UTF_8)),
            maxBytes = 128
        )
        assertEquals(json, result)
    }

    @Test
    fun jvm08_crlfLineEndingsPreserved() {
        val text = "{\"a\":1}\r\n{\"b\":2}\r\n"
        val result = readBoundedUtf8(
            ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)),
            maxBytes = 64
        )
        assertEquals(text, result)
    }

    @Test
    fun jvm09_lfLineEndingsPreserved() {
        val text = "line1\nline2\nline3"
        val result = readBoundedUtf8(
            ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)),
            maxBytes = 64
        )
        assertEquals(text, result)
    }

    @Test
    fun jvm10_malformedUtf8UsesReplacementCharacter() {
        val invalidUtf8 = byteArrayOf(0x41, 0xFF.toByte(), 0xFE.toByte(), 0x42)
        val result = readBoundedUtf8(ByteArrayInputStream(invalidUtf8), maxBytes = 16)
        assertTrue(result.startsWith("A"))
        assertTrue(result.endsWith("B"))
        assertTrue(result.contains('\uFFFD'))
    }

    @Test
    fun jvm11_simulatedMissingContentLengthEnforcesLimit() {
        val stream = ChunkedInputStream(ByteArray(100) { 'x'.code.toByte() }, chunkSize = 10)
        try {
            readBoundedUtf8(stream, maxBytes = 50)
            fail("Expected IOException for oversized stream without known length")
        } catch (_: IOException) {
            assertTrue("Reader should stop before draining entire oversized stream", stream.bytesDelivered <= 60)
        }
    }

    @Test
    fun jvm12_unknownLengthStreamingInputAtExactLimitSucceeds() {
        val raw = "z".repeat(47).toByteArray(Charsets.UTF_8)
        val stream = ChunkedInputStream(raw, chunkSize = 5)
        val result = readBoundedUtf8(stream, maxBytes = 47)
        assertEquals(47, result.length)
    }

    @Test
    fun jvm13_smallChunkReadsReturnBoundedResult() {
        val payload = "hello world from chunks"
        val stream = ChunkedInputStream(payload.toByteArray(Charsets.UTF_8), chunkSize = 3)
        val result = readBoundedUtf8(stream, maxBytes = 64)
        assertEquals(payload, result)
    }

    @Test
    fun jvm14_streamExceedingLimitAcrossSeveralReadsThrows() {
        val raw = ByteArray(40) { 'q'.code.toByte() }
        val stream = ChunkedInputStream(raw, chunkSize = 7)
        try {
            readBoundedUtf8(stream, maxBytes = 20)
            fail("Expected IOException across chunked reads")
        } catch (_: IOException) {
            // Expected; verify we stopped reading promptly once limit was crossed
            assertTrue(stream.bytesDelivered in 21..28)
        }
    }

    @Test
    fun jvm15_exceptionDuringReadPropagates() {
        val failingStream = object : InputStream() {
            override fun read(): Int = throw IOException("simulated read failure")
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                throw IOException("simulated read failure")
        }
        try {
            readBoundedUtf8(failingStream, maxBytes = 64)
            fail("Expected simulated IOException to propagate")
        } catch (e: IOException) {
            assertEquals("simulated read failure", e.message)
        }
    }

    @Test
    fun provisionalDefaultConstantIsTwoMiB() {
        assertEquals(2 * 1024 * 1024, HOME_DASHBOARD_MAX_HTTP_RESPONSE_BYTES)
        assertEquals(7000, HOME_DASHBOARD_HTTP_CONNECT_TIMEOUT_MS)
        assertEquals(7000, HOME_DASHBOARD_HTTP_READ_TIMEOUT_MS)
    }

    @Test
    fun exactAndOversizedAtDefaultTwoMiBCeiling() {
        val exact = ByteArray(HOME_DASHBOARD_MAX_HTTP_RESPONSE_BYTES) { 'a'.code.toByte() }
        val res = readBoundedUtf8(ByteArrayInputStream(exact))
        assertEquals(HOME_DASHBOARD_MAX_HTTP_RESPONSE_BYTES, res.length)

        val oversized = ByteArray(HOME_DASHBOARD_MAX_HTTP_RESPONSE_BYTES + 1) { 'a'.code.toByte() }
        try {
            readBoundedUtf8(ByteArrayInputStream(oversized))
            fail("Expected IOException at 2 MiB + 1 byte")
        } catch (_: IOException) {
            // Expected
        }
    }

    // ---------------------------------------------------------------- Local HTTP integration tests (HTTP-01..12)

    private fun withLoopbackServer(
        handler: (path: String, out: java.io.OutputStream) -> Unit,
        block: (baseUrl: String) -> Unit
    ) {
        val server = ServerSocket(0, 10, InetAddress.getLoopbackAddress())
        server.soTimeout = 5000
        val running = AtomicBoolean(true)
        val exec = Executors.newSingleThreadExecutor()
        val task = exec.submit {
            while (running.get()) {
                val sock = try {
                    server.accept()
                } catch (_: Exception) {
                    continue
                }
                sock.soTimeout = 5000
                try {
                    sock.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
                        val requestLine = reader.readLine() ?: return@use
                        // Drain request headers until blank line
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val path = requestLine.split(" ").getOrNull(1) ?: "/"
                        val out = s.getOutputStream()
                        handler(path, out)
                        out.flush()
                    }
                } catch (_: Exception) {
                    // Client closed early (e.g., timeout or size rejection)
                }
            }
        }
        try {
            block("http://127.0.0.1:${server.localPort}")
        } finally {
            running.set(false)
            try { server.close() } catch (_: Exception) {}
            task.cancel(true)
            exec.shutdownNow()
        }
    }

    private fun writeHttpResponse(
        out: java.io.OutputStream,
        status: String,
        body: ByteArray,
        extraHeaders: List<String> = emptyList(),
        contentLengthOverride: Int? = body.size
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 $status\r\n")
        sb.append("Content-Type: application/json; charset=utf-8\r\n")
        if (contentLengthOverride != null) {
            sb.append("Content-Length: $contentLengthOverride\r\n")
        }
        for (h in extraHeaders) sb.append("$h\r\n")
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        if (body.isNotEmpty()) out.write(body)
    }

    @Test
    fun http01_smallJsonSucceeds() {
        val body = "{\"status\":\"ok\"}"
        withLoopbackServer({ _, out ->
            writeHttpResponse(out, "200 OK", body.toByteArray(Charsets.UTF_8))
        }) { base ->
            assertEquals(body, homeDashboardHttpGet("$base/small", maxBytes = 128))
        }
    }

    @Test
    fun http02_exactLimitSucceeds() {
        val body = "x".repeat(128)
        withLoopbackServer({ _, out ->
            writeHttpResponse(out, "200 OK", body.toByteArray(Charsets.UTF_8))
        }) { base ->
            assertEquals(body, homeDashboardHttpGet("$base/exact-limit", maxBytes = 128))
        }
    }

    @Test
    fun http03_oversizedThrowsIOException() {
        val body = "x".repeat(129)
        withLoopbackServer({ _, out ->
            writeHttpResponse(out, "200 OK", body.toByteArray(Charsets.UTF_8))
        }) { base ->
            try {
                homeDashboardHttpGet("$base/oversized", maxBytes = 128)
                fail("Expected IOException for oversized HTTP response")
            } catch (_: IOException) {
                // Expected
            }
        }
    }

    @Test
    fun http04_noContentLengthChunkedOversizedRejected() {
        val chunkPayload = "y".repeat(200).toByteArray(Charsets.UTF_8)
        withLoopbackServer({ _, out ->
            val headers = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/json\r\n" +
                "Transfer-Encoding: chunked\r\n" +
                "Connection: close\r\n\r\n"
            out.write(headers.toByteArray(Charsets.ISO_8859_1))
            out.write("${chunkPayload.size.toString(16)}\r\n".toByteArray(Charsets.ISO_8859_1))
            out.write(chunkPayload)
            out.write("\r\n0\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
        }) { base ->
            try {
                homeDashboardHttpGet("$base/no-length", maxBytes = 128)
                fail("Expected IOException for oversized chunked response without Content-Length")
            } catch (_: IOException) {
                // Expected
            }
        }
    }

    @Test
    fun http05_shortContentLengthActualStreamedSizeEnforced() {
        // Server declares Content-Length: 10 but streams 200 bytes with Connection: close.
        // Verified against JDK HttpURLConnection: readBoundedUtf8 still enforces maxBytes=128.
        val body = "0123456789" + "z".repeat(190)
        withLoopbackServer({ _, out ->
            writeHttpResponse(
                out,
                "200 OK",
                body.toByteArray(Charsets.UTF_8),
                contentLengthOverride = 10
            )
        }) { base ->
            try {
                homeDashboardHttpGet("$base/short-length", maxBytes = 128)
                fail("Expected IOException when actual streamed body exceeds maxBytes despite short Content-Length")
            } catch (e: IOException) {
                assertTrue(e.message.orEmpty().contains("128"))
            }
        }
    }

    @Test
    fun http06_longContentLengthActualEofHandledSafely() {
        // Server declares Content-Length: 500 but writes only 12 bytes and closes.
        val body = "{\"eof\":true}"
        withLoopbackServer({ _, out ->
            writeHttpResponse(
                out,
                "200 OK",
                body.toByteArray(Charsets.UTF_8),
                contentLengthOverride = 500
            )
        }) { base ->
            // HttpURLConnection either throws IOException (premature EOF) or returns actual 12 bytes.
            try {
                val res = homeDashboardHttpGet("$base/long-length", maxBytes = 128)
                assertEquals(body, res)
            } catch (_: IOException) {
                // Acceptable premature-EOF handling
            }
        }
    }

    @Test
    fun http07_utf8UnicodePreserved() {
        val body = "{\"city\":\"Bak\u0131\",\"note\":\"\u00e9\u00e0\u00fc\u2602\"}"
        withLoopbackServer({ _, out ->
            writeHttpResponse(out, "200 OK", body.toByteArray(Charsets.UTF_8))
        }) { base ->
            assertEquals(body, homeDashboardHttpGet("$base/utf8", maxBytes = 128))
        }
    }

    @Test
    fun http08_multilineJsonPreserved() {
        val body = "{\n  \"events\": [\n    {\"id\": \"1\"}\n  ]\n}"
        withLoopbackServer({ _, out ->
            writeHttpResponse(out, "200 OK", body.toByteArray(Charsets.UTF_8))
        }) { base ->
            assertEquals(body, homeDashboardHttpGet("$base/multiline", maxBytes = 128))
        }
    }

    @Test
    fun http09_emptyBodyHandled() {
        withLoopbackServer({ _, out ->
            writeHttpResponse(out, "200 OK", ByteArray(0))
        }) { base ->
            assertEquals("", homeDashboardHttpGet("$base/empty", maxBytes = 128))
        }
    }

    @Test
    fun http10_http500ThrowsIOException() {
        withLoopbackServer({ _, out ->
            writeHttpResponse(out, "500 Internal Server Error", "{\"err\":true}".toByteArray(Charsets.UTF_8))
        }) { base ->
            try {
                homeDashboardHttpGet("$base/error", maxBytes = 128)
                fail("Expected IOException for HTTP 500")
            } catch (_: IOException) {
                // Expected existing HttpURLConnection.inputStream behavior
            }
        }
    }

    @Test
    fun http11_redirectFollowed() {
        val targetBody = "{\"redirected\":true}"
        withLoopbackServer({ path, out ->
            if (path == "/redirect") {
                writeHttpResponse(
                    out,
                    "302 Found",
                    ByteArray(0),
                    extraHeaders = listOf("Location: /target")
                )
            } else {
                writeHttpResponse(out, "200 OK", targetBody.toByteArray(Charsets.UTF_8))
            }
        }) { base ->
            assertEquals(targetBody, homeDashboardHttpGet("$base/redirect", maxBytes = 128))
        }
    }

    @Test
    fun http12_slowResponseTriggersReadTimeout() {
        withLoopbackServer({ _, out ->
            Thread.sleep(600)
            writeHttpResponse(out, "200 OK", "{}".toByteArray(Charsets.UTF_8))
        }) { base ->
            try {
                homeDashboardHttpGet("$base/slow", maxBytes = 128, connectTimeoutMs = 1000, readTimeoutMs = 150)
                fail("Expected SocketTimeoutException on slow response")
            } catch (_: SocketTimeoutException) {
                // Expected
            }
        }
    }

    private class ChunkedInputStream(
        private val data: ByteArray,
        private val chunkSize: Int
    ) : InputStream() {
        private var pos = 0
        var bytesDelivered = 0
            private set

        override fun read(): Int {
            if (pos >= data.size) return -1
            bytesDelivered++
            return data[pos++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos >= data.size) return -1
            val n = minOf(len, chunkSize, data.size - pos)
            System.arraycopy(data, pos, b, off, n)
            pos += n
            bytesDelivered += n
            return n
        }
    }
}
