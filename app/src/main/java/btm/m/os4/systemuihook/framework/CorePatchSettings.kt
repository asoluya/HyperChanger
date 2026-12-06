// SPDX-License-Identifier: AGPL-3.0-or-later
// Feature set ported from HyperCeiler's "Package manager service" (CorePatch) page
// (AGPL-3.0-or-later). Copyright (C) 2023-2026 HyperCeiler Contributions
package btm.m.os4.systemuihook.framework

import android.content.Context
import android.content.SharedPreferences
import btm.m.os4.systemuihook.REMOTE_PREFERENCE_GROUP
import io.github.libxposed.service.XposedService
import org.json.JSONObject

/**
 * The package-manager service switches ported from HyperCeiler. Titles and summaries keep the
 * HyperCeiler wording; the page renders them through tr(...).
 *
 * Every switch defaults to off and the stored value is the single source of truth. HyperCeiler
 * reads several of these keys with an internal default of true once its master switch is on;
 * that implicit-on behavior is not carried over, so each crack has to be enabled explicitly.
 */
internal enum class CorePatchFeature(val key: String, val title: String, val summary: String?) {
    ENABLE(
        "core_patch_enable",
        "启用",
        "重启以应用更改",
    ),
    DOWNGRADE(
        "core_patch_downgrade",
        "允许降级安装应用",
        "允许应用在安装新版本的情况下直接覆盖安装旧版本",
    ),
    AUTH_CREAK(
        "core_patch_auth_creak",
        "禁用软件包管理器签名验证",
        "关闭安装应用时的签名验证，可以安装被篡改的应用",
    ),
    DISABLE_INTEGRITY(
        "core_patch_disable_integrity",
        "禁用系统完整性校验",
        "禁止自动恢复被篡改的内容，开启 \"禁用软件包管理器签名验证\" 功能时将默认启用",
    ),
    SHARED_USER(
        "core_patch_shared_user",
        "绕过共享用户签名验证",
        "允许安装与其共享用户签名不同的应用，此功能极度危险，仅在绝对需要时启用",
    ),
    DIGEST_CREAK(
        "core_patch_digest_creak",
        "禁用 APK 签名验证",
        "允许直接覆盖安装同包名不同签名的应用",
    ),
    EXACT_SIGNATURE_CHECK(
        "core_patch_exact_signature_check",
        "禁用分包签名匹配",
        "禁用分包内多个 APK 间的签名匹配，允许每个 APK 拆分具有不同签名时进行安装，仅在需要时启用",
    ),
    USE_PRE_SIGNATURE(
        "core_patch_use_pre_signature",
        "安装时始终使用已安装应用的签名",
        "此功能极度危险，仅在绝对需要时启用",
    ),
    DISABLE_LOW_API_CHECK(
        "core_patch_disable_low_api_check",
        "禁用低 API 校验",
        "允许安装 TargetSDK 低于 23 的应用",
    ),
    DISABLE_PERSISTENT(
        "core_patch_disable_persistent",
        "禁用持久性检查",
        "允许安装声明为持久性的应用",
    ),
    DISABLE_VERIFICATION_AGENT(
        "core_patch_disable_verification_agent",
        "禁用安装包验证代理",
        "如 Play 商店的保护机制",
    ),
    BYPASS_ISOLATION_VIOLATION(
        "core_patch_bypass_isolation_violation",
        "禁用隔离应用检查",
        "允许第三方应用安装系统应用",
    ),
    ALLOW_UPDATE_SYSTEM_APP(
        "core_patch_allow_update_system_app",
        "允许安装系统应用",
        "允许在被禁用更新系统应用时安装系统应用",
    ),
    UNLOSS_FINGERPRINT(
        "core_patch_unloss_fingerprint",
        "禁用重置指纹",
        "也许能解决开启包管理服务部分功能后，重启设备导致指纹被重置的问题，仅供遇到此问题的设备使用",
    ),
}

/** Tip shown on top of the page, kept from HyperCeiler's core patch page. */
internal const val CORE_PATCH_TIP =
    "此列表下的功能需要在您了解此类功能后再选择性启用，部分选项存在一定危险性，请知悉\n" +
        "常规选项的功能除总开关外均即时生效，扩展功能无论开关都需要重启才能生效"

