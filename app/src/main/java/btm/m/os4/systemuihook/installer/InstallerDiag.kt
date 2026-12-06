// SPDX-License-Identifier: AGPL-3.0-or-later
// Diagnostics for the ported InxLocker installer hooks. Every line goes through
// HookModuleLogger at DEBUG under one tag, so the module's existing global switches
// own visibility: nothing is emitted unless logging is enabled (KEY_LOG_ENABLED) and
// the detailed-log switch (KEY_LOG_DETAIL, default off) is on. Grep for
// "HCInstallerDiag" in the LSPosed log.
package btm.m.os4.systemuihook.installer

import android.content.Intent
import android.content.SharedPreferences
import android.util.Log
import btm.m.os4.systemuihook.HookModuleLogger
import btm.m.os4.systemuihook.KEY_LOG_DETAIL
import io.github.libxposed.api.XposedModule

internal object InstallerDiag {
    const val TAG = "HCInstallerDiag"

    fun enabled(prefs: SharedPreferences): Boolean =
        runCatching { prefs.getBoolean(KEY_LOG_DETAIL, false) }.getOrDefault(false)

    fun log(module: XposedModule, prefs: SharedPreferences, message: () -> String) {
        if (!enabled(prefs)) return
        runCatching { HookModuleLogger.log(module, Log.DEBUG, TAG, message()) }
    }

    /** A (String) -> Unit logger for InstallerRedirector, silent unless diagnostics are on. */
    fun logger(module: XposedModule, prefs: SharedPreferences, source: String): (String) -> Unit {
        if (!enabled(prefs)) return {}
        return { message ->
            runCatching {
                HookModuleLogger.log(module, Log.DEBUG, TAG, "[$source] $message")
            }
        }
    }

    fun settingsSummary(settings: InstallerSettings): String =
        "selected=${settings.selectedInstallerPackage ?: "<null>"}" +
            " forced=${settings.forcedInstallerComponents}" +
            " interceptUninstall=${settings.interceptUninstall}" +
            " followUninstall=${settings.followUninstallWithInstaller}" +
            " uninstaller=${settings.selectedUninstallerPackage ?: "<null>"}" +
            " interceptSession=${settings.interceptSessionInstall}" +
            " fixPermissions=${settings.fixPermissions}" +
            " configured=${settings.redirectConfigured}"

    fun intentSummary(intent: Intent): String =
        "action=${intent.action} component=${intent.component}" +
            " package=${intent.`package`} type=${intent.type} data=${intent.data}"

    /** Only the six install-family actions are worth a verdict line. */
    fun isInstallRelevant(intent: Intent): Boolean =
        InstallerIntentAnalyzer.isAllowedAction(intent.action)
}
