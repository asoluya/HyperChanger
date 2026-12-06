// SPDX-License-Identifier: AGPL-3.0-or-later
// Ported from HyperCeiler's Security Center "other" hooks (AGPL-3.0-or-later).
// Copyright (C) 2023-2026 HyperCeiler Contributions
// HyperChanger adaptation: target package is com.miui.securitycenter. Every feature keeps its
// own installation boundary; a feature whose target cannot be resolved on this system build is
// skipped with a log entry instead of failing the whole package dispatch. HyperCeiler targets
// HyperOS 3 class/method shapes, so direct-name hooks are unverified on HyperOS 4 until a
// device run confirms them; DexKit matchers are carried over from the originals unchanged.
package btm.m.os4.systemuihook.securitycenter

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.AsyncTask
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import btm.m.os4.systemuihook.HookModuleLogger
import io.github.libxposed.api.XposedInterface.ExceptionMode
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindClass
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.enums.OpCodeMatchType
import org.luckypray.dexkit.query.enums.StringMatchType
import org.luckypray.dexkit.query.matchers.ClassMatcher
import org.luckypray.dexkit.query.matchers.FieldMatcher
import org.luckypray.dexkit.query.matchers.MethodMatcher
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Locale
import java.util.concurrent.Executor

internal class SecurityCenterOtherHooks(private val module: XposedModule) {

    fun install(param: PackageLoadedParam, preferences: SharedPreferences) {
        if (param.packageName != PACKAGE) return
        val settings = readSecurityCenterOtherSettings(preferences)
        if (settings.enabled.isEmpty()) return
        SecurityCenterOtherFeature.entries.forEach { feature ->
            if (feature !in settings) return@forEach
            runCatching { installFeature(feature, param, settings) }
                .onFailure { error ->
                    HookModuleLogger.log(
                        module, Log.ERROR, TAG,
                        "SecurityCenterOther ${feature.name} installation failed", error,
                    )
                }
        }
    }

