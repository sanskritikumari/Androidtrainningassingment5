package com.example.networklayer

import com.example.networklayer.api.ApiClient
import com.example.networklayer.api.ApiResult
import com.example.networklayer.api.NewPost
import com.example.networklayer.network.ApiError
import com.example.networklayer.network.HttpClient
import com.example.networklayer.network.HttpMethod
import com.example.networklayer.network.HttpRequest
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.Executor

/**
 * Offline tests of the network layer against a LOCAL fake server (the JDK's built-in HttpServer),
 * so GET/POST, headers, status codes, JSON parsing and every error type are tested deterministically.
 */
class NetworkLayerTest {

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private var lastMethod = ""
    private var lastQuery: String? = null
    private var lastBody = ""
    private var lastHeaders = mapOf<String, String>()
    private val direct = Executor { it.run() }

    private fun HttpExchange.reply(code: Int, json: String) {
        lastMethod = requestMethod
        lastQuery = requestURI.query
        lastBody = requestBody.bufferedReader().readText()
        lastHeaders = requestHeaders.mapValues { it.value.joinToString() }
        val bytes = json.toByteArray()
        responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        sendResponseHeaders(code, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    @Before fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/posts") { ex ->
            when {
                ex.requestMethod == "POST" -> {
                    lastBody = ex.requestBody.bufferedReader().readText()
                    val sent = JSONObject(lastBody)
                    val echo = JSONObject(lastBody).put("id", 101).toString()
                    lastMethod = "POST"; lastHeaders = ex.requestHeaders.mapValues { it.value.joinToString() }
                    val bytes = echo.toByteArray()
                    ex.sendResponseHeaders(if (sent.has("title")) 201 else 400, bytes.size.toLong())
                    ex.responseBody.use { it.write(bytes) }
                }
                ex.requestURI.path == "/posts" -> ex.reply(200,
                    """[{"userId":1,"id":1,"title":"first","body":"b1"},{"userId":1,"id":2,"title":"second","body":"b2"}]""")
                ex.requestURI.path == "/posts/1" -> ex.reply(200, """{"userId":1,"id":1,"title":"first","body":"b1"}""")
                else -> ex.reply(404, "{}")
            }
        }
        server.createContext("/users") { ex ->
            ex.reply(200, """[{"id":1,"name":"Leanne Graham","username":"Bret","email":"a@b.c","phone":"1","website":"x.org",
                "address":{"street":"Kulas Light","city":"Gwenborough","zipcode":"92998"},
                "company":{"name":"Romaguera-Crona","catchPhrase":"Multi-layered"}}]""")
        }
        server.createContext("/broken") { ex -> ex.reply(200, """{"id": 1, "title": """) }
        server.createContext("/slow") { ex -> Thread.sleep(1_500); ex.reply(200, "{}") }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After fun stopServer() = server.stop(0)

    private fun api(http: HttpClient = HttpClient()) = ApiClient(baseUrl, http, worker = direct, callbackExecutor = direct)

    private fun <T> await(block: ((ApiResult<T>) -> Unit) -> Unit): ApiResult<T> {
        var result: ApiResult<T>? = null
        block { result = it }
        return result!!
    }

    @Test fun builder_buildsUrlQueryAndHeaders() {
        val r = HttpRequest.Builder("https://example.com/").get("/posts").query("_limit", 10).query("q", "a b&c").build()
        assertEquals("https://example.com/posts?_limit=10&q=a+b%26c", r.url)
        assertEquals(HttpMethod.GET, r.method)
        assertEquals("application/json", r.headers["Accept"])
        assertNull(r.body)
    }

    @Test fun get_list_isParsedIntoModels() {
        val r = await { api().getPosts(10, it) }
        assertTrue(r.isSuccess)
        assertEquals(200, r.response!!.code)
        assertEquals(listOf("first", "second"), r.value!!.map { it.title })
        assertEquals("GET", lastMethod)
        assertEquals("_limit=10", lastQuery)
        assertTrue(lastHeaders.entries.any { it.key.equals("Accept", true) && it.value == "application/json" })
    }

    @Test fun get_single_and_nestedObjects() {
        assertEquals(1, await { api().getPost(1, it) }.value!!.id)
        val user = await { api().getUsers(it) }.value!!.single()
        assertEquals("Gwenborough", user.address.city)
        assertEquals("Romaguera-Crona", user.company.name)
    }

    @Test fun post_sendsJsonBody_andParsesCreatedObject() {
        val r = await { api().createPost(NewPost(1, "Hello", "World"), it) }
        assertEquals(201, r.response!!.code)
        assertEquals(101, r.value!!.id)
        assertEquals("Hello", r.value!!.title)
        assertEquals("POST", lastMethod)
        val sent = JSONObject(lastBody)
        assertEquals("Hello", sent.getString("title"))
        assertEquals(1, sent.getInt("userId"))
        assertTrue(lastHeaders.entries.any { it.key.equals("Content-Type", true) && it.value.startsWith("application/json") })
    }

    @Test fun non2xx_becomesHttpError() {
        val r = await { api().getPost(99_999, it) }
        val e = r.error as ApiError.Http
        assertEquals(404, e.response.code)
        assertNull(r.value)
    }

    @Test fun badJson_becomesParsingError() {
        val r = api().call(HttpRequest.Builder(baseUrl).get("broken").build()) { JSONObject(it) }
        assertTrue(r.error is ApiError.Parsing)
    }

    @Test fun slowServer_becomesTimeout() {
        val r = api(HttpClient(readTimeoutMs = 300)).call(HttpRequest.Builder(baseUrl).get("slow").build()) { it }
        assertTrue("${r.error}", r.error is ApiError.Timeout)
    }

    @Test fun nothingListening_becomesNetworkError() {
        val freePort = ServerSocket(0).use { it.localPort }        // a port with no server
        val client = ApiClient("http://127.0.0.1:$freePort", worker = direct, callbackExecutor = direct)
        val r = await { client.getPosts(10, it) }
        assertTrue("${r.error}", r.error is ApiError.Network)
        assertNull(r.response)
    }
}
