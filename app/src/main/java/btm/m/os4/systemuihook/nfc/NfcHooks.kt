// SPDX-License-Identifier: AGPL-3.0-or-later
// Ported from HyperCeiler's NFC hooks (AGPL-3.0-or-later).
// Copyright (C) 2023-2026 HyperCeiler Contributions
// HyperChanger adaptation: target package is com.android.nfc. Every feature keeps its own
// installation boundary; a feature whose target cannot be resolved on this system build is
// skipped with a log entry instead of failing the whole package dispatch. Both hooks use the
// original HyperCeiler class/method names (com.android.nfc.NfcService), which are AOSP
// shapes and are expected to be stable, but they are unverified on HyperOS 4 until a device
// run confirms them.
package btm.m.os4.systemuihook.nfc

import android.content.SharedPreferences
import android.util.Log
import btm.m.os4.systemuihook.HookModuleLogger
import io.github.libxposed.api.XposedInterface.ExceptionMode
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.lang.reflect.Method

internal class NfcHooks(private val module: XposedModule) {

    fun install(param: PackageLoadedParam, preferences: SharedPreferences) {
        if (param.packageName != PACKAGE) return
        val settings = readNfcSettings(preferences)
        if (settings.enabled.isEmpty()) return
        NfcFeature.entries.forEach { feature ->
            if (feature !in settings) return@forEach
            runCatching { installFeature(feature, param) }
                .onFailure { error ->
                    HookModuleLogger.log(
                        module, Log.ERROR, TAG,
                        "Nfc ${feature.name} installation failed", error,
                    )
                }
        }
    }

    private fun installFeature(feature: NfcFeature, param: PackageLoadedParam) {
        when (feature) {
            NfcFeature.DISABLE_SOUND -> installDisableSound(param)
            NfcFeature.ALLOW_INFORMATION_SCREEN -> installAllowInformationScreen(param)
        }
    }

    // -- DisableSound (HyperCeiler, direct) ----------------------------------
    // Original: NfcService.initSoundPool returns immediately, so the sound pool is never
    // created and NFC feedback sounds never play.
    private fun installDisableSound(param: PackageLoadedParam) {
        val clazz = param.defaultClassLoader.loadClass(NFC_SERVICE_CLASS)
        val methods = findMethodsInHierarchy(clazz, "initSoundPool")
        if (methods.isEmpty()) {
            HookModuleLogger.log(module, Log.WARN, TAG, "DisableSound: initSoundPool not found")
            return
        }
        methods.forEach { method ->
            module.hook(method)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("$ID_PREFIX:DisableSound:initSoundPool")
                .intercept { null }
        }
        HookModuleLogger.log(module, Log.INFO, TAG, "DisableSound installed: ${methods.size} method(s)")
    }

    // -- AllowInformationScreen (HyperCeiler, direct) ------------------------
    // Original: NfcService.sendMessage has its second argument rewritten before the call:
    // message arguments 2 and 4 (screen-on states that stop polling) become 8, so tag
    // discovery keeps running while the screen is off.
    private fun installAllowInformationScreen(param: PackageLoadedParam) {
        val clazz = param.defaultClassLoader.loadClass(NFC_SERVICE_CLASS)
        val methods = findMethodsInHierarchy(clazz, "sendMessage")
            .filter { it.parameterCount >= 2 }
        if (methods.isEmpty()) {
            HookModuleLogger.log(module, Log.WARN, TAG, "AllowInformationScreen: sendMessage not found")
            return
        }
        methods.forEach { method ->
            module.hook(method)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("$ID_PREFIX:AllowInformationScreen:sendMessage")
                .intercept { chain ->
                    val value = (chain.getArg(1) as? Number)?.toInt()
                    if (value == 2 || value == 4) {
                        val newArgs = Array<Any?>(method.parameterCount) { index -> chain.getArg(index) }
                        newArgs[1] = 8
                        chain.proceed(newArgs)
                    } else {
                        chain.proceed()
                    }
                }
        }
        HookModuleLogger.log(
            module, Log.INFO, TAG,
            "AllowInformationScreen installed: ${methods.size} method(s)",
        )
    }

    private fun findMethodsInHierarchy(clazz: Class<*>, name: String): List<Method> {
        val found = LinkedHashMap<String, Method>()
        var current: Class<*>? = clazz
        while (current != null) {
            current.declaredMethods
                .filter { it.name == name }
                .forEach { found.putIfAbsent(it.toGenericString(), it) }
            current = current.superclass
        }
        return found.values.toList()
    }

    private companion object {
        const val PACKAGE = "com.android.nfc"
        const val NFC_SERVICE_CLASS = "com.android.nfc.NfcService"
        const val TAG = "HyperChangerNfcHook"
        const val ID_PREFIX = "hyperchanger:com.android.nfc"
    }
}