    private fun installFeature(
        feature: SecurityCenterOtherFeature,
        param: PackageLoadedParam,
        settings: SecurityCenterOtherSettings,
    ) {
        when (feature) {
            SecurityCenterOtherFeature.DISABLE_SAFEPAY_AUTO_CHECK -> installDisableSafepayAutoCheck(param)
            SecurityCenterOtherFeature.SIMPLIFY_HOME -> installSimplifyHome(param)
            SecurityCenterOtherFeature.APPLOCK_PIN_SCRAMBLE -> installAppLockPinScramble(param)
            SecurityCenterOtherFeature.POWER_SAVER -> installPowerSaver(param)
            SecurityCenterOtherFeature.PRIVACY_THUMBNAIL_BLUR -> installPrivacyThumbnailBlur(param)
            SecurityCenterOtherFeature.SCORE -> installLockOneHundredPoints(param)
            SecurityCenterOtherFeature.SKIP_COUNT_DOWN_LIMIT -> installSkipCountDownLimit(param, settings)
            // The direct variant is a modifier of SKIP_COUNT_DOWN_LIMIT, read at install time.
            SecurityCenterOtherFeature.SKIP_COUNT_DOWN_LIMIT_DIRECT -> Unit
            SecurityCenterOtherFeature.INSTALL_INTERCEPT -> installInstallIntercept(param)
            SecurityCenterOtherFeature.ADB_INSTALL_VERIFY -> installBypassAdbInstallVerify(param)
            SecurityCenterOtherFeature.DISABLE_AUTO_TURN_ACCESSIBILITY_OFF -> installDisableAutoTurnAccessibilityOff(param)
            SecurityCenterOtherFeature.REMOVE_LOW_BATTERY_REMINDER -> installNoLowBatteryWarning()
            SecurityCenterOtherFeature.REMOVE_OPEN_APP_CONFIRMATION_POPUP -> installRemoveOpenAppConfirmationPopup()
            SecurityCenterOtherFeature.DISABLE_MALICIOUS_APP_NOTIFICATION -> installFuckRiskPkg(param)
            SecurityCenterOtherFeature.UNLOCK_CAR_SICKNESS -> installUnlockCarSicknessRelief(param)
            SecurityCenterOtherFeature.BYPASS_SIMLOCK_MIACCOUNT_AUTH -> installBypassSimLockMiAccountAuth(param)
            SecurityCenterOtherFeature.REMOVE_SIMLOCK_SUCCESS_DIALOG -> installRemoveSimLockSuccessDialog(param)
            SecurityCenterOtherFeature.DISABLE_OFFLINE_INFO_MANAGER -> installDisableOfflineInfoManager(param)
        }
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

    // -- DisableSafepayAutoScan (HyperCeiler, DexKit) ------------------------

    private fun installDisableSafepayAutoCheck(param: PackageLoadedParam) {
        val method = withBridge(param) { bridge ->
            findMethods(
                bridge,
                MethodMatcher.create()
                    .usingStrings("key_safepay_auto_scan_state")
                    .paramCount(0),
                param.defaultClassLoader,
            ).firstOrNull()
        } ?: return
        hookConstant(method, "$ID_PREFIX:DisableSafepayAutoScan", false)
    }

    // -- SimplifyMainFragment (HyperCeiler, direct class name) ---------------

    private fun installSimplifyHome(param: PackageLoadedParam) {
        val clazz = param.defaultClassLoader.loadClass("com.miui.common.card.CardViewRvAdapter")
        val method = clazz.declaredMethods.firstOrNull {
            it.name == "addAll" && it.parameterTypes.contentEquals(arrayOf(List::class.java))
        } ?: return
        module.hook(method)
            .setExceptionMode(ExceptionMode.PROTECTIVE)
            .setId("$ID_PREFIX:SimplifyMainFragment:addAll")
            .intercept { chain ->
                val list = chain.getArg(0) as? List<*>
                    ?: return@intercept chain.proceed()
                val filtered = list.filterNot { model ->
                    model != null && model.javaClass.name in REMOVED_CARD_MODELS
                }
                if (filtered.size == list.size) chain.proceed()
                else chain.proceed(arrayOf<Any?>(filtered))
            }
    }

    // -- AppLockPinScramble (HyperCeiler, direct class name) -----------------

    private fun installAppLockPinScramble(param: PackageLoadedParam) {
        val clazz = param.defaultClassLoader
            .loadClass("com.miui.applicationlock.widget.MiuiNumericInputView")
        clazz.declaredConstructors.forEach { constructor ->
            module.hook(constructor)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("$ID_PREFIX:AppLockPinScramble:constructor")
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching { scramblePinPad(chain.thisObject as? ViewGroup) }
                        .onFailure { error ->
                            HookModuleLogger.log(
                                module, Log.WARN, TAG, "AppLockPinScramble shuffle failed", error,
                            )
                        }
                    result
                }
        }
    }

    private fun scramblePinPad(keys: ViewGroup?) {
        if (keys == null) return
        val randomViews = ArrayList<View>()
        var bottom0: View? = null
        var bottom2: View? = null
        for (row in 0..3) {
            val cols = keys.getChildAt(row) as? ViewGroup ?: return
            for (col in 0..2) {
                if (row == 3) {
                    if (col == 0) {
                        bottom0 = cols.getChildAt(col)
                        continue
                    } else if (col == 2) {
                        bottom2 = cols.getChildAt(col)
                        continue
                    }
                }
                randomViews.add(cols.getChildAt(col))
            }
            cols.removeAllViews()
        }
        randomViews.shuffle()
        var count = 0
        for (row in 0..3) {
            val cols = keys.getChildAt(row) as? ViewGroup ?: return
            for (col in 0..2) {
                if (row == 3) {
                    if (col == 0) {
                        cols.addView(bottom0)
                        continue
                    } else if (col == 2) {
                        cols.addView(bottom2)
                        continue
                    }
                }
                cols.addView(randomViews[count])
                count++
            }
        }
    }

    // -- PowerSaver (HyperCeiler, DexKit) -------------------------------------

