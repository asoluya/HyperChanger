// SPDX-License-Identifier: AGPL-3.0-or-later
// Ported from HyperCeiler's DisableSplashAd hook (AGPL-3.0-or-later).
// Copyright (C) 2023-2026 HyperCeiler Contributions
// HyperChanger adaptation: target package is com.mipay.wallet. The feature keeps its own
// installation boundary; if one of its targets cannot be resolved on this system build,
// that part is skipped with a log entry instead of failing the whole package dispatch.
// The hooks use the original HyperCeiler class/method names from the Wallet app, which
// are unverified on HyperOS 4 until a device run confirms them.
package btm.m.os4.systemuihook.wallet

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.util.Log
import android.view.View
import btm.m.os4.systemuihook.HookModuleLogger
import io.github.libxposed.api.XposedInterface.ExceptionMode
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.lang.reflect.Method

internal class WalletHooks(private val module: XposedModule) {

    fun install(param: PackageLoadedParam, preferences: SharedPreferences) {
        if (param.packageName != PACKAGE) return
        val settings = readWalletSettings(preferences)
        if (settings.enabled.isEmpty()) return
        WalletFeature.entries.forEach { feature ->
            if (feature !in settings) return@forEach
            runCatching { installFeature(feature, param) }
                .onFailure { error ->
                    HookModuleLogger.log(
                        module, Log.ERROR, TAG,
                        "Wallet ${feature.name} installation failed", error,
                    )
                }
        }
    }

    private fun installFeature(feature: WalletFeature, param: PackageLoadedParam) {
        when (feature) {
            WalletFeature.DISABLE_SPLASH_AD -> installDisableSplashAd(param)
        }
    }

    // -- DisableSplashAd (HyperCeiler) ----------------------------------------
    // Original: hide the splash container in MiFinanceActivity, answer ad requests with
    // an empty result before they run, and finish the splash from SplashFragment.
    private fun installDisableSplashAd(param: PackageLoadedParam) {
        val loader = param.defaultClassLoader
        installHideSplashContainer(loader)
        installBlockAdRequests(loader)
        installFinishSplash(loader)
    }

    private fun installHideSplashContainer(loader: ClassLoader) {
        val clazz = loader.loadClass(FINANCE_ACTIVITY_CLASS)
        val onCreate = findMethodInHierarchy(clazz, "onCreate", Bundle::class.java) ?: run {
            HookModuleLogger.log(module, Log.WARN, TAG, "DisableSplashAd: MiFinanceActivity.onCreate not found")
            return
        }
        module.hook(onCreate)
            .setExceptionMode(ExceptionMode.PROTECTIVE)
            .setId("$ID_PREFIX:DisableSplashAd:MiFinanceActivity.onCreate")
            .intercept { chain ->
                val result = chain.proceed()
                runCatching {
                    val activity = chain.thisObject as? Activity ?: return@runCatching
                    val resId = activity.resources.getIdentifier(
                        "splash_container", "id", activity.packageName,
                    )
                    if (resId > 0) {
                        activity.findViewById<View>(resId)?.visibility = View.GONE
                    }
                }.onFailure { error ->
                    HookModuleLogger.log(
                        module, Log.WARN, TAG,
                        "DisableSplashAd: hide splash container failed", error,
                    )
                }
                result
            }
        HookModuleLogger.log(module, Log.INFO, TAG, "DisableSplashAd: splash container hook installed")
    }

    private fun installBlockAdRequests(loader: ClassLoader) {
        val adManagerClass = runCatching { loader.loadClass(AD_MANAGER_CLASS) }.getOrNull()
        if (adManagerClass == null) {
            HookModuleLogger.log(module, Log.WARN, TAG, "DisableSplashAd: AdManager class not found")
            return
        }
        val methods = adManagerClass.declaredMethods.filter { method ->
            method.parameterTypes.size == 2 &&
                method.parameterTypes[0] == Context::class.java &&
                method.parameterTypes[1].name.contains("OnGetAdDataListener")
        }
        methods.forEach { method ->
            module.hook(method)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("$ID_PREFIX:DisableSplashAd:AdManager:${method.name}")
                .intercept { chain ->
                    runCatching {
                        val listener = chain.getArg(1)
                        if (listener != null) notifyNoAdData(listener)
                    }.onFailure { error ->
                        HookModuleLogger.log(
                            module, Log.WARN, TAG,
                            "DisableSplashAd: notify empty ad data failed", error,
                        )
                    }
                    null
                }
        }
        HookModuleLogger.log(
            module, Log.INFO, TAG,
            "DisableSplashAd: ad request hook installed: ${methods.size} method(s)",
        )
    }

    private fun installFinishSplash(loader: ClassLoader) {
        val clazz = loader.loadClass(SPLASH_FRAGMENT_CLASS)
        val onResume = findMethodInHierarchy(clazz, "onResume") ?: run {
            HookModuleLogger.log(module, Log.WARN, TAG, "DisableSplashAd: SplashFragment.onResume not found")
            return
        }
        module.hook(onResume)
            .setExceptionMode(ExceptionMode.PROTECTIVE)
            .setId("$ID_PREFIX:DisableSplashAd:SplashFragment.onResume")
            .intercept { chain ->
                val result = chain.proceed()
                runCatching {
                    val fragment = chain.thisObject ?: return@runCatching
                    val getActivity = findMethodInHierarchy(fragment.javaClass, "getActivity")
                        ?: return@runCatching
                    getActivity.isAccessible = true
                    val activity = getActivity.invoke(fragment) ?: return@runCatching
                    val finishSplash = findMethodInHierarchy(
                        activity.javaClass, "finishSplash", Boolean::class.javaPrimitiveType!!,
                    ) ?: findMethodInHierarchy(
                        activity.javaClass, "finishSplash", Boolean::class.javaObjectType,
                    ) ?: return@runCatching
                    finishSplash.isAccessible = true
                    finishSplash.invoke(activity, false)
                }.onFailure { error ->
                    HookModuleLogger.log(
                        module, Log.WARN, TAG,
                        "DisableSplashAd: finishSplash call failed", error,
                    )
                }
                result
            }
        HookModuleLogger.log(module, Log.INFO, TAG, "DisableSplashAd: splash fragment hook installed")
    }

    // -- Shared helpers -------------------------------------------------------

    private fun notifyNoAdData(listener: Any) {
        val method = findCallbackMethod(listener.javaClass, "onGetAdData", 1) ?: return
        method.isAccessible = true
        method.invoke(listener, *arrayOf<Any?>(null))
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

    private fun findCallbackMethod(clazz: Class<*>, name: String, paramCount: Int): Method? {
        var current: Class<*>? = clazz
        while (current != null) {
            current.declaredMethods.firstOrNull {
                it.name == name && it.parameterCount == paramCount
            }?.let { return it }
            current.interfaces.forEach { iface ->
                findCallbackMethod(iface, name, paramCount)?.let { return it }
            }
            current = current.superclass
        }
        return null
    }

    private companion object {
        const val PACKAGE = "com.mipay.wallet"
        const val FINANCE_ACTIVITY_CLASS = "com.xiaomi.jr.app.MiFinanceActivity"
        const val AD_MANAGER_CLASS = "com.xiaomi.jr.ad.AdManager"
        const val SPLASH_FRAGMENT_CLASS = "com.xiaomi.jr.app.splash.SplashFragment"
        const val TAG = "HyperChangerWalletHook"
        const val ID_PREFIX = "hyperchanger:com.mipay.wallet"
    }
}
