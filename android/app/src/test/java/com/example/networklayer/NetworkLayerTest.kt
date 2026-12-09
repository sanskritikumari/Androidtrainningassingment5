package com.example.networklayer

import com.example.networklayer.api.ApiClient
import com.example.networklayer.api.ApiResult
import com.example.networklayer.api.NewPost
import com.example.networklayer.network.ApiError
import com.example.networklayer.network.HttpClient
import com.example.networklayer.network.HttpMethod
import com.example.networklayer.network.HttpRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.Socket
import kotlin.concurrent.thread
import java.net.ServerSocket
import java.util.concurrent.Executor

/**
 * Offline tests of the network layer against a LOCAL fake server (a tiny ServerSocket server),
 * so GET/POST, headers, status codes, JSON parsing and every error type are tested deterministically.
 */
class NetworkLayerTest {

    private lateinit var server: ServerSocket
    private lateinit var baseUrl: String
    @Volatile private var lastMethod = ""
    @Volatile private var lastQuery: String? = null
    @Volatile private var lastBody = ""
    @Volatile private var lastHeaders = mapOf<String, String>()
    private val direct = Executor { it.run() }

    /**
     * A tiny HTTP/1.1 server on a plain ServerSocket (built into Java): reads the request line,
     * headers and body, records them, and answers from a small routing table.
     */
    private fun handle(socket: Socket) = socket.use { s ->
        val input = s.getInputStream().bufferedReader(Charsets.UTF_8)
        val requestLine = input.readLine() ?: return
        val (method, target) = requestLine.split(" ").let { it[0] to it[1] }
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = input.readLine() ?: break
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            headers[line.substring(0, i).trim()] = line.substring(i + 1).trim()
        }
        val length = headers.entries.firstOrNull { it.key.equals("Content-Length", true) }?.value?.toInt() ?: 0
        val body = CharArray(length).also { var read = 0; while (read < length) { val n = input.read(it, read, length - read); if (n < 0) break; read += n } }
        val path = target.substringBefore('?')
        lastMethod = method; lastQuery = target.substringAfter('?', "").ifEmpty { null }
        lastBody = String(body); lastHeaders = headers

        val (code, json) = when {
            method == "POST" && path == "/posts" -> 201 to JSONObject(lastBody).put("id", 101).toString()
            path == "/posts" -> 200 to """[{"userId":1,"id":1,"title":"first","body":"b1"},{"userId":1,"id":2,"title":"second","body":"b2"}]"""
            path == "/posts/1" -> 200 to """{"userId":1,"id":1,"title":"first","body":"b1"}"""
            path == "/users" -> 200 to """[{"id":1,"name":"Leanne Graham","username":"Bret","email":"a@b.c","phone":"1","website":"x.org",
                "address":{"street":"Kulas Light","city":"Gwenborough","zipcode":"92998"},
                "company":{"name":"Romaguera-Crona","catchPhrase":"Multi-layered"}}]"""
            path == "/broken" -> 200 to """{"id": 1, "title": """
            path == "/slow" -> { Thread.sleep(1_500); 200 to "{}" }
            else -> 404 to "{}"
        }
        val bytes = json.toByteArray(Charsets.UTF_8)
        val reason = mapOf(200 to "OK", 201 to "Created", 404 to "Not Found")[code] ?: "Status"
        val out = s.getOutputStream()
        out.write(("HTTP/1.1 $code $reason\r\nContent-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray())
        out.write(bytes)
        out.flush()
    }

    @Before fun startServer() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val client = try { server.accept() } catch (e: Exception) { break }
                thread(isDaemon = true) { runCatching { handle(client) } }
            }
        }
        baseUrl = "http://127.0.0.1:${server.localPort}"
    }

    @After fun stopServer() = server.close()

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
