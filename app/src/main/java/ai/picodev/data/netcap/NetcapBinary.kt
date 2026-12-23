package ai.picodev.data.netcap

import ai.picodev.BuildConfig
import android.content.Context
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** libcap-ng owns bin/netcap. Never launch, overwrite or remove that path, even during migration. */
internal class NetcapBinary(private val binDir: File) {
    private val target = File(binDir, "picodev-netcap")
    private val legacy = File(binDir, "netcap")

    /** Cheap UI hint only. The executable is checked on the IO dispatcher at every engine start. */
    fun hasCandidate(): Boolean = target.canExecute() || (!target.exists() && legacy.canExecute())

    fun ensure(expectedSha256: String, extract: (File) -> Unit): File {
        if (target.canExecute() && target.matchesHash(expectedSha256)) return target

        binDir.mkdirs()
        val tmp = File.createTempFile(".picodev-netcap-", ".tmp", binDir)
        try {
            // A matching engine from an older APK can migrate offline. Recheck the copy before publishing it.
            if (!target.exists() && legacy.matchesHash(expectedSha256)) {
                legacy.inputStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
            } else {
                extract(tmp)
            }
            if (!tmp.matchesHash(expectedSha256)) throw IOException("Network Interceptor executable checksum mismatch")
            if (!tmp.setExecutable(true, true) || !tmp.renameTo(target)) throw IOException("Cannot install $target")
            return target
        } finally {
            tmp.delete()
        }
    }

    private fun File.matchesHash(expected: String): Boolean = try {
        if (!isFile || canonicalFile != File(binDir.canonicalFile, name)) false
        else {
            val digest = MessageDigest.getInstance("SHA-256")
            forEachBlock(64 * 1024) { bytes, size -> digest.update(bytes, 0, size) }
            digest.digest().joinToString("") { "%02x".format(it) } == expected
        }
    } catch (_: IOException) {
        false
    }

    companion object {
        private const val ASSET = "netcap.xz"
        private val SHA256 = Regex("[0-9a-f]{64}")

        /** The packed engine doesn't change while the app runs. */
        @Volatile private var cachedBundledSha: String? = null

        /**
         * SHA-256 of the engine packed into this build: the hash next to bin/netcap.xz (written when it was packed),
         * else the build's pin (BuildConfig.NETCAP_BINARY_SHA256, from netcap/release.json), else computed from the
         * archive. The packed hash goes first because a locally built engine (debug: version "-local") differs from
         * the published one the pin describes.
         */
        fun bundledSha(context: Context): String {
            cachedBundledSha?.let { return it }
            val stored = runCatching {
                context.assets.open("bin/netcap.sha256").bufferedReader().use { it.readText().trim() }
            }.getOrNull()?.takeIf { it.matches(SHA256) }
            val pinned = BuildConfig.NETCAP_BINARY_SHA256.takeIf { it.matches(SHA256) }
            val sha = stored ?: pinned ?: packedSha(context)
            cachedBundledSha = sha
            return sha
        }

        /** Fallback for a packed engine without a hash file or pin: hash the archive's contents. */
        private fun packedSha(context: Context): String {
            val digest = MessageDigest.getInstance("SHA-256")
            XZInputStream(BufferedInputStream(context.assets.open("bin/$ASSET"), 64 * 1024)).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
