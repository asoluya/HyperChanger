// SPDX-License-Identifier: AGPL-3.0-or-later
// Ported from HyperCeiler's MMS hooks (AGPL-3.0-or-later).
// Copyright (C) 2023-2026 HyperCeiler Contributions
// HyperChanger adaptation: target package is com.android.mms. Every feature keeps its own
// installation boundary; a feature whose target cannot be resolved on this system build is
// skipped with a log entry instead of failing the whole package dispatch. DexKit matchers
// are carried over from the originals unchanged; direct-name hooks are unverified on
// HyperOS 4 until a device run confirms them.
//
// One deliberate deviation from HyperCeiler's DisableRiskTip: the original after-hooks
// clear the SmartContact mRiskType field unconditionally (a missing-brace quirk makes the
// trailing setObjectField run for every value). This port clears type "11" only when the
// overseas tip switch is on and type "12" only when the fraud tip switch is on, matching
// what the two settings describe.
package btm.m.os4.systemuihook.mms

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.PersistableBundle
import android.os.SystemClock
import android.util.Log
import btm.m.os4.systemuihook.HookModuleLogger
import io.github.libxposed.api.XposedInterface.ExceptionMode
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.matchers.MethodMatcher
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicBoolean

internal class MmsHooks(private val module: XposedModule) {

    fun install(param: PackageLoadedParam, preferences: SharedPreferences) {
        if (param.packageName != PACKAGE) return
        val settings = readMmsSettings(preferences)
        if (settings.enabled.isEmpty()) return
        if (MmsFeature.DISABLE_AD in settings) {
            runCatching { installDisableAd(param) }
                .onFailure { error ->
                    HookModuleLogger.log(
                        module, Log.ERROR, TAG,
                        "Mms DISABLE_AD installation failed", error,
                    )
                }
        }
        // DisableRiskTip is one installer covering both risk-tip switches, mirroring the
        // original registration gate (fraud || overseas).
        if (MmsFeature.DISABLE_FRAUD_RISK_TIP in settings ||
            MmsFeature.DISABLE_OVERSEAS_RISK_TIP in settings
        ) {
            runCatching { installDisableRiskTip(param, settings) }
                .onFailure { error ->
                    HookModuleLogger.log(
                        module, Log.ERROR, TAG,
                        "Mms DisableRiskTip installation failed", error,
                    )
                }
        }
        if (MmsFeature.IM_OLD_DEVICE in settings) {
            runCatching { installImOldDevice(param) }
                .onFailure { error ->
                    HookModuleLogger.log(
                        module, Log.ERROR, TAG,
                        "Mms IM_OLD_DEVICE installation failed", error,
                    )
                }
        }
        if (MmsFeature.VERIFICATION_CODE_AUTO_COPY in settings) {
            runCatching { installAutoCopyVerificationCode() }
                .onFailure { error ->
                    HookModuleLogger.log(
                        module, Log.ERROR, TAG,
                        "Mms VERIFICATION_CODE_AUTO_COPY installation failed", error,
                    )
                }
        }
    }

    // -- DisableAd (HyperCeiler, direct + DexKit) ----------------------------
    // Original: BottomMenu.allowMenuMode always returns false (kills the bottom shortcut
    // menu) and every setHideButton method found by DexKit has its first argument forced
    // to true (hides the promotion area below the message content).
    private fun installDisableAd(param: PackageLoadedParam) {
        val bottomMenu = runCatching {
            param.defaultClassLoader.loadClass(BOTTOM_MENU_CLASS)
        }.getOrNull()
        val allowMenuMode = bottomMenu?.let {
            findMethodInHierarchy(it, "allowMenuMode", Context::class.java)
        }
        if (allowMenuMode != null) {
            hookConstant(allowMenuMode, "$ID_PREFIX:DisableAd:allowMenuMode", false)
        } else {
            HookModuleLogger.log(
                module, Log.WARN, TAG,
                "DisableAd: BottomMenu.allowMenuMode not found",
            )
        }
        val hideButtonMethods = withBridge(param) { bridge ->
            findMethods(bridge, MethodMatcher.create().name("setHideButton"),
                param.defaultClassLoader)
        }
        var hooked = 0
        hideButtonMethods.forEach { method ->
            if (Modifier.isAbstract(method.modifiers) || method.parameterCount < 1) {
                return@forEach
            }
            module.hook(method)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("$ID_PREFIX:DisableAd:setHideButton")
                .intercept { chain ->
                    val newArgs = Array<Any?>(method.parameterCount) { index -> chain.getArg(index) }
                    newArgs[0] = true
                    chain.proceed(newArgs)
                }
            hooked++
        }
        HookModuleLogger.log(
            module, Log.INFO, TAG,
            "DisableAd installed: $hooked setHideButton hook(s)",
        )
    }

