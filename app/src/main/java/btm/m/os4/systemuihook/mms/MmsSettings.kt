// SPDX-License-Identifier: AGPL-3.0-or-later
// Feature set ported from HyperCeiler's MMS page (AGPL-3.0-or-later).
// Copyright (C) 2023-2026 HyperCeiler Contributions
package btm.m.os4.systemuihook.mms

import android.content.Context
import android.content.SharedPreferences
import btm.m.os4.systemuihook.REMOTE_PREFERENCE_GROUP
import io.github.libxposed.service.XposedService
import org.json.JSONObject

/**
 * The messaging (MMS) switches ported from HyperCeiler. Titles and summaries keep the
 * HyperCeiler wording; the page renders them through tr(...).
 */
internal enum class MmsFeature(val key: String, val title: String, val summary: String?) {
    DISABLE_AD(
        "mms_disable_ad",
        "禁用推广",
        "移除屏幕下方快捷按钮与短信内容下方推广",
    ),
    DISABLE_FRAUD_RISK_TIP(
        "mms_disable_fraud_risk_tip",
        "禁用诈骗风险提示",
        "禁止展示 \"疑似诈骗 注意风险\" 提示",
    ),
    DISABLE_OVERSEAS_RISK_TIP(
        "mms_disable_overseas_risk_tip",
        "禁用境外短信风险提示",
        "禁止展示 \"境外短信 注意风险\" 提示",
    ),
    IM_OLD_DEVICE(
        "mms_im_old_device",
        "禁止识别为新设备",
        null,
    ),
    VERIFICATION_CODE_AUTO_COPY(
        "mms_verification_code_auto_copy",
        "验证码自动写入剪贴板",
        null,
    ),
}

internal data class MmsSettings(
    val enabled: Set<MmsFeature> = emptySet(),
) {
    operator fun contains(feature: MmsFeature) = feature in enabled
    fun with(feature: MmsFeature, value: Boolean) = copy(
        enabled = if (value) enabled + feature else enabled - feature,
    )
}

internal fun readMmsSettings(p: SharedPreferences) = MmsSettings(
    MmsFeature.entries.filterTo(mutableSetOf()) { p.getBoolean(it.key, false) },
)

/** Owns the ported MMS switches without extending HookSettings. */
internal class MmsSettingsStore(private val local: SharedPreferences) {
    constructor(context: Context) : this(
        context.getSharedPreferences(REMOTE_PREFERENCE_GROUP, Context.MODE_PRIVATE),
    )

    var settings = readMmsSettings(local)
        private set

    fun syncRemote(service: XposedService) =
        syncPreferences(service.getRemotePreferences(REMOTE_PREFERENCE_GROUP))

    internal fun syncPreferences(remote: SharedPreferences) {
        val editor = local.edit()
        MmsFeature.entries.filterNot { local.contains(it.key) }.forEach {
            editor.putBoolean(it.key, remote.getBoolean(it.key, false))
        }
        editor.apply()
        settings = readMmsSettings(local)
        write(local)
        write(remote)
    }

    fun update(service: XposedService?, feature: MmsFeature, value: Boolean) {
        settings = readMmsSettings(local).with(feature, value)
        write(local)
        service?.getRemotePreferences(REMOTE_PREFERENCE_GROUP)?.let(::write)
    }

    private fun write(p: SharedPreferences) {
        val editor = p.edit()
        MmsFeature.entries.forEach { editor.putBoolean(it.key, it in settings) }
        editor.apply()
    }
}

internal fun completeMmsPreset(values: JSONObject) {
    MmsFeature.entries.filterNot { values.has(it.key) }.forEach {
        values.put(it.key, JSONObject().put("type", "boolean").put("value", false))
    }
}
