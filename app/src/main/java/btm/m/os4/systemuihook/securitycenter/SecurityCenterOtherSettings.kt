// SPDX-License-Identifier: AGPL-3.0-or-later
// Feature set ported from HyperCeiler's Security Center "other" page (AGPL-3.0-or-later).
// Copyright (C) 2023-2026 HyperCeiler Contributions
package btm.m.os4.systemuihook.securitycenter

import android.content.Context
import android.content.SharedPreferences
import btm.m.os4.systemuihook.REMOTE_PREFERENCE_GROUP
import io.github.libxposed.service.XposedService
import org.json.JSONObject

/**
 * The Security Center switches ported from HyperCeiler. Titles and summaries keep the
 * HyperCeiler wording; the page renders them through tr(...).
 */
internal enum class SecurityCenterOtherFeature(val key: String, val title: String, val summary: String?) {
    DISABLE_SAFEPAY_AUTO_CHECK(
        "securitycenter_other_disable_safepay_auto_check",
        "禁用对应用的自动检查",
        null,
    ),
    SIMPLIFY_HOME(
        "securitycenter_other_simplify_home",
        "精简手机管家首页",
        "移除以下卡片：\n- 功能推荐\n- 大家都在用",
    ),
    APPLOCK_PIN_SCRAMBLE(
        "securitycenter_other_applock_pin_scramble",
        "应用锁乱序 PIN",
        "随机更改应用锁 PIN 键盘顺序",
    ),
    POWER_SAVER(
        "securitycenter_other_power_saver",
        "禁止妙享省电",
        "禁止在通过小米妙享镜像流转屏幕时开启省电模式",
    ),
    PRIVACY_THUMBNAIL_BLUR(
        "securitycenter_other_privacy_thumbnail_blur",
        "禁止自启模糊预览图",
        "开启后将锁定后台模糊预览图相关设置，建议先设置需要关闭预览图的应用再开启此功能",
    ),
    SCORE(
        "securitycenter_other_score",
        "禁用体验优化",
        "锁定 100 分与禁用优化",
    ),
    SKIP_COUNT_DOWN_LIMIT(
        "securitycenter_other_skip_count_down_limit",
        "跳过倒计时限制",
        "跳过大部分官方危险选项的等待确认倒计时时间",
    ),
    SKIP_COUNT_DOWN_LIMIT_DIRECT(
        "securitycenter_other_skip_count_down_limit_direct",
        "直接跳过警告",
        "直接跳过警告页面",
    ),
    INSTALL_INTERCEPT(
        "securitycenter_other_install_intercept",
        "禁用 USB 安装拦截",
        null,
    ),
    ADB_INSTALL_VERIFY(
        "securitycenter_other_adb_install_verify",
        "绕过开启 USB 安装时的网络校验",
        null,
    ),
    DISABLE_AUTO_TURN_ACCESSIBILITY_OFF(
        "securitycenter_other_disable_auto_turn_accessibility_off",
        "禁止自动静默关闭无障碍权限",
        null,
    ),
    REMOVE_LOW_BATTERY_REMINDER(
        "securitycenter_other_remove_low_battery_reminder",
        "隐藏低电量警告",
        "当电量低于 20% 时，不再弹出打开省电模式的警告对话框",
    ),
    REMOVE_OPEN_APP_CONFIRMATION_POPUP(
        "securitycenter_other_remove_open_app_confirmation_popup",
        "移除链式启动弹窗",
        "移除「XXX 想要打开 XXX」的弹窗",
    ),
    DISABLE_MALICIOUS_APP_NOTIFICATION(
        "securitycenter_other_disable_send_malicious_app_notification",
        "禁止发送 “发现恶意应用” 通知",
        null,
    ),
    UNLOCK_CAR_SICKNESS(
        "securitycenter_other_unlock_car_sickness",
        "解锁晕车缓解",
        "需要 “弹幕通知” 支持",
    ),
    BYPASS_SIMLOCK_MIACCOUNT_AUTH(
        "securitycenter_other_bypass_simlock_miaccount_auth",
        "SIM 卡安全保护跳过登录验证",
        "开启 SIM 卡安全保护功能时无需登录小米账号",
    ),
    REMOVE_SIMLOCK_SUCCESS_DIALOG(
        "securitycenter_other_remove_simlock_success_dialog",
        "移除 SIM 卡安全保护验证成功的弹窗",
        "开机后不再弹窗提示 SIM 卡安全保护验证成功",
    ),
    DISABLE_OFFLINE_INFO_MANAGER(
        "securitycenter_other_disable_offline_info_manager",
        "禁用网络助手离线配置",
        null,
    ),
}

internal data class SecurityCenterOtherSettings(
    val enabled: Set<SecurityCenterOtherFeature> = emptySet(),
) {
    operator fun contains(feature: SecurityCenterOtherFeature) = feature in enabled
    fun with(feature: SecurityCenterOtherFeature, value: Boolean) = copy(
        enabled = if (value) enabled + feature else enabled - feature,
    )
}

internal fun readSecurityCenterOtherSettings(p: SharedPreferences) = SecurityCenterOtherSettings(
    SecurityCenterOtherFeature.entries.filterTo(mutableSetOf()) { p.getBoolean(it.key, false) },
)

/** Owns the ported Security Center switches without extending HookSettings. */
internal class SecurityCenterOtherSettingsStore(private val local: SharedPreferences) {
    constructor(context: Context) : this(
        context.getSharedPreferences(REMOTE_PREFERENCE_GROUP, Context.MODE_PRIVATE),
    )

    var settings = readSecurityCenterOtherSettings(local)
        private set

    fun syncRemote(service: XposedService) =
        syncPreferences(service.getRemotePreferences(REMOTE_PREFERENCE_GROUP))

    internal fun syncPreferences(remote: SharedPreferences) {
        val editor = local.edit()
        SecurityCenterOtherFeature.entries.filterNot { local.contains(it.key) }.forEach {
            editor.putBoolean(it.key, remote.getBoolean(it.key, false))
        }
        editor.apply()
        settings = readSecurityCenterOtherSettings(local)
        write(local)
        write(remote)
    }

    fun update(service: XposedService?, feature: SecurityCenterOtherFeature, value: Boolean) {
        settings = readSecurityCenterOtherSettings(local).with(feature, value)
        write(local)
        service?.getRemotePreferences(REMOTE_PREFERENCE_GROUP)?.let(::write)
    }

    private fun write(p: SharedPreferences) {
        val editor = p.edit()
        SecurityCenterOtherFeature.entries.forEach { editor.putBoolean(it.key, it in settings) }
        editor.apply()
    }
}

internal fun completeSecurityCenterOtherPreset(values: JSONObject) {
    SecurityCenterOtherFeature.entries.filterNot { values.has(it.key) }.forEach {
        values.put(it.key, JSONObject().put("type", "boolean").put("value", false))
    }
}
