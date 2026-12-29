package app.orcinus.shadow.core.ui.anycubic

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.File
import java.util.UUID
import org.json.JSONObject

/** The login of the cloud's page, kept in the app's private storage and never in a backup. */
internal class AnycubicSession(context: Context) {
    private val file = File(context.noBackupFilesDir, "anycubic_cloud.json")

    var value: String?
        get() = file.takeIf { it.isFile }?.readText()
        set(session) {
            if (session == null) file.delete() else file.writeText(session)
        }

    /** Signs out: the kept login, and what the page left in the WebView. */
    fun clear() {
        value = null
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
    }
}

/** For the device test only: answers the page's requests instead of Anycubic's server. */
internal object AnycubicTestHooks {
    @Volatile var responder: ((WebResourceRequest) -> WebResourceResponse?)? = null

    @Volatile var onMessage: ((JSONObject) -> Unit)? = null
}

/**
 * Anycubic Cloud's own page for the user's files in a WebView. The user signs in
 * there, and the page uploads the file, so the app needs neither Anycubic's app
 * secrets nor a request signature of its own. assets/anycubic/upload.js hands
 * the page the file and reports what it answers.
 */
@SuppressLint("SetJavaScriptEnabled")
internal class AnycubicCloudPage(
    private val context: Context,
    private val session: AnycubicSession,
    private val gcode: File,
    private val name: String,
    private val listener: Listener,
) {
    interface Listener {
        /** The page asks the user to sign in, and has to be seen. */
        fun onLogin()

        fun onStarted()

        fun onProgress(sent: Long, total: Long)

        fun onUploaded()

        /** Anycubic's message, or null when it gave none. */
        fun onRejected(message: String?)

        fun onExpired()

        fun onPageError(message: String)
    }

    private val filePath = "/__orcinus__/" + UUID.randomUUID()
    private var script: ScriptHandler? = null
    private var closed = false

    val view: WebView = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        webViewClient = PageClient()
        webChromeClient = PageChrome()
    }

    init {
        WebViewCompat.addWebMessageListener(view, "OrcinusUpload", setOf(ORIGIN)) { _, message, _, isMainFrame, _ ->
            if (isMainFrame && !closed) message.data?.let(::receive)
        }
        installScript()
    }

    fun load() = view.loadUrl("$ORIGIN/file")

    /** The kept login is no longer taken: the page starts again without it, and shows its login. */
    fun restartSignedOut() {
        session.value = null
        installScript()
        view.evaluateJavascript("sessionStorage.clear(); localStorage.removeItem('XX-Token');") { if (!closed) load() }
    }

    fun close() {
        if (closed) return
        closed = true
        view.stopLoading()
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }

    private fun installScript() {
        script?.remove()
        val config = JSONObject()
            .put("session", session.value ?: JSONObject.NULL)
            .put("file", JSONObject().put("url", filePath).put("name", name).put("size", gcode.length()))
        val source = context.assets.open("anycubic/upload.js").bufferedReader().use { it.readText() }
        script = WebViewCompat.addDocumentStartJavaScript(view, source.replace("__CONFIG__", config.toString()), setOf(ORIGIN))
    }

    private fun receive(data: String) {
        val message = runCatching { JSONObject(data) }.getOrNull() ?: return
        AnycubicTestHooks.onMessage?.invoke(message)
        when (message.optString("t")) {
            "session" -> session.value = message.getString("v")
            "started" -> listener.onStarted()
            "progress" -> listener.onProgress(message.optLong("loaded"), message.optLong("total"))
            "expired" -> listener.onExpired()
            "lock", "put", "claim" -> when {
                !message.optBoolean("ok") -> listener.onRejected(message.optString("msg").ifBlank { null })
                message.optString("t") == "claim" -> listener.onUploaded()
            }
        }
    }

    private inner class PageClient : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (request.url.host == HOST && request.url.path == filePath) {
                return WebResourceResponse("application/octet-stream", null, gcode.inputStream())
            }
            return AnycubicTestHooks.responder?.invoke(request)
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (!closed && Uri.parse(url).host == LOGIN_HOST) listener.onLogin()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!closed && request.isForMainFrame) listener.onPageError(error.description?.toString().orEmpty())
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (!closed && request.isForMainFrame) listener.onPageError("HTTP ${response.statusCode}")
        }

        /** Android may end the browser's process; without this answer the app would end with it. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (!closed) listener.onPageError("WebView")
            return true
        }
    }

    private inner class PageChrome : WebChromeClient() {
        override fun onJsBeforeUnload(view: WebView, url: String, message: String, result: JsResult): Boolean {
            result.confirm()
            return true
        }
    }

    companion object {
        const val HOST = "cloud-universe.anycubic.com"
        const val ORIGIN = "https://$HOST"
        const val LOGIN_HOST = "uc.makeronline.com"

        fun isSupported(): Boolean =
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
                WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
    }
}
