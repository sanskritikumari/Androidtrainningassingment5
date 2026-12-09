package com.example.networklayer.api

import com.example.networklayer.network.ApiError
import com.example.networklayer.network.HttpClient
import com.example.networklayer.network.HttpRequest
import com.example.networklayer.network.HttpResponse
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** A finished call: the parsed value (or error) together with the raw HTTP exchange. */
data class ApiResult<T>(val value: T?, val error: ApiError?, val response: HttpResponse?) {
    val isSuccess get() = error == null
}

/**
 * The API for https://jsonplaceholder.typicode.com (a free dummy REST API).
 *
 * Threading: each call runs the blocking HttpClient on a WORKER thread and delivers the result
 * through [callbackExecutor]. The app passes an executor that posts to the MAIN thread, so the UI
 * is only touched there. Tests pass a direct executor.
 */
class ApiClient(
    val baseUrl: String = BASE_URL,
    private val http: HttpClient = HttpClient(),
    private val worker: Executor = Executors.newFixedThreadPool(4),
    private val callbackExecutor: Executor = Executor { it.run() }
) {
    companion object {
        const val BASE_URL = "https://jsonplaceholder.typicode.com"
    }

    private fun request() = HttpRequest.Builder(baseUrl)

    // ---------------------------------------------------------------- endpoints

    /** GET /posts?_limit=N → JSON array of posts */
    fun getPosts(limit: Int = 10, callback: (ApiResult<List<Post>>) -> Unit) =
        enqueue(request().get("posts").query("_limit", limit).build(), callback) { JSONArray(it).mapObjects(Post::from) }

    /** GET /posts/{id} → one JSON object */
    fun getPost(id: Int, callback: (ApiResult<Post>) -> Unit) =
        enqueue(request().get("posts/$id").build(), callback) { Post.from(JSONObject(it)) }

    /** GET /users → JSON array of users with nested address/company objects */
    fun getUsers(callback: (ApiResult<List<User>>) -> Unit) =
        enqueue(request().get("users").build(), callback) { JSONArray(it).mapObjects(User::from) }

    /** POST /posts with a JSON body → the created post (the dummy API answers 201 with id 101) */
    fun createPost(newPost: NewPost, callback: (ApiResult<Post>) -> Unit) =
        enqueue(request().post("posts", newPost.toJson()).build(), callback) { Post.from(JSONObject(it)) }

    // ---------------------------------------------------------------- core

    /** Synchronous version (worker thread or tests): send → check status → parse. */
    fun <T> call(request: HttpRequest, parse: (String) -> T): ApiResult<T> {
        var response: HttpResponse? = null
        return try {
            response = http.execute(request)
            if (!response.isSuccessful) throw ApiError.Http(response)
            val value = try {
                parse(response.body)
            } catch (e: JSONException) {
                throw ApiError.Parsing(e, response.body)
            }
            ApiResult(value, null, response)
        } catch (e: ApiError) {
            ApiResult(null, e, response)
        }
    }

    /** Asynchronous version: work on [worker], result on [callbackExecutor]. */
    fun <T> enqueue(request: HttpRequest, callback: (ApiResult<T>) -> Unit, parse: (String) -> T) {
        worker.execute {
            val result = call(request, parse)                  // runs on a background thread
            callbackExecutor.execute { callback(result) }     // delivered on the main thread in the app
        }
    }
}
