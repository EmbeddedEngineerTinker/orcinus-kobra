package app.orcinus.shadow.core.ui.anycubic

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.orcinus.shadow.core.designsystem.theme.OrcinusTheme
import app.orcinus.shadow.core.model.ExternalDocumentReference
import app.orcinus.shadow.core.ui.R
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * Loads Anycubic's real page, so its own scripts take the file, but answers
 * every request to its server here: nothing is sent to Anycubic.
 */
class AnycubicCloudDialogTest {
    // Not Compose's test rule: its clock stands still while the test waits for the page.
    private lateinit var activity: ActivityScenario<ComponentActivity>

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val messages = CopyOnWriteArrayList<JSONObject>()
    private val calls = CopyOnWriteArrayList<String>()
    private val answers = HashMap<String, String>()

    @Before
    fun setUp() {
        instrumentation.runOnMainSync { AnycubicSession(context).clear() }
        AnycubicTestHooks.onMessage = { messages += it }
        AnycubicTestHooks.responder = ::answer
        activity = ActivityScenario.launch(ComponentActivity::class.java)
    }

    @After
    fun tearDown() {
        activity.close()
        AnycubicTestHooks.onMessage = null
        AnycubicTestHooks.responder = null
    }

    private fun json(body: String) = WebResourceResponse("application/json", "utf-8", body.byteInputStream())

    private fun answer(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url.toString().substringBefore('?')
        calls += "${request.method} $url"
        if ("/buried" in url || "api-cdp" in url) return json("{}")
        if ("/__put__" in url) return WebResourceResponse("text/plain", "utf-8", 200, "OK", emptyMap(), "".byteInputStream())
        if ("/workbench/api" !in url) return null
        val name = url.substringAfterLast('/')
        return json(
            answers[name] ?: when (name) {
                "files" -> """{"code":1,"data":[],"pageData":{"page":1,"total":0}}"""
                "getUserStore" -> """{"code":1,"data":{"total_bytes":2147483648,"used_bytes":0,"used":"0B","total":"2GB"}}"""
                "lockStorageSpace" -> """{"code":1,"data":{"id":42,"preSignUrl":"${AnycubicCloudPage.ORIGIN}/__put__"}}"""
                else -> """{"code":1,"data":{"id":1}}"""
            },
        )
    }

    private fun signIn() {
        AnycubicSession(context).value =
            """{"user":{"access_token":"x","application_name":"ac_web","uploadCenter_token":"test","uploadCenter_user_info":{"id":1},"uploadCenter_en_language":"en"}}"""
    }

    private fun show() {
        val file = File(context.cacheDir, "kobra_x.gcode")
        instrumentation.context.assets.open("kobra_x.gcode").use { input -> file.outputStream().use { input.copyTo(it) } }
        activity.onActivity {
            it.setContent {
                OrcinusTheme { AnycubicCloudDialog(gcode = { ExternalDocumentReference(Uri.fromFile(file).toString()) }, onClose = {}) }
            }
        }
    }

    private fun waitFor(text: Int) {
        val label = context.getString(text)
        val found = device.wait(Until.findObject(By.textContains(label)), WAIT_MILLIS)
        if (found == null) shot("missing")
        assertNotNull("\"$label\" does not show. Messages: $messages, requests: $calls", found)
    }

    private fun shot(name: String) {
        Thread.sleep(600)
        device.takeScreenshot(File(context.getExternalFilesDir(null), "$name.png"))
    }

    @Test
    fun uploadsThroughAnycubicsPage() {
        signIn()
        show()
        waitFor(R.string.anycubic_done)
        shot("done")
        assertEquals(1, calls.count { it.endsWith("/v2/cloud_storage/lockStorageSpace") })
        assertEquals(1, calls.count { it.startsWith("PUT ") })
        assertEquals(1, calls.count { it.endsWith("/v2/profile/newUploadFile") })
        // What went out is the whole file with the filament list.
        val sliced = instrumentation.context.assets.open("kobra_x.gcode").readBytes()
        val line = AnycubicGcode.paintInfoLine(AnycubicGcode.read(sliced.inputStream()).filaments)
        val expected = sliced.size + 2 * line.length + "; ams_info = begin\n".length + "; ams_info = end\n".length
        assertEquals(expected.toLong(), messages.last { it.getString("t") == "progress" }.getLong("total"))
    }

    @Test
    fun theFirstTimeAnycubicsLoginShows() {
        show()
        waitFor(R.string.anycubic_login_hint)
        val field = device.wait(Until.findObject(By.clazz("android.widget.EditText")), WAIT_MILLIS)
        shot("login")
        assertNotNull("The login page has no fields", field)
        assertNull(AnycubicSession(context).value)
    }

    @Test
    fun anExpiredLoginLeadsToTheLogin() {
        signIn()
        listOf("files", "getUserStore", "userInfo", "lockStorageSpace").forEach { answers[it] = """{"code":10001,"msg":"expired"}""" }
        show()
        waitFor(R.string.anycubic_login_hint)
    }

    @Test
    fun aRefusedFileShowsAnycubicsReason() {
        signIn()
        answers["lockStorageSpace"] = """{"code":0,"msg":"Insufficient storage"}"""
        show()
        waitFor(R.string.anycubic_error_rejected)
        shot("refused")
        assertEquals(0, calls.count { it.startsWith("PUT ") })
    }

    private companion object {
        const val WAIT_MILLIS = 90_000L
    }
}