    private fun installPowerSaver(param: PackageLoadedParam) {
        val method = withBridge(param) { bridge ->
            findMethods(
                bridge,
                MethodMatcher.create()
                    .declaredClass(ClassMatcher.create().usingStrings("hang_up_enable"))
                    .usingStrings("hang_up_enable"),
                param.defaultClassLoader,
            ).firstOrNull()
        } ?: return
        hookConstant(method, "$ID_PREFIX:PowerSaver", null)
    }

    // -- NewPrivacyThumbnailBlur (HyperCeiler, DexKit) ------------------------

    private fun installPrivacyThumbnailBlur(param: PackageLoadedParam) {
        val loader = param.defaultClassLoader
        val methods = withBridge(param) { bridge ->
            bridge.findClass(
                FindClass.create().matcher(
                    ClassMatcher.create().addUsingString(
                        "miui_recents_privacy_thumbnail_blur",
                        StringMatchType.Contains,
                    ),
                ),
            ).flatMap { classData ->
                val clazz = classData.getInstance(loader)
                bridge.findMethod(
                    FindMethod.create().matcher(
                        MethodMatcher.create().declaredClass(clazz),
                    ),
                ).map { it.getMethodInstance(loader) }.filter { method ->
                    val types = method.parameterTypes
                    types.size == 3 &&
                        types[0] == Context::class.java &&
                        types[1] == String::class.java &&
                        (types[2] == Boolean::class.javaPrimitiveType ||
                            types[2] == Boolean::class.java)
                }
            }
        }
        methods.forEachIndexed { index, method ->
            module.hook(method)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("$ID_PREFIX:NewPrivacyThumbnailBlur:$index")
                .intercept { chain ->
                    // Calls coming from the settings screen itself keep working so the
                    // user can still change the setting; everything else is blocked.
                    val fromSettings = Thread.currentThread().stackTrace.any {
                        it.className.endsWith("PrivacyThumbnailBlurSettings")
                    }
                    if (fromSettings) chain.proceed() else null
                }
        }
    }

    // -- LockOneHundredPoints (HyperCeiler, direct + DexKit) ------------------

    private fun installLockOneHundredPoints(param: PackageLoadedParam) {
        val loader = param.defaultClassLoader
        runCatching {
            val frameClass = loader.loadClass("com.miui.securityscan.ui.main.MainContentFrame")
            findMethodInHierarchy(frameClass, "onClick", View::class.java)?.let { method ->
                hookConstant(method, "$ID_PREFIX:LockOneHundredPoints:onClick", null)
            }
        }.onFailure { error ->
            HookModuleLogger.log(module, Log.WARN, TAG, "LockOneHundredPoints onClick failed", error)
        }
        val scoreClass = runCatching {
            loader.loadClass("com.miui.securityscan.scanner.ScoreManager")
        }.getOrNull() ?: return
        withBridge(param) { bridge ->
            runCatching {
                findMethods(
                    bridge,
                    MethodMatcher.create()
                        .declaredClass(scoreClass)
                        .usingStrings("getMinusPredictScore")
                        .returnType(Int::class.javaPrimitiveType!!),
                    loader,
                ).firstOrNull()?.let { method ->
                    hookConstant(method, "$ID_PREFIX:LockOneHundredPoints:scoreOld", 0)
                }
            }.onFailure { error ->
                HookModuleLogger.log(module, Log.WARN, TAG, "LockOneHundredPoints scoreOld failed", error)
            }
            runCatching {
                findMethods(
                    bridge,
                    MethodMatcher.create()
                        .declaredClass(scoreClass)
                        .usingNumbers(41, 100, 0)
                        .returnType(Int::class.javaPrimitiveType!!),
                    loader,
                ).firstOrNull()?.let { method ->
                    hookConstant(method, "$ID_PREFIX:LockOneHundredPoints:score", 100)
                }
            }.onFailure { error ->
                HookModuleLogger.log(module, Log.WARN, TAG, "LockOneHundredPoints score failed", error)
            }
            runCatching {
                findMethods(
                    bridge,
                    MethodMatcher.create()
                        .declaredClass(scoreClass)
                        .addUsingField(FieldMatcher.create().type(Map::class.java))
                        .addInvoke(
                            MethodMatcher.create()
                                .addUsingField(
                                    FieldMatcher.create().type(Int::class.javaPrimitiveType!!),
                                )
                                .returnType(Int::class.javaPrimitiveType!!),
                        ),
                    loader,
                ).firstOrNull()?.let { method ->
                    hookConstant(method, "$ID_PREFIX:LockOneHundredPoints:score3", true)
                }
            }.onFailure { error ->
                HookModuleLogger.log(module, Log.WARN, TAG, "LockOneHundredPoints score3 failed", error)
            }
            runCatching {
                findMethods(
                    bridge,
                    MethodMatcher.create()
                        .declaredClass(scoreClass)
                        .addInvoke("Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z")
                        .addInvoke("Ljava/util/Map;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;")
                        .paramCount(1)
                        .returnType(Void.TYPE),
                    loader,
                ).firstOrNull()?.let { method ->
                    hookConstant(method, "$ID_PREFIX:LockOneHundredPoints:addRiskApp", null)
                }
            }.onFailure { error ->
                HookModuleLogger.log(module, Log.WARN, TAG, "LockOneHundredPoints addRiskApp failed", error)
            }
        }
    }

