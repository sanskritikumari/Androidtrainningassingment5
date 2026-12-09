package com.example.networklayer

import android.graphics.Bitmap
import android.util.Log
import android.widget.Button
import android.widget.ScrollView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.services.storage.TestStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * LIVE test against https://jsonplaceholder.typicode.com on the emulator: taps every request in the
 * app, checks status codes and parsed results, saves screenshots and the measured numbers.
 */
@RunWith(AndroidJUnit4::class)
class LiveApiUiTest {

    private lateinit var scenario: ActivityScenario<MainActivity>
    private val log = StringBuilder()

    private fun run(buttonId: Int, shot: String): CallRecord {
        val before = NetStore.calls.size
        scenario.onActivity { it.findViewById<Button>(buttonId).performClick() }
        val end = System.currentTimeMillis() + 30_000
        while (NetStore.calls.size == before && System.currentTimeMillis() < end) Thread.sleep(100)
        assertTrue("response for $shot arrived", NetStore.calls.size > before)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        scenario.onActivity { a ->
            val scroll = a.findViewById<ScrollView>(R.id.scroll)
            scroll.scrollTo(0, a.findViewById<android.view.View>(R.id.status).top - 40)
        }
        Thread.sleep(600)
        runCatching {
            val bmp = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            TestStorage().openOutputFile("screenshots/$shot.png").use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.onFailure { Log.w("LiveApiUiTest", "screenshot failed", it) }
        val c = NetStore.calls.last()
        log.appendLine("${c.endpoint.padEnd(20)} HTTP ${c.code} | ${c.durationMs} ms | ${c.bytes} bytes | items=${c.items} | " +
            "first=${c.firstLine} | error=${c.error} | callback thread=${c.callbackThread}")
        return c
    }

    @Test fun liveRequests() {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            scenario = s
            Thread.sleep(800)

            val posts = run(R.id.btn_get_posts, "1_get_posts")
            assertEquals(200, posts.code)
            assertEquals(10, posts.items)
            assertEquals("main", posts.callbackThread)
            assertNull(posts.error)

            val post = run(R.id.btn_get_post, "2_get_post_1")
            assertEquals(200, post.code)
            assertEquals(1, post.items)
            assertTrue(post.firstLine!!.startsWith("#1 "))

            val users = run(R.id.btn_get_users, "3_get_users")
            assertEquals(200, users.code)
            assertEquals(10, users.items)

            val created = run(R.id.btn_post, "4_post_create")
            assertEquals(201, created.code)
            assertEquals("Created: id 101", created.firstLine)

            val missing = run(R.id.btn_get_missing, "5_get_404")
            assertEquals(404, missing.code)
            assertEquals("Http", missing.error)

            TestStorage().openOutputFile("network-results-android.txt").use { it.write(log.toString().toByteArray()) }
        }
    }
}