    // -- DisableRiskTip (HyperCeiler, direct + DexKit) -----------------------
    // Original: SmartContact.isRiskyNumber always returns false; isDefraudNumber too when
    // the fraud switch is on. On MMS builds with versionCode >= 170000000 the same pair is
    // hooked on YellowPagePhone. Two DexKit-located "fill contact" methods get an
    // after-hook that clears the contact's mRiskType for the enabled tip kinds.
    private fun installDisableRiskTip(param: PackageLoadedParam, settings: MmsSettings) {
        val smartContact = runCatching {
            param.defaultClassLoader.loadClass(SMART_CONTACT_CLASS)
        }.getOrNull()
        if (smartContact != null) {
            findNoArgMethodsInHierarchy(smartContact, "isRiskyNumber").forEach { method ->
                hookConstant(method, "$ID_PREFIX:DisableRiskTip:SmartContact.isRiskyNumber", false)
            }
            if (MmsFeature.DISABLE_FRAUD_RISK_TIP in settings) {
                findNoArgMethodsInHierarchy(smartContact, "isDefraudNumber").forEach { method ->
                    hookConstant(
                        method,
                        "$ID_PREFIX:DisableRiskTip:SmartContact.isDefraudNumber",
                        false,
                    )
                }
            }
        } else {
            HookModuleLogger.log(
                module, Log.WARN, TAG,
                "DisableRiskTip: $SMART_CONTACT_CLASS not found",
            )
        }

        installYellowPageRiskHooksDeferred(param, settings)

        val fillSmart = withBridge(param) { bridge ->
            findMethods(
                bridge,
                MethodMatcher.create()
                    .usingStrings("fillSmartContactByB2c: old smart contact is not null"),
                param.defaultClassLoader,
            ).singleOrNull()
        }
        val fillYellowPage = withBridge(param) { bridge ->
            findMethods(
                bridge,
                MethodMatcher.create()
                    .declaredClass(YELLOW_PAGE_CONTACT_FETCHER_CLASS)
                    .name("fillYellowPageContact")
                    .paramTypes(SMART_CONTACT_CLASS, YELLOW_PAGE_PHONE_CLASS)
                    .returnType(Void.TYPE),
                param.defaultClassLoader,
            ).singleOrNull()
        }
        listOf(fillSmart, fillYellowPage).forEachIndexed { index, method ->
            if (method == null) {
                HookModuleLogger.log(
                    module, Log.WARN, TAG,
                    "DisableRiskTip: DexKit fill method ${index + 1} not found, skipped",
                )
                return@forEachIndexed
            }
            module.hook(method)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("$ID_PREFIX:DisableRiskTip:fill:${index + 1}")
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching { clearRiskType(chain.getArg(0), settings) }
                        .onFailure { error ->
                            HookModuleLogger.log(
                                module, Log.WARN, TAG,
                                "DisableRiskTip: clear mRiskType failed", error,
                            )
                        }
                    result
                }
        }
        HookModuleLogger.log(module, Log.INFO, TAG, "DisableRiskTip installed")
    }

    private fun clearRiskType(target: Any?, settings: MmsSettings) {
        if (target == null) return
        val field = findFieldInHierarchy(target.javaClass, "mRiskType") ?: return
        field.isAccessible = true
        when (field.get(target) as? String) {
            "11" -> if (MmsFeature.DISABLE_OVERSEAS_RISK_TIP in settings) field.set(target, "")
            "12" -> if (MmsFeature.DISABLE_FRAUD_RISK_TIP in settings) field.set(target, "")
        }
    }

    /**
     * The YellowPagePhone pair is version-gated in the original (versionCode >=
     * 170000000), but the version is not readable at package-load time, so the check is
     * deferred to Application.attach, mirroring the original's failure behavior: when the
     * version cannot be determined the hooks are skipped.
     */
    private fun installYellowPageRiskHooksDeferred(param: PackageLoadedParam, settings: MmsSettings) {
        val applicationClass = Class.forName("android.app.Application")
        val attach = applicationClass.getDeclaredMethod("attach", Context::class.java)
        module.hook(attach)
            .setExceptionMode(ExceptionMode.PROTECTIVE)
            .setId("$ID_PREFIX:DisableRiskTip:attach")
            .intercept { chain ->
                val result = chain.proceed()
                if (yellowPageGateHandled.compareAndSet(false, true)) {
                    runCatching {
                        val context = chain.getArg(0) as? Context
                        val version = context?.let {
                            @Suppress("DEPRECATION")
                            it.packageManager.getPackageInfo(it.packageName, 0).longVersionCode
                        } ?: -1L
                        if (version >= YELLOW_PAGE_MIN_VERSION_CODE) {
                            installYellowPageRiskHooks(param, settings)
                        } else {
                            HookModuleLogger.log(
                                module, Log.INFO, TAG,
                                "DisableRiskTip: YellowPagePhone hooks skipped (versionCode=$version)",
                            )
                        }
                    }.onFailure { error ->
                        HookModuleLogger.log(
                            module, Log.WARN, TAG,
                            "DisableRiskTip: YellowPagePhone gate failed", error,
                        )
                    }
                }
                result
            }
    }

    private fun installYellowPageRiskHooks(param: PackageLoadedParam, settings: MmsSettings) {
        val yellowPagePhone = runCatching {
            param.defaultClassLoader.loadClass(YELLOW_PAGE_PHONE_CLASS)
        }.getOrNull()
        if (yellowPagePhone == null) {
            HookModuleLogger.log(
                module, Log.WARN, TAG,
                "DisableRiskTip: $YELLOW_PAGE_PHONE_CLASS not found",
            )
            return
        }
        findNoArgMethodsInHierarchy(yellowPagePhone, "isRiskyNumber").forEach { method ->
            hookConstant(method, "$ID_PREFIX:DisableRiskTip:YellowPagePhone.isRiskyNumber", false)
        }
        if (MmsFeature.DISABLE_FRAUD_RISK_TIP in settings) {
            findNoArgMethodsInHierarchy(yellowPagePhone, "isDefraudNumber").forEach { method ->
                hookConstant(
                    method,
                    "$ID_PREFIX:DisableRiskTip:YellowPagePhone.isDefraudNumber",
                    false,
                )
            }
        }
        HookModuleLogger.log(module, Log.INFO, TAG, "DisableRiskTip: YellowPagePhone hooks installed")
    }

    // -- ImOldDevice (HyperCeiler, DexKit) -----------------------------------
    // Original: the single method using the "isOld" string is forced to return false, so
    // the messaging app no longer treats the device as newly recognized.
    private fun installImOldDevice(param: PackageLoadedParam) {
        val method = withBridge(param) { bridge ->
            findMethods(
                bridge,
                MethodMatcher.create().usingStrings("isOld"),
                param.defaultClassLoader,
            ).singleOrNull()
        }
        if (method == null) {
            HookModuleLogger.log(
                module, Log.WARN, TAG,
                "ImOldDevice: DexKit method not found, skipped",
            )
            return
        }
        hookConstant(method, "$ID_PREFIX:ImOldDevice", false)
        HookModuleLogger.log(module, Log.INFO, TAG, "ImOldDevice installed")
    }

    // -- AutoCopyVerificationCode (HyperCeiler, direct) ----------------------
    // Original: PendingIntent factory calls created by the messaging app are observed;
    // when the wrapped intent carries a verification code (marked as such, or — for
    // getActivity only — shaped like one), the code is copied to the clipboard, at most
    // once per code per minute.
    private fun installAutoCopyVerificationCode() {
        var installed = 0
        installed += hookPendingIntentFactory(
            "getBroadcast", strict = true,
            Context::class.java, Int::class.javaPrimitiveType!!,
            Intent::class.java, Int::class.javaPrimitiveType!!,
        )
        installed += hookPendingIntentFactory(
            "getBroadcast", strict = true,
            Context::class.java, Int::class.javaPrimitiveType!!,
            Intent::class.java, Int::class.javaPrimitiveType!!, Bundle::class.java,
        )
        installed += hookPendingIntentFactory(
            "getService", strict = true,
            Context::class.java, Int::class.javaPrimitiveType!!,
            Intent::class.java, Int::class.javaPrimitiveType!!,
        )
        installed += hookPendingIntentFactory(
            "getService", strict = true,
            Context::class.java, Int::class.javaPrimitiveType!!,
            Intent::class.java, Int::class.javaPrimitiveType!!, Bundle::class.java,
        )
        installed += hookPendingIntentFactory(
            "getActivity", strict = false,
            Context::class.java, Int::class.javaPrimitiveType!!,
            Intent::class.java, Int::class.javaPrimitiveType!!,
        )
        installed += hookPendingIntentFactory(
            "getActivity", strict = false,
            Context::class.java, Int::class.javaPrimitiveType!!,
            Intent::class.java, Int::class.javaPrimitiveType!!, Bundle::class.java,
        )
        HookModuleLogger.log(
            module, Log.INFO, TAG,
            "AutoCopyVerificationCode installed: $installed factory hook(s)",
        )
    }

    private fun hookPendingIntentFactory(
        factory: String,
        strict: Boolean,
        vararg types: Class<*>,
    ): Int {
        val method = PendingIntent::class.java.methods.firstOrNull {
            it.name == factory && it.parameterTypes.contentEquals(arrayOf(*types))
        } ?: return 0
        module.hook(method)
            .setExceptionMode(ExceptionMode.PROTECTIVE)
            .setId("$ID_PREFIX:AutoCopyVerificationCode:$factory/${types.size}")
            .intercept { chain ->
                val result = chain.proceed()
                runCatching {
                    handlePendingIntent(
                        chain.getArg(0) as? Context,
                        chain.getArg(2) as? Intent,
                        strict,
                    )
                }.onFailure { error ->
                    HookModuleLogger.log(
                        module, Log.WARN, TAG,
                        "AutoCopyVerificationCode: handler failed", error,
                    )
                }
                result
            }
        return 1
    }

    private fun handlePendingIntent(context: Context?, intent: Intent?, strict: Boolean) {
        if (context == null || intent == null) return
        val code = intent.verificationCode(strict) ?: return
        if (isRepeatedCopy(code)) return
        context.copyVerificationCodeToClipboard(code)
        HookModuleLogger.log(module, Log.INFO, TAG, "AutoCopyVerificationCode: code copied")
    }

    private fun Intent.verificationCode(strict: Boolean): String? {
        val text = getStringExtra(EXTRA_TEXT)?.trim().orEmpty()
        return when {
            text.isEmpty() -> null
            hasVerificationCodeMark() -> text
            !strict && text.looksLikeVerificationCode() -> text
            else -> null
        }
    }

    private fun Intent.hasVerificationCodeMark(): Boolean {
        val functionType = getStringExtra(EXTRA_FUNCTION_TYPE)
        return getBooleanExtra(EXTRA_IS_VERIFICATION_CODE, false) ||
            functionType == FUNCTION_COPY ||
            component?.className == COPY_RECEIVER
    }

    private fun String.looksLikeVerificationCode(): Boolean {
        val normalized = replace(" ", "").replace("-", "")
        return normalized.length in 4..8 &&
            normalized.any { it.isDigit() } &&
            normalized.all { it.isLetterOrDigit() }
    }

    private fun isRepeatedCopy(code: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (code == lastCopiedCode && now - lastCopiedAt < SAME_CODE_WINDOW_MS) return true
        lastCopiedCode = code
        lastCopiedAt = now
        return false
    }

    @SuppressLint("ServiceCast")
    private fun Context.copyVerificationCodeToClipboard(text: CharSequence) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = ClipData.newPlainText("verification_code", text)
        val extras = PersistableBundle()
        extras.putBoolean("mms_is_ververification_code", true)
        clip.description.extras = extras
        clipboard.setPrimaryClip(clip)
    }

    // -- Shared helpers ------------------------------------------------------

    private fun hookConstant(method: Method, id: String, value: Any?) {
        module.hook(method)
            .setExceptionMode(ExceptionMode.PROTECTIVE)
            .setId(id)
            .intercept { value }
    }

    private fun <T> withBridge(param: PackageLoadedParam, block: (DexKitBridge) -> T): T {
        System.loadLibrary("dexkit")
        val bridge = DexKitBridge.create(param.applicationInfo.sourceDir)
        try {
            return block(bridge)
        } finally {
            bridge.close()
        }
    }

    private fun findMethods(
        bridge: DexKitBridge,
        matcher: MethodMatcher,
        loader: ClassLoader,
    ): List<Method> = bridge.findMethod(FindMethod.create().matcher(matcher))
        .map { it.getMethodInstance(loader) }

    private fun findNoArgMethodsInHierarchy(clazz: Class<*>, name: String): List<Method> {
        val found = LinkedHashMap<String, Method>()
        var current: Class<*>? = clazz
        while (current != null) {
            current.declaredMethods
                .filter { it.name == name && it.parameterCount == 0 }
                .forEach { found.putIfAbsent(it.toGenericString(), it) }
            current = current.superclass
        }
        return found.values.toList()
    }

    private fun findMethodInHierarchy(
        clazz: Class<*>,
        name: String,
        vararg params: Class<*>,
    ): Method? {
        var current: Class<*>? = clazz
        while (current != null) {
            current.declaredMethods.firstOrNull {
                it.name == name && it.parameterTypes.contentEquals(arrayOf(*params))
            }?.let { return it }
            current = current.superclass
        }
        return null
    }

    private fun findFieldInHierarchy(clazz: Class<*>, name: String): Field? {
        var current: Class<*>? = clazz
        while (current != null) {
            current.declaredFields.firstOrNull { it.name == name }?.let { return it }
            current = current.superclass
        }
        return null
    }

    private companion object {
        const val PACKAGE = "com.android.mms"
        const val BOTTOM_MENU_CLASS = "com.miui.smsextra.ui.BottomMenu"
        const val SMART_CONTACT_CLASS = "com.miui.smsextra.sdk.SmartContact"
        const val YELLOW_PAGE_PHONE_CLASS =
            "com.miui.smsextra.internal.sdk.xiaomi.YellowPagePhone"
        const val YELLOW_PAGE_CONTACT_FETCHER_CLASS =
            "com.miui.smsextra.internal.sdk.xiaomi.YellowpageContactFetcher"
        const val YELLOW_PAGE_MIN_VERSION_CODE = 170000000L
        const val EXTRA_TEXT = "extra_text"
        const val EXTRA_IS_VERIFICATION_CODE = "is_verification_code"
        const val EXTRA_FUNCTION_TYPE = "function_type"
        const val FUNCTION_COPY = "function_copy"
        const val COPY_RECEIVER = "com.android.mms.transaction.VerificationCodeCopyReceiver"
        const val SAME_CODE_WINDOW_MS = 60_000L
        const val TAG = "HyperChangerMmsHook"
        const val ID_PREFIX = "hyperchanger:com.android.mms"

        val yellowPageGateHandled = AtomicBoolean(false)

        @Volatile
        var lastCopiedCode: String? = null

        @Volatile
        var lastCopiedAt = 0L
    }
}
