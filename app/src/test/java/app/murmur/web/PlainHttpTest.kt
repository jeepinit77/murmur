package app.murmur.web

import app.murmur.web.PlainHttp.allowPlainHttp
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.IOException

class PlainHttpTest {
    private lateinit var server: MockWebServer
    private val client = OkHttpClient.Builder().addNetworkInterceptor(PlainHttp.httpsOnly).build()

    @Before fun start() { server = MockWebServer().apply { start() } }
    @After fun stop() = server.shutdown()

    @Test fun plainHttpIsRefusedUnlessTheRequestAllowsIt() {
        val request = Request.Builder().url(server.url("/voice.tar.bz2")).build()
        assertThrows(IOException::class.java) { client.newCall(request).execute() }
        assertEquals(0, server.requestCount)
    }

    @Test fun pageReadingMayUsePlainHttpIncludingRedirects() {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/b")))
        server.enqueue(MockResponse().setBody("page"))
        val request = Request.Builder().url(server.url("/a")).allowPlainHttp().build()
        client.newCall(request).execute().use { assertEquals("page", it.body!!.string()) }
        assertEquals(2, server.requestCount)
    }
}
