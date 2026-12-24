package ai.picodev.data.updater

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import ai.picodev.BuildConfig
import ai.picodev.data.local.StorageSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import ai.picodev.i18n.L

private const val TAG = "AppUpdateManager"
private const val DEFAULT_VERSION_URL = "https://raw.githubusercontent.com/HassanDevo/Pico-Dev/main/Updates/version.json"
// the updater's prefs (UpdateCheckWorker keeps its "last notified" version there too)
private const val UPDATE_PREFS = "app_update_prefs"
// the version_code beta updates were turned on at (on a beta build: the beta's own, kept up to date by offNoticeDue)
private const val KEY_BETA_ON_AT = "beta_updates_on_at"
// the version_code whose "beta updates turned off" notice was shown
private const val KEY_BETA_OFF_NOTICE = "beta_updates_off_notice"
// before: a plain on/off kept for good; read once by offNoticeDue, then removed
private const val KEY_BETA_UPDATES_OLD = "beta_updates"

/**
 * "Get beta updates" (Settings > Updates). It lasts until the next stable release: a beta build always gets betas
 * (the switch can't be turned off there), and a stable build only while it is still the version the switch was turned
 * on at. So installing any newer stable version turns it off by itself, and the user turns it on again to get the
 * betas after it: no one stays on betas only because the switch was once on.
 */
object BetaUpdates {
    private fun prefs(context: Context) = context.getSharedPreferences(UPDATE_PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean =
        !BuildConfig.IS_ALPHA && (BuildConfig.IS_BETA ||
            prefs(context).getInt(KEY_BETA_ON_AT, -1) == BuildConfig.VERSION_CODE ||
            ai.picodev.data.debug.DeveloperOptions.alwaysBeta(context))

    /** Only on a stable build (on a beta the switch is locked on). */
    fun setEnabled(context: Context, enabled: Boolean) {
        if (BuildConfig.IS_ALPHA) return
        prefs(context).edit().apply {
            if (enabled) putInt(KEY_BETA_ON_AT, BuildConfig.VERSION_CODE) else remove(KEY_BETA_ON_AT)
        }.apply()
    }

    /** Beta updates were on for an older version and turned off by themselves when this stable version was installed. */
    fun turnedOffByStable(context: Context): Boolean {
        // Developer options → Always get beta updates: nothing turns them off
        if (BuildConfig.IS_ALPHA || BuildConfig.IS_BETA || ai.picodev.data.debug.DeveloperOptions.alwaysBeta(context)) return false
        val prefs = prefs(context)
        return prefs.contains(KEY_BETA_ON_AT) && prefs.getInt(KEY_BETA_ON_AT, -1) != BuildConfig.VERSION_CODE
    }

    /**
     * At app start (MainActivity): true on the first start of the stable version that turned beta updates off, so
     * the app tells the user once ([offNoticeShown] after). On a beta it notes the beta, so the next stable one tells.
     */
    fun offNoticeDue(context: Context): Boolean {
        if (BuildConfig.IS_ALPHA) return false
        val prefs = prefs(context)
        prefs.edit().apply {
            if (prefs.contains(KEY_BETA_UPDATES_OLD)) {
                // turned on before this version (old switch): it turned off with this update too
                if (prefs.getBoolean(KEY_BETA_UPDATES_OLD, false) && !prefs.contains(KEY_BETA_ON_AT)) putInt(KEY_BETA_ON_AT, 0)
                remove(KEY_BETA_UPDATES_OLD)
            }
            if (BuildConfig.IS_BETA) putInt(KEY_BETA_ON_AT, BuildConfig.VERSION_CODE)
        }.apply()
        return turnedOffByStable(context) && prefs.getInt(KEY_BETA_OFF_NOTICE, -1) != BuildConfig.VERSION_CODE
    }

    fun offNoticeShown(context: Context) {
        prefs(context).edit().putInt(KEY_BETA_OFF_NOTICE, BuildConfig.VERSION_CODE).apply()
    }
}

data class AppUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val currentVersionCode: Int,
    val currentVersionName: String,
    val downloadUrl: String,
    val changelog: List<String>,
    val isCritical: Boolean = false
)

