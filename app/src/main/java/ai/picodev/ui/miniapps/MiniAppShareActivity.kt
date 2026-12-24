package ai.picodev.ui.miniapps

import ai.picodev.redirectToAlphaPreview
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import ai.picodev.SafeComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import ai.picodev.data.miniapps.MiniApp
import ai.picodev.data.miniapps.MiniAppIntents
import ai.picodev.data.miniapps.MiniAppRuntime
import ai.picodev.data.miniapps.MiniApps
import ai.picodev.theme.GeminiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import ai.picodev.i18n.L

/**
 * "Mini app" in Android's share sheet: pick which mini app gets what was shared. Files are copied into that app's
 * own folder (data/inbox/…), text and links go along as they are; the app gets it as an `intent` event.
 */
class MiniAppShareActivity : SafeComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (redirectToAlphaPreview()) return
        val type = intent.type ?: "*/*"
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
        @Suppress("DEPRECATION")
        val stream: Uri? = if (intent.action == Intent.ACTION_SEND_MULTIPLE) intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.firstOrNull()
            else intent.getParcelableExtra(Intent.EXTRA_STREAM)
        // Pico Dev's own private files are never copied into a mini app for another app
        if (stream != null && !ai.picodev.data.files.IncomingUriGuard.allowed(this, intent, stream)) {
            ai.picodev.data.files.IncomingUriGuard.toastRefused(this)
            finish()
            return
        }
        // a mini app package (by type, name or contents): that's an install, not something for an app
        if (stream != null && intent.action == Intent.ACTION_SEND) {
            lifecycleScope.launch {
                if (isPackage(stream, type)) {
                    val install = Intent(this@MiniAppShareActivity, MiniAppInstallActivity::class.java).setAction(Intent.ACTION_VIEW)
                        .setDataAndType(stream, ai.picodev.data.miniapps.MiniAppSigning.MIME)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (ai.picodev.data.files.IncomingUriGuard.isPicoDevPrivate(this@MiniAppShareActivity, stream)) ai.picodev.data.files.IncomingUriGuard.signOwn(this@MiniAppShareActivity, install)
                    startActivity(install)
                    finish()
                } else showTargets(type, text, subject, stream)
            }
            return
        }
        showTargets(type, text, subject, stream)
    }

    private fun displayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: uri.path?.substringAfterLast('/')?.takeIf { it.contains('.') }

    private suspend fun isPackage(uri: Uri, type: String): Boolean {
        if (type == ai.picodev.data.miniapps.MiniAppSigning.MIME) return true
        val name = withContext(Dispatchers.IO) { displayName(uri) }
        if (name != null) return name.endsWith(".agapp", ignoreCase = true)
        // no name (some chat apps): look inside when the type says "some file"
        if (type != "application/octet-stream" && type != "application/zip" && type != "*/*") return false
        return withContext(Dispatchers.IO) {
            val tmp = File(cacheDir, "share-sniff-${System.nanoTime()}")
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024); var total = 0L
                        while (true) { val n = input.read(buf); if (n < 0) break; total += n; if (total > 100L * 1024 * 1024) return@withContext false; out.write(buf, 0, n) }
                    }
                }
                ai.picodev.data.miniapps.MiniAppSigning.looksLikePackage(tmp)
            } catch (_: Exception) { false } finally { tmp.delete() }
        }
    }

    private fun showTargets(type: String, text: String?, subject: String?, stream: Uri?) {
        val targets = MiniAppIntents.targets(this, "share", type)
        if (targets.isEmpty()) {
            Toast.makeText(this, L.miniapps.miniAppShareActivity.noMiniAppAcceptsType(type), Toast.LENGTH_LONG).show(); finish(); return
        }
        setContent {
            GeminiTheme {
                ActionSheet(
                    title = L.miniapps.miniAppShareActivity.sendToAMiniApp,
                    items = targets.map { NativeDialog.SheetItem(it.id, it.name, if (it.signed) "▣" else "◇", false) },
                    onDismiss = { finish() },
                ) { id -> deliver(targets.first { it.id == id }, type, text, subject, stream) }
            }
        }
    }

    /** Files shared into a mini app are copied into its inbox: keep a share from filling private storage. */
    private companion object {
        const val TAG = "MiniAppShare"
        const val MAX_SHARED_BYTES = 64L * 1024 * 1024
    }

    private fun deliver(app: MiniApp, type: String, text: String?, subject: String?, stream: Uri?) = lifecycleScope.launch {
        val intent = JSONObject().put("action", "share").put("type", type).put("from", JSONObject().put("id", "android").put("name", "Android"))
        text?.let { intent.put("text", it) }
        subject?.let { intent.put("title", it) }
        val copied = stream?.let { uri ->
            withContext(Dispatchers.IO) { copySharedFile(uri, app.id) }
        }
        copied?.let { intent.put("path", it) }
        if (stream != null && copied == null) {
            Toast.makeText(this@MiniAppShareActivity, L.miniapps.shareFileNotCopied, Toast.LENGTH_LONG).show()
        }
        MiniAppRuntime.deliverIntent(app.id, intent)
        MiniAppActivity.launch(this@MiniAppShareActivity, app.id)
        finish()
    }

    /** Copies one shared file with a streaming cap; a failure or oversized file removes the partial copy. */
    private fun copySharedFile(uri: Uri, appId: String): String? {
        var partial: File? = null
        return try {
            var name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: uri.lastPathSegment ?: "shared"
            name = name.replace(Regex("[/\\\\]"), "_").ifBlank { "shared" }
            if (name == "." || name == "..") name = "_$name"
            val dir = File(MiniApps.filesDir(this, appId), "inbox").also { it.mkdirs() }
            var f = File(dir, name)
            var n = 1
            while (f.exists()) f = File(dir, "${n++}-$name")
            partial = f
            val input = contentResolver.openInputStream(uri) ?: throw java.io.IOException("Cannot open shared file")
            input.use { src ->
                f.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = src.read(buf)
                        if (read < 0) break
                        if (read == 0) continue
                        total += read
                        if (total > MAX_SHARED_BYTES) throw java.io.IOException("Shared file is larger than ${MAX_SHARED_BYTES / (1024 * 1024)} MB")
                        out.write(buf, 0, read)
                    }
                }
            }
            "data/inbox/${f.name}"
        } catch (e: java.io.IOException) {
            runCatching { partial?.delete() }
            Log.w(TAG, "Shared file was not copied: ${e.message}")
            null
        } catch (e: SecurityException) {
            runCatching { partial?.delete() }
            Log.w(TAG, "Shared file was not readable: ${e.message}")
            null
        } catch (e: Exception) {
            runCatching { partial?.delete() }
            Log.w(TAG, "Shared file was not copied: ${e.message}")
            null
        }
    }
}
