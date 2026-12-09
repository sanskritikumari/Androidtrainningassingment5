package com.example.networklayer

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.example.networklayer.api.ApiClient
import com.example.networklayer.api.ApiResult
import com.example.networklayer.api.NewPost
import com.example.networklayer.api.Post
import com.example.networklayer.api.User
import com.example.networklayer.api.prettyJson
import com.example.networklayer.network.ApiError
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor

/** One finished call as the UI saw it (read by the instrumented test). */
data class CallRecord(
    val endpoint: String, val code: Int?, val items: Int, val firstLine: String?,
    val error: String?, val durationMs: Long?, val bytes: Int, val callbackThread: String
)

object NetStore { val calls = CopyOnWriteArrayList<CallRecord>() }

/**
 * Plain android.app.Activity (no AppCompat): buttons for each endpoint, a POST form, the request
 * status line, the parsed results as cards, and the raw JSON response.
 */
class MainActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())
    /** Results are delivered on the MAIN thread, so callbacks may touch views directly. */
    private val api = ApiClient(callbackExecutor = Executor { main.post(it) })

    private lateinit var status: TextView
    private lateinit var spinner: ProgressBar
    private lateinit var cards: LinearLayout
    private lateinit var raw: TextView
    private lateinit var titleInput: EditText
    private lateinit var bodyInput: EditText
    private val buttons = mutableListOf<Button>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Network Layer (built-in only)"
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(28, 20, 28, 40) }

        col.addView(text("Dummy API: ${api.baseUrl}", 12f, Color.DKGRAY))
        col.addView(text("HttpURLConnection + org.json · requests on a worker thread, UI on the main thread", 11f, Color.GRAY))

        col.addView(header("GET"))
        col.addView(button(R.id.btn_get_posts, "GET /posts?_limit=10") { getPosts() })
        col.addView(button(R.id.btn_get_post, "GET /posts/1") { getPost(1, "GET /posts/1") })
        col.addView(button(R.id.btn_get_users, "GET /users") { getUsers() })
        col.addView(button(R.id.btn_get_missing, "GET /posts/99999 (does not exist → 404)") { getPost(99_999, "GET /posts/99999") })

        col.addView(header("POST"))
        titleInput = EditText(this).apply { id = R.id.input_title; hint = "Title"; setText("Hello from Android"); isSingleLine = true }
        bodyInput = EditText(this).apply {
            id = R.id.input_body; hint = "Body"; setText("Created with HttpURLConnection and org.json")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        col.addView(titleInput)
        col.addView(bodyInput)
        col.addView(button(R.id.btn_post, "POST /posts (JSON body)") { createPost() })

        col.addView(header("Response"))
        spinner = ProgressBar(this).apply { visibility = View.GONE }
        status = text("Tap a request above.", 14f, Color.BLACK).apply { id = R.id.status }
        col.addView(spinner)
        col.addView(status)
        cards = LinearLayout(this).apply { id = R.id.cards; orientation = LinearLayout.VERTICAL }
        col.addView(cards)
        col.addView(header("Raw JSON"))
        raw = text("", 11f, Color.rgb(55, 71, 79)).apply { typeface = Typeface.MONOSPACE; id = R.id.raw }
        col.addView(raw)

        setContentView(ScrollView(this).apply { id = R.id.scroll; addView(col) })
    }

    // ---------------------------------------------------------------- requests

    private fun getPosts() {
        loading("GET /posts?_limit=10")
        api.getPosts(10) { r -> show("GET /posts", r) { posts -> posts.map { card("#${it.id} ${it.title}", it.body) } } }
    }

    private fun getPost(id: Int, label: String) {
        loading(label)
        api.getPost(id) { r -> show(label, r) { post -> listOf(card("#${post.id} ${post.title}", post.body + "\n\nuserId: ${post.userId}")) } }
    }

    private fun getUsers() {
        loading("GET /users")
        api.getUsers { r ->
            show("GET /users", r) { users ->
                users.map { u: User ->
                    card("${u.name} (@${u.username})",
                        "${u.email} · ${u.phone}\n${u.address.street}, ${u.address.city} ${u.address.zipcode}\n🏢 ${u.company.name}: “${u.company.catchPhrase}”")
                }
            }
        }
    }

    private fun createPost() {
        val newPost = NewPost(userId = 1, title = titleInput.text.toString(), body = bodyInput.text.toString())
        loading("POST /posts  ${newPost.toJson()}")
        api.createPost(newPost) { r ->
            show("POST /posts", r) { p: Post -> listOf(card("Created: id ${p.id}", "title: ${p.title}\nbody: ${p.body}\nuserId: ${p.userId}")) }
        }
    }

    // ---------------------------------------------------------------- rendering (main thread)

    private fun loading(what: String) {
        buttons.forEach { it.isEnabled = false }
        spinner.visibility = View.VISIBLE
        status.text = "Sending: $what…"
        cards.removeAllViews()
        raw.text = ""
    }

    private fun <T> show(endpoint: String, r: ApiResult<T>, render: (T) -> List<View>) {
        val callbackThread = Thread.currentThread().name                  // "main"
        spinner.visibility = View.GONE
        buttons.forEach { it.isEnabled = true }
        val resp = r.response
        val bytes = resp?.body?.toByteArray()?.size ?: 0
        val line = resp?.let { "${it.request.method} ${it.request.url}\n→ HTTP ${it.code} · ${it.durationMs} ms · ${bytes} bytes · ${it.headers["Content-Type"] ?: ""}" }
        var items = 0
        var first: String? = null

        if (r.value != null) {
            val views = render(r.value)
            items = views.size
            first = (views.firstOrNull()?.tag as? String)
            views.forEach { cards.addView(it) }
            status.text = "✅ $line\nParsed $items item(s) · callback on '$callbackThread' thread"
            status.setTextColor(Color.rgb(27, 94, 32))
        } else {
            val err = r.error!!
            val kind = when (err) {
                is ApiError.Http -> "HTTP error ${err.response.code}"
                is ApiError.Network -> "Network error"
                is ApiError.Timeout -> "Timeout"
                is ApiError.Parsing -> "Parsing error"
            }
            status.text = "❌ $kind\n${line ?: err.message}\n${err.message}"
            status.setTextColor(Color.rgb(183, 28, 28))
        }
        raw.text = resp?.body?.let { prettyJson(it).take(3_000) } ?: ""
        NetStore.calls += CallRecord(endpoint, resp?.code, items, first, r.error?.javaClass?.simpleName, resp?.durationMs, bytes, callbackThread)
    }

    // ---------------------------------------------------------------- small view helpers

    private fun text(s: String, size: Float, color: Int) = TextView(this).apply { text = s; textSize = size; setTextColor(color) }

    private fun header(s: String) = text(s, 16f, Color.BLACK).apply { setTypeface(typeface, Typeface.BOLD); setPadding(0, 28, 0, 6) }

    private fun button(id: Int, label: String, onClick: () -> Unit) = Button(this).apply {
        this.id = id; text = label; isAllCaps = false; setOnClickListener { onClick() }
        buttons += this
    }

    private fun card(title: String, subtitle: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        tag = title
        setPadding(28, 22, 28, 22)
        background = GradientDrawable().apply { cornerRadius = 24f; setColor(Color.rgb(237, 242, 250)) }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = 14 }
        addView(text(title, 15f, Color.rgb(13, 71, 161)).apply { setTypeface(typeface, Typeface.BOLD) })
        addView(text(subtitle, 13f, Color.DKGRAY).apply { setPadding(0, 6, 0, 0) })
    }
}
