package dev.shallowdusty.oplusotastudio.ota

import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DownloadUrlResolverTest {
    @Test fun `direct link is unchanged and expiry supports seconds and milliseconds`() = runBlocking<Unit> {
        val resolver = DownloadUrlResolver()
        val direct = "https://example.com/ota.zip?Expires=1700000000"
        assertEquals(ResolvedDownloadUrl(direct, Instant.ofEpochSecond(1700000000L)), resolver.resolve(direct))
        val oss = "https://example.com/full?X-OSS-EXPIRES=1700000000123"
        assertEquals(Instant.ofEpochMilli(1700000000123L),
            resolver.resolve(OtaComponentPacket(manualUrl = oss, url = direct)).expiresAt)
        assertEquals("https://example.com/full", resolver.resolve("https://example.com/full").url)
    }

    @Test fun `downloadCheck sends userid without following redirect`() = runBlocking<Unit> {
        MockWebServer().apply { start() }.use { server ->
            listOf(301, 302).forEach { code ->
                server.enqueue(MockResponse.Builder().code(code).addHeader("Location", "/cdn.zip?Expires=1700000000").build())
                val resolved = DownloadUrlResolver().resolve(server.url("/api/downloadCheck?a=b").toString())
                assertEquals(server.url("/cdn.zip?Expires=1700000000").toString(), resolved.url)
                assertEquals("oplus-ota|", server.takeRequest(3, TimeUnit.SECONDS)?.headers?.get("userid"))
            }
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun `invalid redirect and missing component URL surface an IO error`() {
        MockWebServer().apply { start() }.use { server ->
            val resolver = DownloadUrlResolver()
            val url = server.url("/downloadCheck").toString()
            server.enqueue(MockResponse(code = 302))
            server.enqueue(MockResponse(code = 200))
            repeat(2) { assertThrows(IOException::class.java) { runBlocking { resolver.resolve(url) } } }
            assertThrows(IOException::class.java) { runBlocking { resolver.resolve(OtaComponentPacket()) } }
        }
    }
}
