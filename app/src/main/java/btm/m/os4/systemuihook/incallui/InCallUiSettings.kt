// SPDX-License-Identifier: AGPL-3.0-or-later
// Feature set ported from HyperCeiler's InCallUI page (AGPL-3.0-or-later).
// Copyright (C) 2023-2026 HyperCeiler Contributions
package btm.m.os4.systemuihook.incallui

import android.content.Context
import android.content.SharedPreferences
import btm.m.os4.systemuihook.REMOTE_PREFERENCE_GROUP
import io.github.libxposed.service.XposedService
import org.json.JSONObject

/**
 * The phone (InCallUI) switches ported from HyperCeiler. Titles keep the HyperCeiler
 * wording; the page renders them through tr(...).
 */
internal enum class InCallUiFeature(val key: String, val title: String, val summary: String?) {
    HIDE_CRBT(
        "incallui_hide_crbt",
        "隐藏电话彩铃",
        null,
    ),
    ANSWER_IN_HEAD_UP(
        "incallui_answer_in_head_up",
        "从浮动通知接听电话时不进入全屏",
        null,
    ),
}

internal data class InCallUiSettings(
    val enabled: Set<InCallUiFeature> = emptySet(),
) {
    operator fun contains(feature: InCallUiFeature) = feature in enabled
    fun with(feature: InCallUiFeature, value: Boolean) = copy(
        enabled = if (value) enabled + feature else enabled - feature,
    )
}

internal fun readInCallUiSettings(p: SharedPreferences) = InCallUiSettings(
    InCallUiFeature.entries.filterTo(mutableSetOf()) { p.getBoolean(it.key, false) },
)

/** Owns the ported InCallUI switches without extending HookSettings. */
internal class InCallUiSettingsStore(private val local: SharedPreferences) {
    constructor(context: Context) : this(
        context.getSharedPreferences(REMOTE_PREFERENCE_GROUP, Context.MODE_PRIVATE),
    )

    var settings = readInCallUiSettings(local)
        private set

    fun syncRemote(service: XposedService) =
        syncPreferences(service.getRemotePreferences(REMOTE_PREFERENCE_GROUP))

    internal fun syncPreferences(remote: SharedPreferences) {
        val editor = local.edit()
        InCallUiFeature.entries.filterNot { local.contains(it.key) }.forEach {
            editor.putBoolean(it.key, remote.getBoolean(it.key, false))
        }
        editor.apply()
        settings = readInCallUiSettings(local)
        write(local)
        write(remote)
    }

    fun update(service: XposedService?, feature: InCallUiFeature, value: Boolean) {
        settings = readInCallUiSettings(local).with(feature, value)
        write(local)
        service?.getRemotePreferences(REMOTE_PREFERENCE_GROUP)?.let(::write)
    }

    private fun write(p: SharedPreferences) {
        val editor = p.edit()
        InCallUiFeature.entries.forEach { editor.putBoolean(it.key, it in settings) }
        editor.apply()
    }
}

internal fun completeInCallUiPreset(values: JSONObject) {
    InCallUiFeature.entries.filterNot { values.has(it.key) }.forEach {
        values.put(it.key, JSONObject().put("type", "boolean").put("value", false))
    }
}
