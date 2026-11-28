package com.yorkyang2333.claudwecho.ui.login

import androidx.lifecycle.viewModelScope
import com.sun.net.httpserver.HttpServer
import com.yorkyang2333.claudwecho.data.LoginRepository
import com.yorkyang2333.claudwecho.data.api.NeteaseApi
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

@OptIn(ExperimentalCoroutinesApi::class)
class QrLoginTest {
    private val longSession = "x".repeat(4200)

    @Test
    fun `confirmation saves body cookies before checking the session`() {
        checkLogin(
            Poll(200, """{"code":801}"""),
            Poll(200, """{"code":802}"""),
            Poll(200, """{"code":803,"cookie":"MUSIC_U=$longSession; Path=/; HttpOnly; __csrf=value; Max-Age=3600"}"""),
            expectedState = LoginState.LOGGED_IN,
            validSession = "MUSIC_U=$longSession; __csrf=value"
        )
    }

    @Test
    fun `confirmation also accepts a session from response headers`() {
        checkLogin(
            Poll(200, """{"code":803}""", "MUSIC_U=header; Path=/; HttpOnly"),
            expectedState = LoginState.LOGGED_IN,
            validSession = "MUSIC_U=header"
        )
    }

    @Test
    fun `expiry following a failed poll does not replace the QR code`() {
        checkLogin(
            Poll(502, "Bad Gateway"),
            Poll(200, """{"code":800}"""),
            expectedState = LoginState.ERROR
        )
    }

    @Test
    fun `expiry following a failed poll recovers an already saved session`() {
        checkLogin(
            Poll(200, "{}", "MUSIC_U=header; Path=/; HttpOnly"),
            Poll(200, """{"code":800}"""),
            expectedState = LoginState.LOGGED_IN,
            validSession = "MUSIC_U=header"
        )
    }

    @Test
    fun `confirmation without a session stops polling and shows an error`() {
        checkLogin(Poll(200, """{"code":803}"""), expectedState = LoginState.ERROR)
    }

    @Test
    fun `ordinary expiry replaces the QR code`() {
        checkLogin(
            Poll(200, """{"code":800}"""),
            Poll(200, """{"code":803,"cookie":"MUSIC_U=body; Path=/"}"""),
            expectedState = LoginState.LOGGED_IN,
            expectedKeys = 2,
            validSession = "MUSIC_U=body"
        )
    }

    private data class Poll(val status: Int, val body: String, val setCookie: String? = null)

    private fun checkLogin(
        vararg polls: Poll,
        expectedState: LoginState,
        expectedKeys: Int = 1,
        validSession: String? = null
    ) = runTest(timeout = 10.seconds) {
        val keys = AtomicInteger()
        val checks = AtomicInteger()
        val statusChecks = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                val result = when (exchange.requestURI.path) {
                    "/login/qr/key" -> Poll(200, """{"code":200,"data":{"code":200,"unikey":"key-${keys.incrementAndGet()}"}}""")
                    "/login/qr/create" -> Poll(200, """{"code":200,"data":{"qrurl":"url","qrimg":"image"}}""")
                    "/login/qr/check" -> {
                        val query = exchange.requestURI.query.split('&')
                        val pollIndex = checks.getAndIncrement()
                        if ("noCookie=true" in query && "key=key-${keys.get()}" in query) {
                            polls.getOrElse(pollIndex) { Poll(500, "Unexpected poll") }
                        } else {
                            Poll(400, "Unexpected poll query")
                        }
                    }
                    "/login/status" -> {
                        statusChecks.incrementAndGet()
                        val cookie = exchange.requestHeaders.getFirst("Cookie")
                        val profile = if (validSession != null && cookie == validSession) {
                            """{"userId":1,"nickname":"user","avatarUrl":null}"""
                        } else {
                            "null"
                        }
                        Poll(200, """{"data":{"profile":$profile,"account":null}}""")
                    }
                    else -> Poll(404, "Unknown request")
                }
                result.setCookie?.let { exchange.responseHeaders.add("Set-Cookie", it) }
                val bytes = result.body.toByteArray()
                exchange.sendResponseHeaders(result.status, bytes.size.toLong())
                exchange.responseBody.write(bytes)
            }
        }
        server.start()
        val cookieJar = object : CookieJar {
            @Volatile private var cookies: List<Cookie> = emptyList()
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                this.cookies = (this.cookies + cookies).associateBy { it.name }.values.toList()
            }
            override fun loadForRequest(url: HttpUrl): List<Cookie> = cookies.filter { it.matches(url) }
        }
        val client = OkHttpClient.Builder().cookieJar(cookieJar).build()
        val api = Retrofit.Builder()
            .baseUrl("http://127.0.0.1:${server.address.port}/")
            .client(client)
            .addConverterFactory(Json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(NeteaseApi::class.java)
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val viewModel = LoginViewModel(LoginRepository(api, cookieJar))
        try {
            viewModel.loadQrCode()
            val terminalState = viewModel.uiState.first { it == LoginState.LOGGED_IN || it == LoginState.ERROR }
            assertEquals(expectedState, terminalState)
            assertEquals(polls.size, checks.get())
            assertEquals(expectedKeys, keys.get())
            assertEquals(expectedKeys, statusChecks.get())
        } finally {
            viewModel.viewModelScope.cancel()
            Dispatchers.resetMain()
            client.connectionPool.evictAll()
            server.stop(0)
        }
    }
}
