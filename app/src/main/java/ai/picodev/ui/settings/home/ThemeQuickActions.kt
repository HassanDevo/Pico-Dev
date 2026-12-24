package ai.picodev.ui.settings.home

import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.widget.Toast
import ai.picodev.data.local.LocalEnvironmentManager
import ai.picodev.data.local.LocalServerManager
import ai.picodev.data.local.chroot.ChrootManager
import ai.picodev.i18n.L
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.system.exitProcess

internal object ThemeQuickActions {

    fun restartApp(context: Context) {
        val app = context.applicationContext
        val launch = app.packageManager.getLaunchIntentForPackage(app.packageName)?.component ?: return
        val restartIntent = Intent.makeRestartActivityTask(launch)
        val pi = PendingIntent.getActivity(
            app, 1001, restartIntent,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerAt = SystemClock.elapsedRealtime() + 2000L
        runCatching { am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME, triggerAt, pi) }
            .onFailure { runCatching { am.set(AlarmManager.ELAPSED_REALTIME, triggerAt, pi) } }
        (context as? Activity)?.finishAffinity()
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(Runnable { exitProcess(0) }, 150)
    }

    fun resetSessions(context: Context, scope: CoroutineScope) {
        val app = context.applicationContext
        scope.launch {
            val msg = withContext(Dispatchers.IO) {
                runCatching { LocalServerManager.stopServerCompletely() }
                runCatching { ChrootManager.stopBridge(app) }
                runCatching { resetRuntimeState(app) }
                runCatching { LocalServerManager.startServer(app, forceRestart = true) }
                runCatching { L.settings.home.sessionsResetDone }.getOrElse { "Agents, SSH & Server sessions freshly reset" }
            }
            Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun exitApp(context: Context, scope: CoroutineScope) {
        val app = context.applicationContext
        scope.launch(Dispatchers.IO) {
            runCatching { LocalServerManager.stopServerCompletely() }
            runCatching { ChrootManager.stopBridge(app) }
            runCatching { terminateRuntimeProcesses(app) }
            runCatching { stopAppServices(app) }
            withContext(Dispatchers.Main) {
                (context as? Activity)?.finishAndRemoveTask() ?: (context as? Activity)?.finishAffinity()
                exitProcess(0)
            }
        }
    }

    private suspend fun resetRuntimeState(context: Context) {
        terminateRuntimeProcesses(context)
        clearEphemeralState(context)
    }

    private suspend fun terminateRuntimeProcesses(context: Context) {
        val script = """
            set +e
            # stop agent/bridge/ssh helper processes; do not touch user projects or Linux rootfs
            for p in agy_ide_bridge agy opencode claude codex dsh-server dsh sshd ssh-agent; do
              pkill -TERM -x "${'$'}p" 2>/dev/null || true
            done
            pkill -TERM -f "agy_ide_bridge" 2>/dev/null || true
            pkill -TERM -f "opencode" 2>/dev/null || true
            pkill -TERM -f "claude-code|@anthropic-ai/claude-code" 2>/dev/null || true
            pkill -TERM -f "openai-codex|@openai/codex" 2>/dev/null || true
            pkill -TERM -f "deepseek-harness|dsh-server" 2>/dev/null || true
            pkill -TERM -f "ssh -|ssh:" 2>/dev/null || true
            sleep 1
            for p in agy_ide_bridge agy opencode claude codex dsh-server dsh sshd ssh-agent; do
              pkill -KILL -x "${'$'}p" 2>/dev/null || true
            done
            pkill -KILL -f "agy_ide_bridge" 2>/dev/null || true
            pkill -KILL -f "opencode" 2>/dev/null || true
            pkill -KILL -f "claude-code|@anthropic-ai/claude-code" 2>/dev/null || true
            pkill -KILL -f "openai-codex|@openai/codex" 2>/dev/null || true
            pkill -KILL -f "deepseek-harness|dsh-server" 2>/dev/null || true
            pkill -KILL -f "ssh -|ssh:" 2>/dev/null || true
            exit 0
        """.trimIndent()
        runCatching { LocalEnvironmentManager.executeCommand(script, context = context, timeoutSeconds = 30) }
    }

    private fun clearEphemeralState(context: Context) {
        val home = runCatching { LocalEnvironmentManager.getHomeDir(context) }.getOrNull() ?: return
        // Temp auth/session/rate-limit caches only. Never delete configs, projects, rootfs, chats, or settings.
        val targets = listOf(
            File(home, ".cache/opencode"),
            File(home, ".cache/claude"),
            File(home, ".cache/codex"),
            File(home, ".cache/dsh"),
            File(home, ".cache/agy"),
            File(home, ".picodev/tmp"),
            File(home, ".picodev_bridge/run"),
            File(home, ".ssh/controlmasters"),
            File(home, ".ssh/sockets"),
        )
        targets.forEach { t -> runCatching { if (t.exists()) t.deleteRecursively() } }
        // remove stale lock/socket files, keep keys/config (top level of these dirs only)
        listOf(File(home, ".ssh"), File(home, ".config"), File(home, ".local/state")).forEach { dir ->
            runCatching {
                val files = dir.listFiles()
                if (files != null) {
                    for (f in files) {
                        if (f.isFile) {
                            val n = f.name.lowercase()
                            if (n.endsWith(".lock") || n.endsWith(".pid") || n.endsWith(".sock")) {
                                runCatching { f.delete() }
                            }
                        }
                    }
                }
            }
        }
        runCatching { context.cacheDir?.deleteRecursively() }
        runCatching { context.codeCacheDir?.deleteRecursively() }
        // rotate local bridge/runtime identifiers where safe
        runCatching {
            val runtime = File(context.filesDir, "bridge-runtime")
            if (runtime.exists()) runtime.deleteRecursively()
        }
    }

    private fun stopAppServices(context: Context) {
        val names = listOf(
            "ai.picodev.service.PicoDevService",
            "ai.picodev.service.FloatingPetService",
            "ai.picodev.service.JarvisService",
            "ai.picodev.service.JarvisWakeService",
            "ai.picodev.data.netcap.NetcapVpnService",
            "ai.picodev.data.ssh.SshKeepAliveService",
        )
        names.forEach { cls ->
            runCatching {
                val intent = Intent().setClassName(context.packageName, cls)
                context.stopService(intent)
            }
        }
    }
}
