package com.khalsatorrent.amazedlr.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException

class FailuresTest {
    @Test
    fun reasonsAreShortAndNeverContainLinksOrAddresses() {
        assertEquals("HTTP 403", Failures.describe(HttpStatusException(403)))
        assertEquals("connect timed out", Failures.describe(SocketTimeoutException("failed to connect to /1.2.3.4 (port 80) after 2000ms")))
        assertEquals("read timed out", Failures.describe(SocketTimeoutException("timeout")))
        assertEquals("could not connect", Failures.describe(ConnectException("Failed to connect to /1.2.3.4:80")))
        assertEquals("connection closed", Failures.describe(IOException("unexpected end of stream on https://a.example/...")))
        assertEquals("proxy answered 407", Failures.describe(IOException("Unexpected response code for CONNECT: 407")))
        val other = Failures.describe(IOException("odd answer from https://files.example/secret?token=abc via 10.1.2.3:8080"))
        assertFalse(other, other.contains("secret") || other.contains("token") || other.contains("10.1.2.3"))
    }
}
