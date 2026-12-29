package app.orcinus.shadow.core.ui.anycubic

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.orcinus.shadow.core.designsystem.component.OrcaButton
import app.orcinus.shadow.core.designsystem.component.OrcaOutlinedButton
import app.orcinus.shadow.core.designsystem.theme.OrcaTheme
import app.orcinus.shadow.core.model.ExternalDocumentReference
import app.orcinus.shadow.core.ui.R
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Whether [printerModel] (printer_model of the printer preset) prints from Anycubic Cloud. */
fun isAnycubicPrinter(printerModel: String?): Boolean = printerModel?.startsWith("Anycubic") == true

/**
 * Sends the sliced G-code to the user's files in Anycubic Cloud, which
 * Anycubic's app prints from. [gcode] offers the file, as the share sheet gets
 * it. The first time the user signs in on Anycubic's own page; nothing is
 * printed before the user starts it in Anycubic's app.
 */
@Composable
fun AnycubicCloudDialog(gcode: suspend () -> ExternalDocumentReference?, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val source by rememberUpdatedState(gcode)
    val upload = remember { AnycubicUpload(context, scope) { source() } }
    LaunchedEffect(upload) { upload.start() }
    DisposableEffect(upload) { onDispose(upload::close) }
    // A tap beside the dialog must not end an upload; Back and the buttons do.
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        val view = LocalView.current
        DisposableEffect(view) {
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = false }
        }
        AnycubicCloudContent(upload, onClose)
    }
}

@Composable
private fun AnycubicCloudContent(upload: AnycubicUpload, onClose: () -> Unit) {
    val colors = OrcaTheme.colors
    val phase = upload.phase
    val login = phase is AnycubicPhase.Login
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.window)
            .safeDrawingPadding(),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Anycubic Cloud", color = colors.text, style = OrcaTheme.typography.head16, modifier = Modifier.weight(1f))
            if (phase !is AnycubicPhase.Done) OrcaOutlinedButton(stringResource(R.string.anycubic_cancel), onClick = onClose)
        }
        if (login) {
            Text(
                text = stringResource(R.string.anycubic_login_hint),
                color = colors.text,
                style = OrcaTheme.typography.body14,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            // The page works behind the status and is seen only while the user signs in.
            upload.page?.let { page ->
                AndroidView(factory = { page.view }, modifier = Modifier.fillMaxSize())
            }
            if (!login) AnycubicStatus(upload, phase, onClose)
        }
    }
}

@Composable
private fun AnycubicStatus(upload: AnycubicUpload, phase: AnycubicPhase, onClose: () -> Unit) {
    val colors = OrcaTheme.colors
    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.window)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        val headline = when (phase) {
            AnycubicPhase.Preparing -> stringResource(R.string.anycubic_preparing)
            AnycubicPhase.Connecting, AnycubicPhase.Login -> stringResource(R.string.anycubic_connecting)
            is AnycubicPhase.Uploading -> stringResource(R.string.anycubic_uploading)
            AnycubicPhase.Done -> stringResource(R.string.anycubic_done)
            is AnycubicPhase.Failed -> stringResource(R.string.anycubic_failed)
        }
        Text(
            text = headline,
            color = when (phase) {
                AnycubicPhase.Done -> colors.accent
                is AnycubicPhase.Failed -> colors.error
                else -> colors.text
            },
            style = OrcaTheme.typography.head16,
        )
        when (phase) {
            is AnycubicPhase.Failed -> phase.text(context)
            AnycubicPhase.Done -> stringResource(R.string.anycubic_done_hint)
            else -> null
        }?.let { Text(it, color = colors.text, style = OrcaTheme.typography.body14, modifier = Modifier.padding(top = 8.dp)) }
        val progress = Modifier.fillMaxWidth().padding(top = 16.dp)
        when {
            phase is AnycubicPhase.Uploading && phase.fraction > 0f ->
                LinearProgressIndicator(progress = { phase.fraction }, modifier = progress, color = colors.accent, trackColor = colors.accentSubtle)
            phase !is AnycubicPhase.Failed && phase != AnycubicPhase.Done -> LinearProgressIndicator(modifier = progress, color = colors.accent, trackColor = colors.accentSubtle)
        }
        upload.name?.let { name ->
            Text(name, color = colors.text, style = OrcaTheme.typography.head14, modifier = Modifier.padding(top = 20.dp, bottom = 4.dp))
        }
        upload.info?.filaments?.forEach { filament ->
            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(18.dp).clip(CircleShape).background(Color(filament.rgb or OPAQUE)))
                val text = stringResource(R.string.anycubic_filament, filament.index + 1, filament.material)
                Text(
                    text = filament.grams?.let { text + ", %.1f g".format(it) } ?: text,
                    color = colors.text,
                    style = OrcaTheme.typography.body14,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }
        if (phase == AnycubicPhase.Done) {
            OrcaButton(stringResource(R.string.anycubic_open_app), onClick = { openAnycubicApp(context) }, modifier = Modifier.fillMaxWidth().padding(top = 20.dp))
            OrcaOutlinedButton(stringResource(R.string.anycubic_close), onClick = onClose, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        if (phase is AnycubicPhase.Failed) {
            OrcaButton(stringResource(R.string.anycubic_retry), onClick = upload::start, modifier = Modifier.fillMaxWidth().padding(top = 20.dp))
        }
    }
}

