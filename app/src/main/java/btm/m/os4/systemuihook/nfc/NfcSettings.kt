// SPDX-License-Identifier: AGPL-3.0-or-later
// Feature set ported from HyperCeiler's NFC page (AGPL-3.0-or-later).
// Copyright (C) 2023-2026 HyperCeiler Contributions
package btm.m.os4.systemuihook.nfc

import android.content.Context
import android.content.SharedPreferences
import btm.m.os4.systemuihook.REMOTE_PREFERENCE_GROUP
import io.github.libxposed.service.XposedService
import org.json.JSONObject

/**
 * The NFC switches ported from HyperCeiler. Titles keep the HyperCeiler wording; the page
 * renders them through tr(...).
 */
internal enum class NfcFeature(val key: String, val title: String) {
    DISABLE_SOUND(
        "nfc_disable_sound",
        "禁用 NFC 提示音",
    ),
    ALLOW_INFORMATION_SCREEN(
        "nfc_allow_information_screen",
        "允许息屏时识别",
    ),
}

internal data class NfcSettings(
    val enabled: Set<NfcFeature> = emptySet(),
) {
    operator fun contains(feature: NfcFeature) = feature in enabled
    fun with(feature: NfcFeature, value: Boolean) = copy(
        enabled = if (value) enabled + feature else enabled - feature,
    )
}

internal fun readNfcSettings(p: SharedPreferences) = NfcSettings(
    NfcFeature.entries.filterTo(mutableSetOf()) { p.getBoolean(it.key, false) },
)

/** Owns the ported NFC switches without extending HookSettings. */
internal class NfcSettingsStore(private val local: SharedPreferences) {
    constructor(context: Context) : this(
        context.getSharedPreferences(REMOTE_PREFERENCE_GROUP, Context.MODE_PRIVATE),
    )

    var settings = readNfcSettings(local)
        private set

    fun syncRemote(service: XposedService) =
        syncPreferences(service.getRemotePreferences(REMOTE_PREFERENCE_GROUP))

    internal fun syncPreferences(remote: SharedPreferences) {
        val editor = local.edit()
        NfcFeature.entries.filterNot { local.contains(it.key) }.forEach {
            editor.putBoolean(it.key, remote.getBoolean(it.key, false))
        }
        editor.apply()
        settings = readNfcSettings(local)
        write(local)
        write(remote)
    }

    fun update(service: XposedService?, feature: NfcFeature, value: Boolean) {
        settings = readNfcSettings(local).with(feature, value)
        write(local)
        service?.getRemotePreferences(REMOTE_PREFERENCE_GROUP)?.let(::write)
    }

    private fun write(p: SharedPreferences) {
        val editor = p.edit()
        NfcFeature.entries.forEach { editor.putBoolean(it.key, it in settings) }
        editor.apply()
    }
}

internal fun completeNfcPreset(values: JSONObject) {
    NfcFeature.entries.filterNot { values.has(it.key) }.forEach {
        values.put(it.key, JSONObject().put("type", "boolean").put("value", false))
    }
}
