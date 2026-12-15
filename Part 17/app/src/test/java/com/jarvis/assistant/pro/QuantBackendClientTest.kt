package com.jarvis.assistant.pro
import org.junit.Assert.*
import org.junit.Test
class QuantBackendClientTest {
    @Test fun httpsOriginOnly() {
        assertNotNull(QuantBackendClient.endpoint("https://example.com"))
        assertNull(QuantBackendClient.endpoint("http://example.com"))
        assertNull(QuantBackendClient.endpoint("https://user:pass@example.com"))
        assertNull(QuantBackendClient.endpoint("https://example.com/path"))
        assertNull(QuantBackendClient.endpoint("https://example.com/?token=x"))
    }
}