sealed class DownloadState {
    object Idle : DownloadState()
    data class Downloading(val progress: Float, val downloadedBytes: Long, val totalBytes: Long) : DownloadState()
    data class Completed(val file: File) : DownloadState()
    data class Error(val message: String) : DownloadState()
}

class AppUpdateManager(private val context: Context) {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /** [verifyUpdateApk] results by "path:length:lastModified": "" when the APK is the next Pico Dev, else the problem. */
    private val verifiedApks = ConcurrentHashMap<String, String>()


    /**
     * Checks if a new version is available by fetching centralized version.json from GitHub.
     */
    suspend fun checkForUpdates(
        versionJsonUrl: String = DEFAULT_VERSION_URL,
        forceCheck: Boolean = false
    ): Result<AppUpdateInfo?> = withContext(Dispatchers.IO) {
        // Debug and published APKs share ai.picodev and Pico Dev's signing key, so updates work here too.
        try {
            val request = Request.Builder()
                .url(versionJsonUrl)
                .header("User-Agent", "picoDev-Updater/${BuildConfig.VERSION_NAME}")
                .header("Cache-Control", "no-cache")
                .build()

            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                val errorMsg = when (response.code) {
                    404 -> L.updater.appUpdateManager.versionJsonNotFoundOnGithub
                    403 -> L.updater.appUpdateManager.githubRateLimitExceededOrAccess
                    else -> "Failed to fetch version info: HTTP ${response.code} (${response.message})"
                }
                response.close()
                return@withContext Result.failure(Exception(errorMsg))
            }

            val rawJson = response.body?.string() ?: return@withContext Result.failure(Exception("Empty version response from server"))

            val release = releaseFor(JSONObject(rawJson)) ?: return@withContext Result.success(null)

            // each release (tag v<version>) has the app as PicoDev-v<version>.apk, the chroot build as
            // PicoDev-v<version>-chroot.apk and the x86_64 build as PicoDev-v<version>-x86_64.apk
            // (scripts/build_all_apks.sh): an install keeps getting its own kind
            val downloadUrl = apkUrl(release.name, BuildConfig.APK_SUFFIX)

            if (release.code > BuildConfig.VERSION_CODE && downloadUrl.isNotBlank()) {
                // Verify that the APK asset is actually published and downloadable on GitHub
                if (!isPublished(downloadUrl)) {
                    // Release is not yet fully published or APK is still building on CI
                    return@withContext Result.success(null)
                }

                Result.success(
                    AppUpdateInfo(
                        versionCode = release.code,
                        versionName = release.name,
                        currentVersionCode = BuildConfig.VERSION_CODE,
                        currentVersionName = BuildConfig.VERSION_NAME,
                        downloadUrl = downloadUrl,
                        changelog = release.changelog,
                        isCritical = release.isCritical
                    )
                )
            } else {
                Result.success(null)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to check for updates: ${e.message}", e)
            Result.failure(e)
        }
    }

    private class RemoteRelease(
        val code: Int,
        val name: String,
        val changelog: List<String>,
        val isCritical: Boolean
    )

    /** Alpha has its own package and update policy. Missing Alpha metadata means no compatible release. */
    private fun releaseFor(json: JSONObject): RemoteRelease? {
        if (BuildConfig.IS_ALPHA) {
            val alpha = json.optJSONObject("alpha") ?: return null
            val code = alpha.opt("version_code")?.toString()?.toIntOrNull() ?: return null
            val name = alpha.opt("version_name") as? String ?: return null
            if (code <= 0 || name.isBlank()) return null
            return RemoteRelease(code, name, changelogOf(alpha), alpha.optBoolean("is_critical", false))
        }

        // Beta opt-in follows the higher of stable and beta, including stable's minimum supported code.
        val critical = json.optBoolean("is_critical", false) || BuildConfig.VERSION_CODE < json.optInt("min_supported_version_code", 0)
        val stable = RemoteRelease(json.optInt("version_code", 0), json.optString("version_name", "1.0.0"), changelogOf(json), critical)
        if (!BetaUpdates.isEnabled(context)) return stable
        val beta = json.optJSONObject("beta") ?: return stable
        val betaCode = beta.optInt("version_code", 0)
        val betaName = beta.optString("version_name", "")
        return if (betaCode > stable.code && betaName.isNotBlank()) RemoteRelease(betaCode, betaName, changelogOf(beta), critical) else stable
    }

