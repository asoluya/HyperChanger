// SPDX-License-Identifier: AGPL-3.0-or-later
// Ported from HyperCeiler's InCallUI hooks (AGPL-3.0-or-later).
// Copyright (C) 2023-2026 HyperCeiler Contributions
// HyperChanger adaptation: target package is com.android.incallui. Every feature keeps its
// own installation boundary; a feature whose target cannot be resolved on this system build
// is skipped with a log entry instead of failing the whole package dispatch. The hooks use
// the original HyperCeiler class/method names, which are unverified on HyperOS 4 until a
// device run confirms them.
package btm.m.os4.systemuihook.incallui

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import btm.m.os4.systemuihook.HookModuleLogger
import io.github.libxposed.api.XposedInterface.ExceptionMode
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

internal class InCallUiHooks(private val module: XposedModule) {

    fun install(param: PackageLoadedParam, preferences: SharedPreferences) {
        if (param.packageName != PACKAGE) return
        val settings = readInCallUiSettings(preferences)
        if (settings.enabled.isEmpty()) return
        InCallUiFeature.entries.forEach { feature ->
            if (feature !in settings) return@forEach
            runCatching { installFeature(feature, param) }
                .onFailure { error ->
                    HookModuleLogger.log(
                        module, Log.ERROR, TAG,
                        "InCallUi ${feature.name} installation failed", error,
                    )
                }
        }
    }

    private fun installFeature(feature: InCallUiFeature, param: PackageLoadedParam) {
        when (feature) {
            InCallUiFeature.HIDE_CRBT -> installHideCrbt(param)
            InCallUiFeature.ANSWER_IN_HEAD_UP -> installAnswerInHeadUp(param)
        }
    }

    // -- HideCrbt (HyperCeiler, direct) --------------------------------------
    // Original: Call.getVideoCall always returns null and Call.setPlayingVideoCrbt is
    // neutralized by rewriting its arguments to (0, false), so the video CRBT UI never
    // shows during a call.
    private fun installHideCrbt(param: PackageLoadedParam) {
        val clazz = runCatching {
            param.defaultClassLoader.loadClass(CALL_CLASS)
        }.getOrNull()
        if (clazz == null) {
            HookModuleLogger.log(module, Log.WARN, TAG, "HideCrbt: $CALL_CLASS not found")
            return
        }
        var installed = 0
        findMethodsInHierarchy(clazz, "getVideoCall").forEach { method ->
            module.hook(method)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("$ID_PREFIX:HideCrbt:getVideoCall")
                .intercept { null }
            installed++
        }
        val setPlaying = findMethodInHierarchy(
            clazz, "setPlayingVideoCrbt",
            Int::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!,
        )
        if (setPlaying != null) {
            module.hook(setPlaying)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("$ID_PREFIX:HideCrbt:setPlayingVideoCrbt")
                .intercept { chain -> chain.proceed(arrayOf<Any?>(0, false)) }
            installed++
        }
        HookModuleLogger.log(module, Log.INFO, TAG, "HideCrbt installed: $installed hook(s)")
    }

    // -- AnswerInHeadUp (HyperCeiler, direct) --------------------------------
    // Original: InCallPresenter.answerIncomingCall has its showUi argument forced to
    // false whenever the foreground app is not the MIUI home launcher, so answering
    // from a heads-up notification does not switch to the full-screen call UI.
    private fun installAnswerInHeadUp(param: PackageLoadedParam) {
        val clazz = runCatching {
            param.defaultClassLoader.loadClass(IN_CALL_PRESENTER_CLASS)
        }.getOrNull()
        if (clazz == null) {
            HookModuleLogger.log(
                module, Log.WARN, TAG,
                "AnswerInHeadUp: $IN_CALL_PRESENTER_CLASS not found",
            )
            return
        }
        val method = findMethodInHierarchy(
            clazz, "answerIncomingCall",
            Context::class.java, String::class.java,
            Int::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!,
        )
        if (method == null) {
            HookModuleLogger.log(
                module, Log.WARN, TAG,
                "AnswerInHeadUp: answerIncomingCall not found",
            )
            return
        }
        module.hook(method)
            .setExceptionMode(ExceptionMode.PROTECTIVE)
            .setId("$ID_PREFIX:AnswerInHeadUp:answerIncomingCall")
            .intercept { chain ->
                val showUi = chain.getArg(3) as? Boolean ?: true
                if (showUi && foregroundPackage(param) != MIUI_HOME_PACKAGE) {
                    val newArgs = Array<Any?>(method.parameterCount) { index -> chain.getArg(index) }
                    newArgs[3] = false
                    chain.proceed(newArgs)
                } else {
                    chain.proceed()
                }
            }
        HookModuleLogger.log(module, Log.INFO, TAG, "AnswerInHeadUp installed")
    }

    /** Mirrors the original ProcessManager.getForegroundInfo().mForegroundPackageName read. */
    private fun foregroundPackage(param: PackageLoadedParam): String? = runCatching {
        val processManager = runCatching {
            param.defaultClassLoader.loadClass(PROCESS_MANAGER_CLASS)
        }.getOrElse { Class.forName(PROCESS_MANAGER_CLASS) }
        val getForegroundInfo = processManager.declaredMethods.firstOrNull {
            it.name == "getForegroundInfo" && it.parameterCount == 0 &&
                Modifier.isStatic(it.modifiers)
        } ?: return null
        getForegroundInfo.isAccessible = true
        val info = getForegroundInfo.invoke(null) ?: return null
        val field = findFieldInHierarchy(info.javaClass, "mForegroundPackageName") ?: return null
        field.isAccessible = true
        field.get(info) as? String
    }.getOrNull()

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
        const val PACKAGE = "com.android.incallui"
        const val CALL_CLASS = "com.android.incallui.Call"
        const val IN_CALL_PRESENTER_CLASS = "com.android.incallui.InCallPresenter"
        const val PROCESS_MANAGER_CLASS = "miui.process.ProcessManager"
        const val MIUI_HOME_PACKAGE = "com.miui.home"
        const val TAG = "HyperChangerInCallUiHook"
        const val ID_PREFIX = "hyperchanger:com.android.incallui"
    }
}
