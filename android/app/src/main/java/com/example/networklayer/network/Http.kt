package com.example.networklayer.network

import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder

/** The HTTP methods this layer supports. */
enum class HttpMethod { GET, POST }

/** An immutable description of one request. Built with [HttpRequest.Builder]. */
data class HttpRequest(
    val method: HttpMethod,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null
) {
    class Builder(private val baseUrl: String) {
        private var method = HttpMethod.GET
        private var path = ""
        private val query = linkedMapOf<String, String>()
        private val headers = linkedMapOf("Accept" to "application/json")
        private var body: String? = null

        fun get(path: String) = apply { method = HttpMethod.GET; this.path = path }
        fun post(path: String, jsonBody: String) = apply {
            method = HttpMethod.POST; this.path = path; body = jsonBody
            headers["Content-Type"] = "application/json; charset=UTF-8"
        }
        fun query(name: String, value: Any) = apply { query[name] = value.toString() }
        fun header(name: String, value: String) = apply { headers[name] = value }

        fun build(): HttpRequest {
            val qs = if (query.isEmpty()) "" else "?" + query.entries.joinToString("&") { (k, v) ->
                URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8")
            }
            return HttpRequest(method, baseUrl.trimEnd('/') + "/" + path.trimStart('/') + qs, headers.toMap(), body)
        }
    }
}

/** What came back: status, headers, the raw body and how long it took. */
data class HttpResponse(
    val request: HttpRequest,
    val code: Int,
    val body: String,
    val headers: Map<String, String>,
    val durationMs: Long
) {
    val isSuccessful get() = code in 200..299
}

/** Every way a call can fail, as one sealed type, so the UI can show a precise message. */
sealed class ApiError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** No usable connection: offline, DNS failure, refused, TLS problem… */
    class Network(cause: IOException) : ApiError("Network error: ${cause.javaClass.simpleName}: ${cause.message}", cause)
    /** The server took too long. */
    class Timeout(cause: SocketTimeoutException) : ApiError("Timed out: ${cause.message}", cause)
    /** The server answered with a non-2xx status code. */
    class Http(val response: HttpResponse) : ApiError("HTTP ${response.code} for ${response.request.method} ${response.request.url}")
    /** The body was not the JSON we expected. */
    class Parsing(cause: Exception, val body: String) : ApiError("Could not parse JSON: ${cause.message}", cause)
}

/**
 * Minimal HTTP client on java.net.HttpURLConnection (built into Android and the JDK).
 * [execute] is BLOCKING: never call it on the main thread (ApiClient runs it on a worker pool).
 */
class HttpClient(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 15_000
) {
    @Throws(ApiError::class)
    fun execute(request: HttpRequest): HttpResponse {
        val started = System.nanoTime()
        val connection = try {
            URL(request.url).openConnection() as HttpURLConnection
        } catch (e: IOException) {
            throw ApiError.Network(e)
        }
        try {
            connection.requestMethod = request.method.name
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.useCaches = false
            request.headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }

            request.body?.let { body ->                               // POST: write the JSON body
                connection.doOutput = true
                val bytes = body.toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }

            val code = connection.responseCode                        // sends the request, reads the status line
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val headers = connection.headerFields
                .filterKeys { it != null }
                .mapValues { (_, values) -> values.joinToString(", ") }
            val elapsed = (System.nanoTime() - started) / 1_000_000
            return HttpResponse(request, code, text, headers, elapsed)
        } catch (e: SocketTimeoutException) {
            throw ApiError.Timeout(e)
        } catch (e: IOException) {
            throw ApiError.Network(e)
        } finally {
            connection.disconnect()
        }
    }
}