    private fun changelogOf(json: JSONObject): List<String> = when (val raw = json.opt("changelog")) {
        is org.json.JSONArray -> (0 until raw.length()).map { raw.optString(it) }
        is String -> listOf(raw)
        else -> listOf(L.updater.appUpdateManager.generalImprovementsAndBugFixes)
    }

    private fun apkUrl(versionName: String, suffix: String) =
        "https://github.com/HassanDevo/Pico-Dev/releases/download/v$versionName/PicoDev-v$versionName$suffix.apk"

    /** Whether the release file is on GitHub (a release is published before CI has uploaded its APKs). */
    private fun isPublished(url: String): Boolean = try {
        val probe = Request.Builder()
            .url(url)
            .head()
            .header("User-Agent", "picoDev-Updater/${BuildConfig.VERSION_NAME}")
            .build()
        httpClient.newCall(probe).execute().use { it.isSuccessful || it.isRedirect }
    } catch (_: Exception) {
        false
    }

    /**
     * The chroot build (PicoDev-v<version>-chroot.apk) for an install of the normal build, which has no Ubuntu chroot:
     * try the newest compatible release first, then this app's own version. Both use the same package and key.
     */
    suspend fun findChrootBuild(versionJsonUrl: String = DEFAULT_VERSION_URL): Result<String> = withContext(Dispatchers.IO) {
        try {
            val latest = runCatching {
                val request = Request.Builder()
                    .url(versionJsonUrl)
                    .header("User-Agent", "picoDev-Updater/${BuildConfig.VERSION_NAME}")
                    .header("Cache-Control", "no-cache")
                    .build()
                httpClient.newCall(request).execute().use { r ->
                    if (!r.isSuccessful) null else releaseFor(JSONObject(r.body?.string().orEmpty()))
                }
            }.getOrNull()
            val versions = buildList {
                if (latest != null && latest.code >= BuildConfig.VERSION_CODE && latest.name.isNotBlank()) add(latest.name)
                add(BuildConfig.VERSION_NAME)
            }.distinct()
            val url = versions.map { apkUrl(it, "-chroot") }.firstOrNull { isPublished(it) }
            if (url != null) Result.success(url)
            else Result.failure(Exception("The chroot build of Pico Dev ${versions.first()} is not on GitHub yet. Try again later, or open the releases page."))
        } catch (e: Exception) {
            Log.e(TAG, "Chroot build lookup failed: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Downloads the APK file to cache directory with live progress updates.
     */
    suspend fun downloadApk(
        downloadUrl: String,
        onProgress: (Float, Long, Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        var targetFile: File? = null
        try {
            val request = Request.Builder()
                .url(downloadUrl)
                .header("User-Agent", "picoDev-Updater/${BuildConfig.VERSION_NAME}")
                .build()

            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                response.close()
                return@withContext Result.failure(Exception("Download failed: HTTP ${response.code}"))
            }

            val body = response.body ?: return@withContext Result.failure(Exception("Empty download body"))
            val totalBytes = body.contentLength()

            // private cache, not externalCacheDir: on Android 10 and older other apps could swap the file there before
            // the installer opens it (it reaches the installer through the FileProvider either way)
            val targetDir = context.cacheDir
            // the APK, and Android's installer copies it once more while it installs
            if (totalBytes > 0) {
                StorageSpace.shortage(targetDir, totalBytes * 2 + StorageSpace.MARGIN_BYTES, L.updater.appUpdateManager.theUpdate)?.let {
                    response.close()
                    return@withContext Result.failure(Exception(it))
                }
            }
            val apkFile = File(targetDir, "picoDev_update_${System.currentTimeMillis()}.apk")
            targetFile = apkFile

            body.byteStream().use { input ->
                apkFile.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var bytesRead: Int
                    var downloadedBytes = 0L

                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                        downloadedBytes += bytesRead

                        val progress = if (totalBytes > 0) {
                            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        withContext(Dispatchers.Main) {
                            onProgress(progress, downloadedBytes, totalBytes)
                        }
                    }
                    output.flush()
                }
            }

            // The file is only handed to the installer once it is provably the next Pico Dev: an APK from
            // another package or with another signing key would be a tampered or wrong download.
            val problem = verifyUpdateApk(apkFile)
            if (problem != null) {
                Log.e(TAG, "Refusing the downloaded update: $problem")
                apkFile.delete()
                return@withContext Result.failure(Exception(problem))
            }
            Result.success(apkFile)
        } catch (e: Exception) {
            Log.e(TAG, "Download APK error: ${e.message}", e)
            if (StorageSpace.isOutOfSpace(e)) {
                targetFile?.delete()
                return@withContext Result.failure(Exception(StorageSpace.outOfSpaceMessage(L.updater.appUpdateManager.theUpdate)))
            }
            Result.failure(e)
        }
    }

    /**
     * Checks an APK against the running app before it is installed: the package name must be this app's and
     * the signing certificate(s) must be the ones this app is signed with. Android checks the signature
     * again while installing, but this refuses a wrong or tampered file before the installer is opened.
     * Returns null when it matches, otherwise what is wrong with it.
     */
    fun verifyUpdateApk(apkFile: File): String? {
        if (!apkFile.isFile) return "The downloaded update file is missing"
        // Parsing an APK is slow and installApk() runs on the main thread: the download (IO) already checked it
        val key = "${apkFile.absolutePath}:${apkFile.length()}:${apkFile.lastModified()}"
        verifiedApks[key]?.let { cached -> return if (cached.isEmpty()) null else cached }
        val problem = checkUpdateApk(apkFile)
        verifiedApks[key] = problem ?: ""
        return problem
    }

    @Suppress("DEPRECATION")
    private fun checkUpdateApk(apkFile: File): String? {
        val pm = context.packageManager
        // GET_SIGNING_CERTIFICATES from Android 9; older systems only have the deprecated GET_SIGNATURES
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: return "The downloaded file is not a valid APK"
        if (archive.packageName != context.packageName)
            return "The downloaded APK is for ${archive.packageName}, not ${context.packageName}"
        val self = try {
            pm.getPackageInfo(context.packageName, flags)
        } catch (_: PackageManager.NameNotFoundException) {
            return "Could not read this app's signing information"
        }
        val archiveSigners = signerDigests(archive)
        val selfSigners = signerDigests(self)
        if (archiveSigners.isEmpty() || selfSigners.isEmpty())
            return "The downloaded APK or this app has no signing certificate"
        // every signer of the file must be one of this app's: a file signed by someone else is refused
        if (archiveSigners != selfSigners)
            return "The downloaded APK is signed with a different key than this app: refusing it"
        return null
    }

    /** SHA-256 of each certificate that signed an APK (array of signatures, or the SigningInfo of Android 9+). */
    @Suppress("DEPRECATION")
    private fun signerDigests(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // the keys that actually signed this APK, not the rotation history: an update must use the current key
            info.signingInfo?.apkContentsSigners.orEmpty().toList()
        } else {
            info.signatures.orEmpty().toList()
        }
        return signatures.mapTo(LinkedHashSet()) { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        }
    }

    /**
     * Launches the system Package Installer using FileProvider.
     */
    fun installApk(apkFile: File): Boolean {
        return try {
            // A file of ours (an update, or the chroot build) must still be the next Pico Dev when it is
            // installed: it may have been swapped since it was downloaded. Other packages (Termux:X11)
            // are checked by their own caller.
            val archivePackage = context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)?.packageName
            if (archivePackage == context.packageName) {
                verifyUpdateApk(apkFile)?.let { problem ->
                    Log.e(TAG, "Refusing to install the APK: $problem")
                    return false
                }
            }
            val authority = "${context.packageName}.fileprovider"
            val apkUri = FileProvider.getUriForFile(context, authority, apkFile)

            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            // Android 8.0+ Unknown sources permission check
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!context.packageManager.canRequestPackageInstalls()) {
                    val manageIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        data = Uri.parse("package:${context.packageName}")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(manageIntent)
                    return false
                }
            }

            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch package installer: ${e.message}", e)
            false
        }
    }
}