internal data class CorePatchSettings(
    val enabled: Set<CorePatchFeature> = emptySet(),
) {
    operator fun contains(feature: CorePatchFeature) = feature in enabled
    fun with(feature: CorePatchFeature, value: Boolean) = copy(
        enabled = if (value) enabled + feature else enabled - feature,
    )

    // Effective states, following HyperCeiler's gating: the regular cracks only run while the
    // master switch is on; the extended entries are installed independently of it.
    val masterEnabled: Boolean get() = CorePatchFeature.ENABLE in enabled
    val downgrade: Boolean get() = masterEnabled && CorePatchFeature.DOWNGRADE in enabled
    val authCreak: Boolean get() = masterEnabled && CorePatchFeature.AUTH_CREAK in enabled
    val digestCreak: Boolean get() = masterEnabled && CorePatchFeature.DIGEST_CREAK in enabled
    val exactSignatureCheck: Boolean
        get() = masterEnabled && CorePatchFeature.EXACT_SIGNATURE_CHECK in enabled
    val signCheckBypass: Boolean
        get() = masterEnabled &&
            (CorePatchFeature.AUTH_CREAK in enabled || CorePatchFeature.DISABLE_INTEGRITY in enabled)
    val usePreSignature: Boolean
        get() = digestCreak && CorePatchFeature.USE_PRE_SIGNATURE in enabled
    val sharedUser: Boolean
        get() = digestCreak && CorePatchFeature.SHARED_USER in enabled
    val verificationAgent: Boolean
        get() = masterEnabled && CorePatchFeature.DISABLE_VERIFICATION_AGENT in enabled
    val lowApiCheck: Boolean get() = CorePatchFeature.DISABLE_LOW_API_CHECK in enabled
    val persistent: Boolean get() = CorePatchFeature.DISABLE_PERSISTENT in enabled
    val isolationViolation: Boolean get() = CorePatchFeature.BYPASS_ISOLATION_VIOLATION in enabled
    val updateSystemApp: Boolean get() = CorePatchFeature.ALLOW_UPDATE_SYSTEM_APP in enabled
    val unlossFingerprint: Boolean get() = CorePatchFeature.UNLOSS_FINGERPRINT in enabled
}

internal fun readCorePatchSettings(p: SharedPreferences) = CorePatchSettings(
    CorePatchFeature.entries.filterTo(mutableSetOf()) { p.getBoolean(it.key, false) },
)

/** Owns the ported package-manager service switches without extending HookSettings. */
internal class CorePatchSettingsStore(private val local: SharedPreferences) {
    constructor(context: Context) : this(
        context.getSharedPreferences(REMOTE_PREFERENCE_GROUP, Context.MODE_PRIVATE),
    )

    var settings = readCorePatchSettings(local)
        private set

    fun syncRemote(service: XposedService) =
        syncPreferences(service.getRemotePreferences(REMOTE_PREFERENCE_GROUP))

    internal fun syncPreferences(remote: SharedPreferences) {
        val editor = local.edit()
        CorePatchFeature.entries.filterNot { local.contains(it.key) }.forEach {
            editor.putBoolean(it.key, remote.getBoolean(it.key, false))
        }
        editor.apply()
        settings = readCorePatchSettings(local)
        write(local)
        write(remote)
    }

    fun update(service: XposedService?, feature: CorePatchFeature, value: Boolean) {
        settings = readCorePatchSettings(local).with(feature, value)
        write(local)
        service?.getRemotePreferences(REMOTE_PREFERENCE_GROUP)?.let(::write)
    }

    private fun write(p: SharedPreferences) {
        val editor = p.edit()
        CorePatchFeature.entries.forEach { editor.putBoolean(it.key, it in settings) }
        editor.apply()
    }
}

internal fun completeCorePatchPreset(values: JSONObject) {
    CorePatchFeature.entries.filterNot { values.has(it.key) }.forEach {
        values.put(it.key, JSONObject().put("type", "boolean").put("value", false))
    }
}
