// SPDX-License-Identifier: AGPL-3.0-or-later
// Feature set ported from HyperCeiler's Wallet page (AGPL-3.0-or-later).
// Copyright (C) 2023-2026 HyperCeiler Contributions
package btm.m.os4.systemuihook.wallet

import android.content.Context
import android.content.SharedPreferences
import btm.m.os4.systemuihook.REMOTE_PREFERENCE_GROUP
import io.github.libxposed.service.XposedService
import org.json.JSONObject

/**
 * The Wallet switches ported from HyperCeiler. Titles and summaries keep the HyperCeiler
 * wording; the page renders them through tr(...).
 */
internal enum class WalletFeature(val key: String, val title: String, val summary: String?) {
    DISABLE_SPLASH_AD(
        "wallet_disable_splash_ad",
        "移除开屏广告",
        "跳过启动页，拦截广告请求",
    ),
}

internal data class WalletSettings(
    val enabled: Set<WalletFeature> = emptySet(),
) {
    operator fun contains(feature: WalletFeature) = feature in enabled
    fun with(feature: WalletFeature, value: Boolean) = copy(
        enabled = if (value) enabled + feature else enabled - feature,
    )
}

internal fun readWalletSettings(p: SharedPreferences) = WalletSettings(
    WalletFeature.entries.filterTo(mutableSetOf()) { p.getBoolean(it.key, false) },
)

/** Owns the ported Wallet switches without extending HookSettings. */
internal class WalletSettingsStore(private val local: SharedPreferences) {
    constructor(context: Context) : this(
        context.getSharedPreferences(REMOTE_PREFERENCE_GROUP, Context.MODE_PRIVATE),
    )

    var settings = readWalletSettings(local)
        private set

    fun syncRemote(service: XposedService) =
        syncPreferences(service.getRemotePreferences(REMOTE_PREFERENCE_GROUP))

    internal fun syncPreferences(remote: SharedPreferences) {
        val editor = local.edit()
        WalletFeature.entries.filterNot { local.contains(it.key) }.forEach {
            editor.putBoolean(it.key, remote.getBoolean(it.key, false))
        }
        editor.apply()
        settings = readWalletSettings(local)
        write(local)
        write(remote)
    }

    fun update(service: XposedService?, feature: WalletFeature, value: Boolean) {
        settings = readWalletSettings(local).with(feature, value)
        write(local)
        service?.getRemotePreferences(REMOTE_PREFERENCE_GROUP)?.let(::write)
    }

    private fun write(p: SharedPreferences) {
        val editor = p.edit()
        WalletFeature.entries.forEach { editor.putBoolean(it.key, it in settings) }
        editor.apply()
    }
}

internal fun completeWalletPreset(values: JSONObject) {
    WalletFeature.entries.filterNot { values.has(it.key) }.forEach {
        values.put(it.key, JSONObject().put("type", "boolean").put("value", false))
    }
}
