// SPDX-License-Identifier: AGPL-3.0-or-later
// Feature set ported from InxLocker (GPL-3.0-or-later).
// Copyright (C) Chimioo and contributors
// HyperChanger adaptation: InxLocker kept these values in its own libxposed remote
// preference group ("selected_installer_package"); here they live in HyperChanger's shared
// remote preference group under installer_* keys and are owned by this dedicated store,
// following the same shape as the other ported stores. Defaults match InxLocker's.
package btm.m.os4.systemuihook.installer

import android.content.Context
import android.content.SharedPreferences
import btm.m.os4.systemuihook.REMOTE_PREFERENCE_GROUP
import io.github.libxposed.service.XposedService
import org.json.JSONArray
import org.json.JSONObject

internal object InstallerKeys {
    const val SELECTED_INSTALLER_PACKAGE = "installer_selected_package"
    const val FORCED_INSTALLER_COMPONENTS = "installer_forced_components"
    const val INTERCEPT_UNINSTALL = "installer_intercept_uninstall"
    const val FOLLOW_UNINSTALL_WITH_INSTALLER = "installer_follow_uninstall_with_installer"
    const val SELECTED_UNINSTALLER_PACKAGE = "installer_selected_uninstaller_package"
    const val INTERCEPT_SESSION_INSTALL = "installer_intercept_session_install"
    const val FIX_PERMISSIONS = "installer_fix_permissions"
    const val BYPASS_COLOROS_ADB_INTERCEPT = "installer_bypass_coloros_adb_intercept"
    const val ENABLE_DEBUG_LOG = "installer_enable_debug_log"
}

internal data class InstallerSettings(
    val selectedInstallerPackage: String? = null,
    val forcedInstallerComponents: Set<String> = emptySet(),
    val interceptUninstall: Boolean = false,
    val followUninstallWithInstaller: Boolean = true,
    val selectedUninstallerPackage: String? = null,
    val interceptSessionInstall: Boolean = false,
    val fixPermissions: Boolean = false,
    val bypassColorosAdbIntercept: Boolean = false,
    val enableDebugLog: Boolean = true,
) {
    /**
     * True when install/uninstall intents can actually be redirected. Mirrors InxLocker,
     * where the redirect path stays inert until an installer is chosen or one of the two
     * interception switches is enabled.
     */
    val redirectConfigured: Boolean
        get() = selectedInstallerPackage != null || interceptUninstall || interceptSessionInstall
}

internal fun readInstallerSettings(p: SharedPreferences): InstallerSettings = runCatching {
    InstallerSettings(
        selectedInstallerPackage = p.getString(InstallerKeys.SELECTED_INSTALLER_PACKAGE, null)
            ?.takeIf { it.isNotBlank() },
        forcedInstallerComponents = p.getStringSet(InstallerKeys.FORCED_INSTALLER_COMPONENTS, emptySet())
            ?.toSet() ?: emptySet(),
        interceptUninstall = p.getBoolean(InstallerKeys.INTERCEPT_UNINSTALL, false),
        followUninstallWithInstaller = p.getBoolean(InstallerKeys.FOLLOW_UNINSTALL_WITH_INSTALLER, true),
        selectedUninstallerPackage = p.getString(InstallerKeys.SELECTED_UNINSTALLER_PACKAGE, null)
            ?.takeIf { it.isNotBlank() },
        interceptSessionInstall = p.getBoolean(InstallerKeys.INTERCEPT_SESSION_INSTALL, false),
        fixPermissions = p.getBoolean(InstallerKeys.FIX_PERMISSIONS, false),
        bypassColorosAdbIntercept = p.getBoolean(InstallerKeys.BYPASS_COLOROS_ADB_INTERCEPT, false),
        enableDebugLog = p.getBoolean(InstallerKeys.ENABLE_DEBUG_LOG, true),
    )
}.getOrDefault(InstallerSettings())

/** Owns the ported InxLocker settings without extending HookSettings. */
internal class InstallerSettingsStore(private val local: SharedPreferences) {
    constructor(context: Context) : this(
        context.getSharedPreferences(REMOTE_PREFERENCE_GROUP, Context.MODE_PRIVATE),
    )

    var settings = readInstallerSettings(local)
        private set

    fun syncRemote(service: XposedService) =
        syncPreferences(service.getRemotePreferences(REMOTE_PREFERENCE_GROUP))

    internal fun syncPreferences(remote: SharedPreferences) {
        val editor = local.edit()
        copyMissing(remote, editor)
        editor.apply()
        settings = readInstallerSettings(local)
        write(local)
        write(remote)
    }

