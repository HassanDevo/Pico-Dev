package ai.picodev.data.preferences

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log

object TerminalLauncherManager {
    const val STYLE_PICOTERM = "PICOTERM"
    const val STYLE_TERMUX = "TERMUX"

    private const val TAG = "TerminalLauncherMgr"

    fun getPicoTermComponent(context: Context): ComponentName =
        ComponentName(context.packageName, "ai.picodev.PicoTermAlias")

    fun getClassicTermComponent(context: Context): ComponentName =
        ComponentName(context.packageName, "ai.picodev.ClassicTermAlias")

    fun getDirectActivityComponent(context: Context): ComponentName =
        ComponentName(context.packageName, "ai.picodev.TerminalActivity")

    /**
     * Inspects the Android PackageManager directly to determine if any standalone terminal launcher alias/activity is enabled.
     */
    fun isLauncherEnabled(context: Context): Boolean {
        return try {
            val pm = context.packageManager
            val picoTermState = pm.getComponentEnabledSetting(getPicoTermComponent(context))
            val classicState = pm.getComponentEnabledSetting(getClassicTermComponent(context))

            // both aliases are disabled in the manifest, so only an explicit "enabled" from Settings shows an icon
            // (TerminalActivity itself has no launcher entry, so it never adds one)
            val isPicoTermActive = picoTermState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            val isClassicActive = classicState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

            isPicoTermActive || isClassicActive
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Inspects the Android PackageManager directly to determine which style alias is active.
     * When neither alias is enabled, returns [fallbackStyle] so a saved preference is not lost.
     */
    fun getLauncherStyle(context: Context, fallbackStyle: String = STYLE_PICOTERM): String {
        return try {
            val pm = context.packageManager
            val classicState = pm.getComponentEnabledSetting(getClassicTermComponent(context))
            val picoTermState = pm.getComponentEnabledSetting(getPicoTermComponent(context))
            when {
                classicState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> STYLE_TERMUX
                picoTermState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> STYLE_PICOTERM
                else -> fallbackStyle
            }
        } catch (_: Exception) {
            fallbackStyle
        }
    }

    /**
     * Applies the launcher alias state based on user preference.
     *
     * @param context Application context
     * @param enabled Whether the standalone terminal icon should appear in launcher / app drawer
     * @param style Either [STYLE_PICOTERM] or [STYLE_TERMUX]
     */
    fun applyLauncherSetting(context: Context, enabled: Boolean, style: String) {
        val pm = context.packageManager
        val picoTerm = getPicoTermComponent(context)
        val classic = getClassicTermComponent(context)

        try {
            if (!enabled) {
                // Disable both aliases
                setComponentSafe(pm, picoTerm, PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
                setComponentSafe(pm, classic, PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
                Log.d(TAG, "Standalone Terminal Launcher icon disabled")
            } else {
                if (style == STYLE_TERMUX) {
                    setComponentSafe(pm, picoTerm, PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
                    setComponentSafe(pm, classic, PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
                    Log.d(TAG, "Enabled Termux Classic launcher alias (Termux)")
                } else {
                    setComponentSafe(pm, classic, PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
                    setComponentSafe(pm, picoTerm, PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
                    Log.d(TAG, "Enabled Pico Dev Terminal launcher alias (Pico Dev Terminal)")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error updating launcher component settings: ${e.message}", e)
        }
    }

    /**
     * Older versions turned TerminalActivity itself off whenever the icon setting changed. The icons still worked (an
     * alias opens even when its target is off), but the home-screen "Terminal window" shortcut opens TerminalActivity
     * directly and silently did nothing. Turn it back on (manifest default) if it is still off.
     */
    fun restoreTerminalActivity(context: Context) {
        try {
            val pm = context.packageManager
            val direct = getDirectActivityComponent(context)
            if (pm.getComponentEnabledSetting(direct) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                setComponentSafe(pm, direct, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            }
        } catch (_: Exception) {
        }
    }

    private fun setComponentSafe(pm: PackageManager, component: ComponentName, state: Int) {
        try {
            pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
        } catch (e: Exception) {
            Log.w(TAG, "Component ${component.shortClassName} update warning: ${e.message}")
        }
    }
}
