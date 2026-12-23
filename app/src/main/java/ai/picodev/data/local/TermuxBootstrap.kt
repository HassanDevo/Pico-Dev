package ai.picodev.data.local

import ai.picodev.i18n.L
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.IOException

/** Only stable APT/Android 7 releases of the official repository are compatible with our dpkg hooks. */
internal data class TermuxBootstrap(
    val tag: String,
    val arch: String,
    val size: Long,
    val digest: String,
    val asset: String = "bootstrap-$arch.zip",
    private val downloadUrl: String? = null,
) {
    val url get() = downloadUrl ?: "$RELEASES/download/${tag.replace("+", "%2B")}/$asset"

    companion object {
        const val RELEASES = "https://github.com/termux/termux-packages/releases"
        const val PICO_RELEASES = "https://github.com/HassanDevo/Pico-Dev-RSS/releases/download/v1.0.0"
        private const val API = "https://api.github.com/repos/termux/termux-packages/releases"

        /**
         * Pico Dev's own full rootfs from Pico-Dev-RSS, with the size and SHA-256 GitHub publishes for it. It ships
         * the packages Pico Dev needs, so the install is shorter than a bare Termux bootstrap plus packages.
         */
        fun pico(arch: String): TermuxBootstrap = if (arch == "x86_64") {
            TermuxBootstrap("v1.0.0", arch, 419_473_812L, "efa5a6a098548444e7bc33e5e78bafa4389c27e923a4b9546c7ed5f119890e3b",
                "bootrapz_x86_64_2026-11-20.zip", "$PICO_RELEASES/bootrapz_x86_64_2026-11-20.zip")
        } else {
            TermuxBootstrap("v1.0.0", arch, 400_054_861L, "1fbf9c908375184a8c33c1ea6defbe9f74291488efee74f2760a08604a6f354b",
                "bootrapz_2026-11-19.zip", "$PICO_RELEASES/bootrapz_2026-11-19.zip")
        }
        private val supported = Regex("""bootstrap-\d{4}\.\d{2}\.\d{2}-r\d+\+apt\.android-7""")

        private class ApiLimited(val status: Int) : IOException("GitHub API HTTP $status")

        fun latest(client: OkHttpClient, arch: String): TermuxBootstrap = try {
            fromApi(client, arch)
        } catch (e: ApiLimited) {
            // Both API endpoints share the same anonymous quota. The public release page is separate.
            LocalEnvironmentManager.log("${e.message} · $RELEASES/latest")
            fromReleasePage(client, arch)
        }

        private fun fromApi(client: OkHttpClient, arch: String): TermuxBootstrap {
            fun fetch(path: String): String {
                val request = Request.Builder().url(API + path)
                    .header("User-Agent", "Pico Dev").header("Accept", "application/vnd.github+json").build()
                return client.newCall(request).execute().use { response ->
                    if (response.code == 403 || response.code == 429) throw ApiLimited(response.code)
                    if (!response.isSuccessful) throw IOException("GitHub HTTP ${response.code}")
                    response.body?.string() ?: throw IOException(L.local.environmentManager.downloadFailedEmptyResponseBody)
                }
            }
            // GitHub's "latest" may belong to another variant. Never silently use a dated snapshot.
            val latest = try {
                JSONObject(fetch("/latest"))
            } catch (e: ApiLimited) {
                throw e
            } catch (_: IOException) {
                null
            } catch (_: org.json.JSONException) {
                null
            }
            if (latest != null) parse(latest, arch)?.let { return it }
            val releases = JSONArray(fetch("?per_page=30"))
            for (i in 0 until releases.length()) {
                parse(releases.getJSONObject(i), arch)?.let { return it }
            }
            throw IOException(L.onboarding.packages.noRelease)
        }

        private fun fromReleasePage(client: OkHttpClient, arch: String): TermuxBootstrap {
            fun request(url: String, head: Boolean = false): okhttp3.Response {
                val builder = Request.Builder().url(url).header("User-Agent", "Pico Dev")
                if (head) builder.head()
                val response = client.newCall(builder.build()).execute()
                if (!response.isSuccessful) {
                    response.close()
                    throw IOException("GitHub HTTP ${response.code} · $url")
                }
                return response
            }

            // Resolve latest just once so a release published mid-install cannot change the archive.
            val tag = request("$RELEASES/latest", head = true).use { response ->
                val url = response.request.url
                val name = url.pathSegments.last()
                if (url.host != "github.com" || url.pathSegments.dropLast(1) !=
                    listOf("termux", "termux-packages", "releases", "tag") || !supported.matches(name)
                ) throw IOException(L.onboarding.packages.noRelease)
                name
            }
            val html = request("$RELEASES/expanded_assets/$tag").use {
                it.body?.string() ?: throw IOException(L.local.environmentManager.downloadFailedEmptyResponseBody)
            }
            // Match the exact asset row. Never take a digest from a sibling architecture or follow an HTML link.
            val path = "/termux/termux-packages/releases/download/$tag/bootstrap-$arch.zip"
            val row = Jsoup.parse(html).select("a[href]").firstOrNull {
                it.attr("href").replace("%2B", "+", ignoreCase = true) == path
            }?.closest("li") ?: throw IOException(L.onboarding.packages.noRelease)
            val digest = Regex("""\bsha256:([a-fA-F0-9]{64})\b""").find(row.text())?.groupValues?.get(1)
                ?: throw IOException(L.onboarding.packages.noDigest)
            // GitHub displays a rounded size. Read the exact byte count from the tagged asset.
            val archive = TermuxBootstrap(tag, arch, 0L, digest)
            val size = request(archive.url, head = true).use {
                it.header("Content-Length")?.toLongOrNull()?.takeIf { bytes -> bytes > 0 }
                    ?: throw IOException(L.onboarding.packages.noDigest)
            }
            return archive.copy(size = size)
        }

        private fun parse(release: JSONObject, arch: String): TermuxBootstrap? {
            val tag = release.optString("tag_name")
            if (!supported.matches(tag) || release.optBoolean("draft") || release.optBoolean("prerelease")) return null
            val assets = release.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                if (asset.optString("name") != "bootstrap-$arch.zip" || asset.optString("state") != "uploaded") continue
                val digest = asset.optString("digest")
                val size = asset.optLong("size")
                if (!digest.matches(Regex("sha256:[a-fA-F0-9]{64}")) || size <= 0) {
                    throw IOException(L.onboarding.packages.noDigest)
                }
                return TermuxBootstrap(tag, arch, size, digest.substringAfter(':'))
            }
            return null
        }
    }
}