    private fun copyMissing(remote: SharedPreferences, editor: SharedPreferences.Editor) {
        fun string(key: String) {
            if (!local.contains(key) && remote.contains(key)) {
                remote.getString(key, null)?.let { editor.putString(key, it) }
            }
        }
        fun bool(key: String, default: Boolean) {
            if (!local.contains(key) && remote.contains(key)) {
                editor.putBoolean(key, remote.getBoolean(key, default))
            }
        }
        string(InstallerKeys.SELECTED_INSTALLER_PACKAGE)
        string(InstallerKeys.SELECTED_UNINSTALLER_PACKAGE)
        if (!local.contains(InstallerKeys.FORCED_INSTALLER_COMPONENTS) &&
            remote.contains(InstallerKeys.FORCED_INSTALLER_COMPONENTS)
        ) {
            remote.getStringSet(InstallerKeys.FORCED_INSTALLER_COMPONENTS, emptySet())
                ?.let { editor.putStringSet(InstallerKeys.FORCED_INSTALLER_COMPONENTS, it) }
        }
        bool(InstallerKeys.INTERCEPT_UNINSTALL, false)
        bool(InstallerKeys.FOLLOW_UNINSTALL_WITH_INSTALLER, true)
        bool(InstallerKeys.INTERCEPT_SESSION_INSTALL, false)
        bool(InstallerKeys.FIX_PERMISSIONS, false)
        bool(InstallerKeys.BYPASS_COLOROS_ADB_INTERCEPT, false)
        bool(InstallerKeys.ENABLE_DEBUG_LOG, true)
    }

    fun update(service: XposedService?, transform: (InstallerSettings) -> InstallerSettings) {
        settings = transform(readInstallerSettings(local))
        write(local)
        service?.getRemotePreferences(REMOTE_PREFERENCE_GROUP)?.let(::write)
    }

    private fun write(p: SharedPreferences) {
        val editor = p.edit()
        val value = settings
        if (value.selectedInstallerPackage != null) {
            editor.putString(InstallerKeys.SELECTED_INSTALLER_PACKAGE, value.selectedInstallerPackage)
        } else {
            editor.remove(InstallerKeys.SELECTED_INSTALLER_PACKAGE)
        }
        editor.putStringSet(InstallerKeys.FORCED_INSTALLER_COMPONENTS, value.forcedInstallerComponents)
        editor.putBoolean(InstallerKeys.INTERCEPT_UNINSTALL, value.interceptUninstall)
        editor.putBoolean(InstallerKeys.FOLLOW_UNINSTALL_WITH_INSTALLER, value.followUninstallWithInstaller)
        if (value.selectedUninstallerPackage != null) {
            editor.putString(InstallerKeys.SELECTED_UNINSTALLER_PACKAGE, value.selectedUninstallerPackage)
        } else {
            editor.remove(InstallerKeys.SELECTED_UNINSTALLER_PACKAGE)
        }
        editor.putBoolean(InstallerKeys.INTERCEPT_SESSION_INSTALL, value.interceptSessionInstall)
        editor.putBoolean(InstallerKeys.FIX_PERMISSIONS, value.fixPermissions)
        editor.putBoolean(InstallerKeys.BYPASS_COLOROS_ADB_INTERCEPT, value.bypassColorosAdbIntercept)
        editor.putBoolean(InstallerKeys.ENABLE_DEBUG_LOG, value.enableDebugLog)
        editor.apply()
    }
}

internal fun completeInstallerPreset(values: JSONObject) {
    fun putIfMissing(key: String, type: String, value: Any) {
        if (!values.has(key)) {
            values.put(key, JSONObject().put("type", type).put("value", value))
        }
    }
    putIfMissing(InstallerKeys.SELECTED_INSTALLER_PACKAGE, "string", "")
    putIfMissing(InstallerKeys.FORCED_INSTALLER_COMPONENTS, "string_set", JSONArray())
    putIfMissing(InstallerKeys.INTERCEPT_UNINSTALL, "boolean", false)
    putIfMissing(InstallerKeys.FOLLOW_UNINSTALL_WITH_INSTALLER, "boolean", true)
    putIfMissing(InstallerKeys.SELECTED_UNINSTALLER_PACKAGE, "string", "")
    putIfMissing(InstallerKeys.INTERCEPT_SESSION_INSTALL, "boolean", false)
    putIfMissing(InstallerKeys.FIX_PERMISSIONS, "boolean", false)
    putIfMissing(InstallerKeys.BYPASS_COLOROS_ADB_INTERCEPT, "boolean", false)
    putIfMissing(InstallerKeys.ENABLE_DEBUG_LOG, "boolean", true)
}