    // -- SkipCountDownLimit (HyperCeiler, DexKit + direct) --------------------

    private fun installSkipCountDownLimit(
        param: PackageLoadedParam,
        settings: SecurityCenterOtherSettings,
    ) {
        val loader = param.defaultClassLoader
        val fragmentClass = loader
            .loadClass("com.miui.permcenter.privacymanager.InterceptBaseFragment")
        val skipMethod = withBridge(param) { bridge ->
            findMethods(
                bridge,
                MethodMatcher.create()
                    .declaredClass(fragmentClass)
                    .usingNumbers(-1, 0),
                loader,
            ).firstOrNull()
        }
        val direct = SecurityCenterOtherFeature.SKIP_COUNT_DOWN_LIMIT_DIRECT in settings
        if (direct) {
            val onInflateView = findMethodInHierarchy(
                fragmentClass, "onInflateView",
                LayoutInflater::class.java, ViewGroup::class.java, Bundle::class.java,
            ) ?: return
            module.hook(onInflateView)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("$ID_PREFIX:SkipCountDownLimit:onInflateView")
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        skipMethod?.let { method ->
                            method.isAccessible = true
                            method.invoke(chain.thisObject, true)
                        }
                    }.onFailure { error ->
                        HookModuleLogger.log(
                            module, Log.WARN, TAG, "SkipCountDownLimit direct invoke failed", error,
                        )
                    }
                    result
                }
        } else {
            val activityClass = loader
                .loadClass("com.miui.permcenter.privacymanager.model.InterceptBaseActivity")
            val onCreate = findMethodInHierarchy(activityClass, "onCreate", Bundle::class.java)
                ?: return
            module.hook(onCreate)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("$ID_PREFIX:SkipCountDownLimit:onCreate")
                .intercept { chain ->
                    val bundle = chain.getArg(0) as? Bundle
                    if (bundle == null) {
                        val created = Bundle()
                        created.putInt("KET_STEP_COUNT", 0)
                        created.putBoolean("KEY_ALLOW_ENABLE", true)
                        chain.proceed(arrayOf<Any?>(created))
                    } else {
                        bundle.putInt("KET_STEP_COUNT", 0)
                        bundle.putBoolean("KEY_ALLOW_ENABLE", true)
                        chain.proceed()
                    }
                }
        }
    }

    // -- InstallIntercept (HyperCeiler, DexKit) -------------------------------

    private fun installInstallIntercept(param: PackageLoadedParam) {
        val method = withBridge(param) { bridge ->
            findMethods(
                bridge,
                MethodMatcher.create()
                    .usingStrings("permcenter_install_intercept_enabled")
                    .returnType(Boolean::class.javaPrimitiveType!!),
                param.defaultClassLoader,
            ).firstOrNull()
        } ?: return
        hookConstant(method, "$ID_PREFIX:InstallIntercept", false)
    }

    // -- BypassAdbInstallVerify (HyperCeiler, DexKit + reflection) ------------

    private fun installBypassAdbInstallVerify(param: PackageLoadedParam) {
        val loader = param.defaultClassLoader
        val verifyMethod = withBridge(param) { bridge ->
            findMethods(
                bridge,
                MethodMatcher.create()
                    .declaredClass(
                        ClassMatcher.create().usingStrings("https://srv.sec.miui.com/data/adb"),
                    )
                    .usingStrings("connectivity"),
                loader,
            ).firstOrNull()
        }
        val callerMethod = withBridge(param) { bridge ->
            findMethods(
                bridge,
                MethodMatcher.create()
                    .usingStrings("AdbInstallActivity", "start request for adb install!"),
                loader,
            ).firstOrNull()
        }
        if (verifyMethod != null) {
            module.hook(verifyMethod)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("$ID_PREFIX:BypassAdbInstallVerify:verify")
                .intercept { chain ->
                    runCatching {
                        val outer = chain.thisObject ?: return@runCatching
                        val innerClass = loader
                            .loadClass("com.miui.permcenter.install.AdbInstallVerifyActivity\$b")
                        val constructor = innerClass.declaredConstructors
                            .firstOrNull { it.parameterCount == 1 } ?: return@runCatching
                        constructor.isAccessible = true
                        val inner = constructor.newInstance(outer)
                        findFieldInHierarchy(outer.javaClass, "d")?.let { field ->
                            field.isAccessible = true
                            field.set(outer, inner)
                        }
                        val executor = AsyncTask::class.java
                            .getField("THREAD_POOL_EXECUTOR").get(null) as Executor
                        val execute = innerClass.getMethod(
                            "executeOnExecutor",
                            Executor::class.java,
                            Array<Any>::class.java,
                        )
                        execute.invoke(inner, executor, arrayOfNulls<Any>(0) as Any)
                    }.onFailure { error ->
                        HookModuleLogger.log(
                            module, Log.WARN, TAG, "BypassAdbInstallVerify replay failed", error,
                        )
                    }
                    null
                }
        }
        if (callerMethod != null) {
            hookConstant(callerMethod, "$ID_PREFIX:BypassAdbInstallVerify:caller", null)
        }
    }

    // -- DisableAutoTurnAccessibilityOff (HyperCeiler, DexKit) ----------------

    private fun installDisableAutoTurnAccessibilityOff(param: PackageLoadedParam) {
        val loader = param.defaultClassLoader
        val method = withBridge(param) { bridge ->
            findMethods(
                bridge,
                MethodMatcher.create()
                    .returnType(List::class.java)
                    .paramTypes(List::class.java)
                    .usingStrings("enabled_accessibility_services", ":")
                    .addInvoke(
                        "Landroid/provider/Settings\$Secure;->putString(Landroid/content/ContentResolver;Ljava/lang/String;Ljava/lang/String;)Z",
                    ),
                loader,
            ).firstOrNull() ?: findMethods(
                bridge,
                MethodMatcher.create().usingStrings("try to remove: "),
                loader,
            ).firstOrNull()
        } ?: return
        module.hook(method)
            .setExceptionMode(ExceptionMode.PROTECTIVE)
            .setId("$ID_PREFIX:DisableAutoTurnAccessibilityOff")
            .intercept {
                if (List::class.java.isAssignableFrom(method.returnType)) {
                    emptyList<Any>()
                } else {
                    null
                }
            }
    }

    // -- NoLowBatteryWarning (HyperCeiler, framework methods) -----------------

    private fun installNoLowBatteryWarning() {
        Settings.System::class.java.declaredMethods
            .filter { it.name == "getInt" || it.name == "getString" }
            .forEach { method ->
                module.hook(method)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .setId("$ID_PREFIX:NoLowBatteryWarning:${method.name}:${method.parameterTypes.size}")
                    .intercept { chain ->
                        when (chain.getArg(1) as? String) {
                            "low_battery_dialog_disabled" ->
                                if (method.returnType == Int::class.javaPrimitiveType) {
                                    1
                                } else {
                                    chain.proceed()
                                }
                            "low_battery_sound" ->
                                if (method.returnType == String::class.java) {
                                    null
                                } else {
                                    chain.proceed()
                                }
                            else -> chain.proceed()
                        }
                    }
            }
    }

    // -- RemoveOpenAppConfirmationPopup (HyperCeiler, direct) -----------------

    @Volatile
    private var acceptResId = -1

    @Volatile
    private var cachedLocale: Locale? = null

    @Volatile
    private var cachedAcceptText: String? = null

    private fun installRemoveOpenAppConfirmationPopup() {
        val setText = TextView::class.java.getMethod("setText", CharSequence::class.java)
        module.hook(setText)
            .setExceptionMode(ExceptionMode.PROTECTIVE)
            .setId("$ID_PREFIX:RemoveOpenAppConfirmationPopup:setText")
            .intercept { chain ->
                val result = chain.proceed()
                runCatching {
                    val text = chain.getArg(0) as? CharSequence ?: return@runCatching
                    val textView = chain.thisObject as? TextView ?: return@runCatching
                    val acceptText = acceptText(textView) ?: return@runCatching
                    if (text.length == acceptText.length && text.contentEquals(acceptText)) {
                        textView.performClick()
                    }
                }.onFailure { error ->
                    HookModuleLogger.log(
                        module, Log.WARN, TAG, "RemoveOpenAppConfirmationPopup failed", error,
                    )
                }
                result
            }
    }

    private fun acceptText(textView: TextView): String? {
        val context = textView.context ?: return null
        val resources = context.resources ?: return null
        var resId = acceptResId
        if (resId == -1) {
            val pkg = context.packageName
            val resolved = resources.getIdentifier("button_text_accept", "string", pkg)
            if (resolved != 0 || pkg == PACKAGE) {
                acceptResId = resolved
            }
            resId = resolved
        }
        if (resId == 0) return null
        val locale = resources.configuration.locales.get(0)
        val cached = cachedAcceptText
        if (cached != null && locale == cachedLocale) return cached
        val text = runCatching { resources.getString(resId) }.getOrNull() ?: return null
        cachedAcceptText = text
        cachedLocale = locale
        return text
    }

    // -- FuckRiskPkg (HyperCeiler, DexKit) ------------------------------------

    private fun installFuckRiskPkg(param: PackageLoadedParam) {
        val methods = withBridge(param) { bridge ->
            findMethods(
                bridge,
                MethodMatcher.create()
                    .usingEqStrings("riskPkgList", "key_virus_pkg_list", "show_virus_notification"),
                param.defaultClassLoader,
            )
        }
        methods.forEachIndexed { index, method ->
            hookConstant(method, "$ID_PREFIX:FuckRiskPkg:$index", null)
        }
    }

    // -- UnlockCarSicknessRelief (HyperCeiler, DexKit) -------------------------

    private fun installUnlockCarSicknessRelief(param: PackageLoadedParam) {
        val loader = param.defaultClassLoader
        var installedNewPath = false
        withBridge(param) { bridge ->
            val mainMethod = findMethods(
                bridge,
                MethodMatcher.create()
                    .declaredClass(
                        ClassMatcher.create()
                            .usingStrings("CarSicknessUtils", REMIND_TIME_SETTING),
                    )
                    .addInvoke("Landroid/hardware/SensorManager;->getDefaultSensor(I)Landroid/hardware/Sensor;")
                    .usingNumbers(Sensor.TYPE_LINEAR_ACCELERATION, Sensor.TYPE_GYROSCOPE)
                    .returnType(Boolean::class.javaPrimitiveType!!)
                    .paramTypes(Context::class.java),
                loader,
            ).firstOrNull()
            if (mainMethod != null) {
                installedNewPath = true
                val utilsClass = mainMethod.declaringClass
                val timingMethod = findMethods(
                    bridge,
                    MethodMatcher.create()
                        .declaredClass(utilsClass)
                        .addCaller(
                            MethodMatcher.create()
                                .declaredClass(CAR_SICKNESS_SETTINGS_FRAGMENT)
                                .name("onCreatePreferences")
                                .usingStrings("remind_time_setting"),
                        )
                        .returnType(Boolean::class.javaPrimitiveType!!)
                        .paramTypes(Context::class.java),
                    loader,
                ).firstOrNull()
                val readerMethod = findMethods(
                    bridge,
                    MethodMatcher.create()
                        .declaredClass(utilsClass)
                        .addCaller(
                            MethodMatcher.create()
                                .declaredClass(CAR_SICKNESS_SETTINGS_FRAGMENT)
                                .name("onPreferenceChange")
                                .usingStrings(
                                    "miui.carsickness.remind_always",
                                    "miui.carsickness.remind_driving",
                                ),
                        )
                        .addCaller(
                            MethodMatcher.create()
                                .declaredClass("com.miui.carsickness.service.CarSicknessService"),
                        )
                        .opNames(listOf("const/4", "return"), OpCodeMatchType.Equals)
                        .usingNumbers(REMIND_ALWAYS)
                        .returnType(Int::class.javaPrimitiveType!!)
                        .paramTypes(Context::class.java),
                    loader,
                ).firstOrNull()
                module.hook(mainMethod)
                    .setExceptionMode(ExceptionMode.PROTECTIVE)
                    .setId("$ID_PREFIX:UnlockCarSicknessRelief:main")
                    .intercept { chain ->
                        if (chain.proceed() == true) {
                            true
                        } else {
                            val context = chain.getArg(0) as? Context
                            val sensors = context?.getSystemService(SensorManager::class.java)
                            sensors != null &&
                                sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) != null &&
                                sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null
                        }
                    }
                if (timingMethod != null && readerMethod != null) {
                    module.hook(readerMethod)
                        .setExceptionMode(ExceptionMode.PROTECTIVE)
                        .setId("$ID_PREFIX:UnlockCarSicknessRelief:reader")
                        .intercept { chain ->
                            val context = chain.getArg(0) as? Context
                                ?: return@intercept chain.proceed()
                            if (!supportsDrivingReminder(context)) {
                                chain.proceed()
                            } else {
                                val timing = Settings.System.getInt(
                                    context.contentResolver,
                                    REMIND_TIME_SETTING,
                                    REMIND_ALWAYS,
                                )
                                if (timing == REMIND_WHILE_DRIVING) {
                                    REMIND_WHILE_DRIVING
                                } else {
                                    REMIND_ALWAYS
                                }
                            }
                        }
                    module.hook(timingMethod)
                        .setExceptionMode(ExceptionMode.PROTECTIVE)
                        .setId("$ID_PREFIX:UnlockCarSicknessRelief:timing")
                        .intercept { chain ->
                            val context = chain.getArg(0) as? Context
                            (context != null && supportsDrivingReminder(context)) ||
                                chain.proceed() == true
                        }
                }
            }
        }
        if (installedNewPath) return
        // Legacy path for builds where the relief check still uses is_support_carsick.
        withBridge(param) { bridge ->
            val mainMethod = findMethods(
                bridge,
                MethodMatcher.create()
                    .usingStrings("is_support_carsick")
                    .returnType(Boolean::class.javaPrimitiveType!!)
                    .paramTypes(Context::class.java),
                loader,
            ).firstOrNull() ?: return@withBridge
            hookConstant(mainMethod, "$ID_PREFIX:UnlockCarSicknessRelief:legacy", true)
            val timingMethod = findMethods(
                bridge,
                MethodMatcher.create()
                    .addCaller(
                        MethodMatcher.create()
                            .declaredClass(CAR_SICKNESS_SETTINGS_FRAGMENT)
                            .name("onCreatePreferences"),
                    )
                    .returnType(Boolean::class.javaPrimitiveType!!)
                    .paramTypes(Context::class.java),
                loader,
            ).firstOrNull()
            if (timingMethod != null) {
                hookConstant(timingMethod, "$ID_PREFIX:UnlockCarSicknessRelief:legacyTiming", true)
            }
        }
    }

    private fun supportsDrivingReminder(context: Context): Boolean {
        val sensors = context.getSystemService(SensorManager::class.java) ?: return false
        return sensors.getDefaultSensor(DRIVING_SENSOR_TYPE, true) != null
    }

    // -- BypassSimLockMiAccountAuth (HyperCeiler, DexKit) ----------------------

    private fun installBypassSimLockMiAccountAuth(param: PackageLoadedParam) {
        val loader = param.defaultClassLoader
        val method = withBridge(param) { bridge ->
            val utilsClass = bridge.findClass(
                FindClass.create().matcher(
                    ClassMatcher.create().usingStrings("SimLockUtils"),
                ),
            ).firstOrNull()?.getInstance(loader) ?: return@withBridge null
            findMethods(
                bridge,
                MethodMatcher.create()
                    .declaredClass(utilsClass)
                    .addCaller(
                        MethodMatcher.create().addUsingString(
                            "SimLockStartFragment::simLockSetUpFlow::step =",
                            StringMatchType.Contains,
                        ),
                    )
                    .paramTypes(Context::class.java)
                    .returnType(Boolean::class.javaPrimitiveType!!),
                loader,
            ).lastOrNull()
        } ?: return
        hookConstant(method, "$ID_PREFIX:BypassSimLockMiAccountAuth", true)
    }

    // -- RemoveSIMLockSuccessDialog (HyperCeiler, direct class name) -----------

    private fun installRemoveSimLockSuccessDialog(param: PackageLoadedParam) {
        val clazz = param.defaultClassLoader
            .loadClass("com.miui.simlock.activity.SuccessDialogActivity")
        val onCreate = findMethodInHierarchy(clazz, "onCreate", Bundle::class.java) ?: return
        module.hook(onCreate)
            .setExceptionMode(ExceptionMode.PROTECTIVE)
            .setId("$ID_PREFIX:RemoveSIMLockSuccessDialog:onCreate")
            .intercept { chain ->
                runCatching { (chain.thisObject as? Activity)?.finish() }
                chain.proceed()
            }
    }

    // -- DisableNetworkAssistantOfflineInfoManager (HyperCeiler, direct) -------

    private fun installDisableOfflineInfoManager(param: PackageLoadedParam) {
        val clazz = param.defaultClassLoader
            .loadClass("com.miui.networkassistant.ui.bean.OffLineData\$BaseData")
        clazz.declaredConstructors.forEach { constructor ->
            module.hook(constructor)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("$ID_PREFIX:DisableOfflineInfoManager:constructor")
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        findFieldInHierarchy(clazz, "isOffline")?.let { field ->
                            field.isAccessible = true
                            field.setBoolean(chain.thisObject, false)
                        }
                    }.onFailure { error ->
                        HookModuleLogger.log(
                            module, Log.WARN, TAG, "DisableOfflineInfoManager field failed", error,
                        )
                    }
                    result
                }
        }
        findMethodInHierarchy(clazz, "isOffline")?.let { method ->
            hookConstant(method, "$ID_PREFIX:DisableOfflineInfoManager:isOffline", false)
        }
    }

    private companion object {
        const val PACKAGE = "com.miui.securitycenter"
        const val TAG = "HyperChangerSecurityCenterOther"
        const val ID_PREFIX = "hyperchanger:com.miui.securitycenter:SecurityCenterOther"
        const val CAR_SICKNESS_SETTINGS_FRAGMENT =
            "com.miui.carsickness.ui.CarSicknessReliefSettingsActivity\$MotionSicknessReliefSettingsFragment"
        const val REMIND_TIME_SETTING = "motion_sickness_relief_remind_time"
        const val DRIVING_SENSOR_TYPE = 33171091
        const val REMIND_WHILE_DRIVING = 0
        const val REMIND_ALWAYS = 1
        val REMOVED_CARD_MODELS = setOf(
            // 功能推荐
            "com.miui.common.card.models.FuncListBannerCardModel",
            // 大家都在用
            "com.miui.common.card.models.PopularActionCardModel",
        )
    }
}
