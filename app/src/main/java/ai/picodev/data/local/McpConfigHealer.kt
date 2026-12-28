package ai.picodev.data.local

import android.content.Context
import android.util.Log
import ai.picodev.data.remote.LocalServerAuth
import ai.picodev.data.remote.McpDeviceId
import org.json.JSONObject
import java.io.File

/**
 * Heals stale `X-Device-Id` headers on Pico Dev's own local MCP endpoints in the OpenCode bridge's saved configs
 * (`~/.picodev_bridge/opencode`: mcp_servers.json, opencode.json, crew.json). Deep Reset rotates the key; a server
 * saved with an older key would otherwise keep getting Unauthorized. The Go bridge also heals the saved list whenever
 * it reads it; this covers app start, bridge start and Deep Reset immediately after rotating [LocalServerAuth].
 * Only headers of [McpDeviceId.isAppEndpoint] servers are touched; every other server is left as it is.
 */
internal object McpConfigHealer {
    private const val TAG = "McpConfigHealer"
    private const val MAX_FILE_BYTES = 2_000_000L

    private class Snapshot(val json: JSONObject, val text: String)

    /** Heals the bridge's OpenCode configs under the app's Home directory. */
    fun healAll(context: Context) {
        val home = runCatching { LocalEnvironmentManager.getHomeDir(context) }.getOrNull() ?: return
        val key = runCatching { LocalServerAuth.key(context) }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
        healHome(home, key)
    }

    fun healHome(home: File, currentKey: String) {
        val dir = File(home, ".picodev_bridge/opencode")
        if (!dir.isDirectory) return
        healServerMap(File(dir, "mcp_servers.json"), currentKey)
        healCrew(File(dir, "crew.json"), currentKey)
        healOpenCodeConfig(File(dir, "opencode.json"), currentKey)
    }

    private fun healServerMap(file: File, key: String) {
        val snap = readJson(file) ?: return
        if (healServers(snap.json, key)) writeJson(file, snap.json, snap.text)
    }

    private fun healCrew(file: File, key: String) {
        val snap = readJson(file) ?: return
        val root = snap.json
        var changed = false
        for (field in root.keys().asSequence().toList()) {
            if (field.equals("servers", ignoreCase = true)) {
                val servers = root.optJSONObject(field) ?: continue
                if (healServers(servers, key)) {
                    root.put(field, servers)
                    changed = true
                }
            }
        }
        if (changed) writeJson(file, root, snap.text)
    }

    private fun healOpenCodeConfig(file: File, key: String) {
        val snap = readJson(file) ?: return
        val root = snap.json
        val mcp = root.optJSONObject("mcp") ?: return
        val servers = mcp.optJSONObject("servers") ?: return
        if (!healServers(servers, key)) return
        mcp.put("servers", servers)
        root.put("mcp", mcp)
        writeJson(file, root, snap.text)
    }

    private fun healServers(servers: JSONObject, key: String): Boolean {
        var changed = false
        for (name in servers.keys().asSequence().toList()) {
            val server = servers.optJSONObject(name) ?: continue
            if (healServer(server, key)) {
                servers.put(name, server)
                changed = true
            }
        }
        return changed
    }

    private fun healServer(server: JSONObject, key: String): Boolean {
        val url = server.opt("url") as? String ?: return false
        if (!McpDeviceId.isAppEndpoint(url)) return false
        if (!server.has("headers") || server.isNull("headers")) {
            server.put("headers", JSONObject().put(McpDeviceId.HEADER, key))
            return true
        }
        val headers = server.optJSONObject("headers") ?: return false
        val names = headers.keys().asSequence().filter { McpDeviceId.isHeader(it) }.toList()
        val current = if (names.size == 1 && names[0] == McpDeviceId.HEADER) headers.opt(McpDeviceId.HEADER) as? String else null
        if (names.size == 1 && current == key) return false
        names.forEach { headers.remove(it) }
        headers.put(McpDeviceId.HEADER, key)
        return true
    }

    private fun readJson(file: File): Snapshot? {
        return runCatching {
            if (!file.isFile || file.length() <= 0L || file.length() > MAX_FILE_BYTES) return null
            val text = file.readText()
            Snapshot(JSONObject(text), text)
        }.onFailure { Log.w(TAG, "Skipping ${file.name}: ${it.message}") }.getOrNull()
    }

    private fun writeJson(file: File, value: JSONObject, original: String) {
        runCatching {
            // Another writer (the bridge, a settings page) changed the file since it was read: keep its newer data.
            if (!file.isFile || file.readText() != original) return
            val text = value.toString(2)
            val tmp = File(file.parentFile, ".${file.name}.heal.tmp")
            tmp.writeText(text)
            tmp.setReadable(false, false)
            tmp.setReadable(true, true)
            tmp.setWritable(true, true)
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) {
                    tmp.delete()
                    file.writeText(text)
                }
            }
        }.onFailure { Log.w(TAG, "Could not update ${file.name}: ${it.message}") }
    }
}