internal sealed interface AnycubicPhase {
    data object Preparing : AnycubicPhase

    data object Connecting : AnycubicPhase

    data object Login : AnycubicPhase

    data class Uploading(val fraction: Float) : AnycubicPhase

    data object Done : AnycubicPhase

    data class Failed(val reason: AnycubicFailure, val detail: String? = null) : AnycubicPhase {
        fun text(context: Context): String = context.getString(reason.text) + detail?.let { "\n$it" }.orEmpty()
    }
}

internal enum class AnycubicFailure(val text: Int) {
    FILE(R.string.anycubic_error_file),
    WEBVIEW(R.string.anycubic_error_webview),
    PAGE(R.string.anycubic_error_page),
    TIMEOUT(R.string.anycubic_error_timeout),
    LOGIN(R.string.anycubic_error_login),
    REJECTED(R.string.anycubic_error_rejected),
}

/** One upload: the file with Anycubic's filament list, then the cloud's page until it has taken it. */
internal class AnycubicUpload(
    private val context: Context,
    private val scope: CoroutineScope,
    private val source: suspend () -> ExternalDocumentReference?,
) : AnycubicCloudPage.Listener {
    var phase: AnycubicPhase by mutableStateOf(AnycubicPhase.Preparing)
        private set
    var name: String? by mutableStateOf(null)
        private set
    var info: AnycubicGcodeInfo? by mutableStateOf(null)
        private set
    var page: AnycubicCloudPage? by mutableStateOf(null)
        private set

    private val folder = File(context.cacheDir, "anycubic/${UUID.randomUUID()}")
    private var gcode: File? = null
    private var expired = false
    private var timeout: Job? = null

    fun start() {
        closePage()
        expired = false
        phase = AnycubicPhase.Preparing
        // A WebView lives on the main thread, whatever the scope runs on.
        scope.launch(Dispatchers.Main) {
            val file = gcode ?: runCatching { prepare() }.getOrNull()
            gcode = file
            when {
                file == null -> phase = AnycubicPhase.Failed(AnycubicFailure.FILE)
                !AnycubicCloudPage.isSupported() -> phase = AnycubicPhase.Failed(AnycubicFailure.WEBVIEW)
                else -> {
                    phase = AnycubicPhase.Connecting
                    page = AnycubicCloudPage(context, AnycubicSession(context), file, checkNotNull(name), this@AnycubicUpload).also { it.load() }
                    restartTimeout()
                }
            }
        }
    }

    fun close() {
        timeout?.cancel()
        closePage()
        folder.deleteRecursively()
    }

    private suspend fun prepare(): File? {
        val uri = source()?.let { Uri.parse(it.value) } ?: return null
        val (file, title, read) = withContext(Dispatchers.IO) {
            folder.mkdirs()
            val raw = File(folder, "sliced.gcode")
            context.contentResolver.openInputStream(uri)?.use { input -> raw.outputStream().use { input.copyTo(it) } } ?: return@withContext null
            val title = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            val read = raw.inputStream().use(AnycubicGcode::read)
            val file = if (read.canAddPaintInfo) File(folder, "anycubic.gcode").also { AnycubicGcode.addPaintInfo(raw, it, read) } else raw
            Triple(file, AnycubicGcode.cloudName(title), read)
        } ?: return null
        name = title
        info = read
        return file
    }

    override fun onLogin() {
        if (finished()) return
        timeout?.cancel()
        phase = AnycubicPhase.Login
    }

    override fun onStarted() {
        if (finished()) return
        phase = AnycubicPhase.Uploading(0f)
        restartTimeout()
    }

    override fun onProgress(sent: Long, total: Long) {
        if (finished() || total <= 0) return
        phase = AnycubicPhase.Uploading((sent.toFloat() / total).coerceIn(0f, 1f))
        restartTimeout()
    }

    override fun onUploaded() {
        if (finished()) return
        timeout?.cancel()
        phase = AnycubicPhase.Done
        closePage()
    }

    override fun onRejected(message: String?) = fail(AnycubicFailure.REJECTED, message)

    override fun onExpired() {
        if (finished()) return
        if (expired) return fail(AnycubicFailure.LOGIN)
        expired = true
        phase = AnycubicPhase.Connecting
        restartTimeout()
        page?.restartSignedOut()
    }

    override fun onPageError(message: String) = fail(AnycubicFailure.PAGE, message)

    private fun finished() = phase is AnycubicPhase.Failed || phase == AnycubicPhase.Done

    private fun fail(reason: AnycubicFailure, detail: String? = null) {
        if (finished()) return
        timeout?.cancel()
        phase = AnycubicPhase.Failed(reason, detail)
        closePage()
    }

    private fun closePage() {
        page?.close()
        page = null
    }

    /** Anycubic may change its page: without a word from it for this long, the upload has failed. */
    private fun restartTimeout() {
        timeout?.cancel()
        timeout = scope.launch(Dispatchers.Main) {
            delay(TIMEOUT_MILLIS)
            fail(AnycubicFailure.TIMEOUT)
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 45_000L
    }
}

private fun openAnycubicApp(context: Context) {
    val launch = context.packageManager.getLaunchIntentForPackage(ANYCUBIC_APP)
        ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$ANYCUBIC_APP"))
    runCatching { context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private const val ANYCUBIC_APP = "ac.cloud.com"
private const val OPAQUE = 0xFF000000.toInt()
