package ai.picodev.ui.settings.home

import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.widget.Toast
import ai.picodev.data.local.GuestIdentityReset
import ai.picodev.data.local.LocalEnvironmentManager
import ai.picodev.data.local.LocalServerManager
import ai.picodev.data.local.OpenCodeQuotaReset
import ai.picodev.data.local.chroot.ChrootManager
import ai.picodev.data.remote.RemoteServerManager
import ai.picodev.data.ssh.SshSessionManager
import ai.picodev.i18n.L
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.system.exitProcess

internal object ThemeQuickActions {

    fun restartApp(context: Context) {
        val app = context.applicationContext
        val launch = app.packageManager.getLaunchIntentForPackage(app.packageName) ?: return
        val restartIntent = Intent.makeRestartActivityTask(launch.component ?: return)
        val pi = PendingIntent.getActivity(
            app, 1001, restartIntent,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerAt = SystemClock.elapsedRealtime() + 2000L
        runCatching { am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME, triggerAt, pi) }
            .onFailure { runCatching { am.set(AlarmManager.ELAPSED_REALTIME, triggerAt, pi) } }
        (context as? Activity)?.finishAffinity()
        exitProcess(0)
    }

    fun resetSessions(context: Context, scope: CoroutineScope) {
        val app = context.applicationContext
        scope.launch {
            val msg = withContext(Dispatchers.IO) {
                runCatching { GuestIdentityReset.execute(app) }
                runCatching { L.settings.home.guestIdentityResetDone }
                    .getOrElse { "Fresh guest identity & quotas initialized" }
            }
            Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun exitApp(context: Context, scope: CoroutineScope) {
        val app = context.applicationContext
        scope.launch(Dispatchers.IO) {
            // Red button: stop OpenCode, wipe its auth/state/cache, rotate the proxy and merge the GitHub Models backup.
            runCatching { OpenCodeQuotaReset.run(app) }
            // Clean switch-off: stop the active bridge/SSH/agent runtime, then leave the task.
            runCatching { RemoteServerManager.disconnect() }
            runCatching { SshSessionManager.clearAllSessions() }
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

    private suspend fun terminateRuntimeProcesses(context: Context) {
        val script = """
            set +e
            # stop helper processes only; user projects and Linux rootfs stay untouched
            for pat in '[a]gy( |${'$'})' '[a]gy_ide_bridge' '[a]gy-cli' '[o]pencode' '[c]laude' '[c]odex' '[d]sh( |${'$'})' '[d]sh-server' '[d]eepseek-harness' '[s]shd' '[s]sh -' '[s]sh:' '[s]sh-agent' '[s]sh( |${'$'})'; do
              pkill -TERM -f "${'$'}pat" 2>/dev/null || true
            done
            sleep 1
            for pat in '[a]gy( |${'$'})' '[a]gy_ide_bridge' '[a]gy-cli' '[o]pencode' '[c]laude' '[c]odex' '[d]sh( |${'$'})' '[d]sh-server' '[d]eepseek-harness' '[s]shd' '[s]sh -' '[s]sh:' '[s]sh-agent' '[s]sh( |${'$'})'; do
              pkill -KILL -f "${'$'}pat" 2>/dev/null || true
            done
            exit 0
        """.trimIndent()
        runCatching { LocalEnvironmentManager.executeCommand(script, context = context, timeoutSeconds = 30) }
    }

    private fun stopAppServices(context: Context) {
        val names = listOf(
            "ai.picodev.app.TermuxService",
            "ai.picodev.data.jarvis.JarvisService",
            "ai.picodev.data.netcap.NetcapVpnService",
        )
        names.forEach { cls ->
            runCatching {
                val intent = Intent().setClassName(context.packageName, cls)
                context.stopService(intent)
            }
        }
    }
}
