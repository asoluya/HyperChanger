// SPDX-License-Identifier: AGPL-3.0-or-later
// Ported from InxLocker (GPL-3.0-or-later): the app-process half of HookEntry.
// Copyright (C) Chimioo and contributors
// HyperChanger adaptation: installed from HyperSystemUiModule.onPackageLoaded for every
// package (InxLocker used onPackageReady with isFirstPackage; an atomic once-per-process
// guard plays that role here). Settings are read live from the shared remote preferences
// on every intercepted intent, like InxLocker's PrefsProvider cache, so configuration
// changes apply without restarting the target app; with nothing configured the hooks pass
// every intent through untouched.
package btm.m.os4.systemuihook.installer

import android.content.Intent
import android.content.SharedPreferences
import android.util.Log
import btm.m.os4.systemuihook.HookModuleLogger
import io.github.libxposed.api.XposedInterface.ExceptionMode
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.util.concurrent.atomic.AtomicBoolean

internal class InstallerAppHooks(private val module: XposedModule) {

    fun install(param: PackageLoadedParam, preferences: SharedPreferences) {
        if (!installedOnce.compareAndSet(false, true)) return
        val classLoader = param.defaultClassLoader
        hookStartActivity(classLoader, preferences)
        hookActivityStartActivity(classLoader, preferences)
        hookActivityStartActivityForResult(classLoader, preferences)
        InstallerDiag.log(module, preferences) {
            val process = runCatching { android.app.Application.getProcessName() }.getOrNull()
            val settings = readInstallerSettings(preferences)
            "app hooks installed package=${param.packageName} process=$process " +
                "settings {${InstallerDiag.settingsSummary(settings)}}"
        }
    }

    private fun hookStartActivity(classLoader: ClassLoader, preferences: SharedPreferences) {
        runCatching {
            val method = classLoader.loadClass("android.content.ContextWrapper")
                .getDeclaredMethod("startActivity", Intent::class.java)
            module.hook(method)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("$ID_PREFIX:cw_start_activity")
                .intercept { chain ->
                    runCatching {
                        (chain.getArg(0) as? Intent)?.let {
                            handleIntentIfNeeded(it, preferences, "ContextWrapper.startActivity")
                        }
                    }.onFailure { error ->
                        HookModuleLogger.log(module, Log.ERROR, TAG, "ContextWrapper.startActivity hook error", error)
                    }
                    chain.proceed()
                }
            InstallerDiag.log(module, preferences) { "hooked ContextWrapper.startActivity" }
        }.onFailure { error ->
            HookModuleLogger.log(module, Log.ERROR, TAG, "Could not hook ContextWrapper.startActivity", error)
        }
    }

    private fun hookActivityStartActivity(classLoader: ClassLoader, preferences: SharedPreferences) {
        runCatching {
            val method = classLoader.loadClass("android.app.Activity")
                .getDeclaredMethod("startActivity", Intent::class.java)
            module.hook(method)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("$ID_PREFIX:act_start_activity")
                .intercept { chain ->
                    runCatching {
                        (chain.getArg(0) as? Intent)?.let {
                            handleIntentIfNeeded(it, preferences, "Activity.startActivity")
                        }
                    }.onFailure { error ->
                        HookModuleLogger.log(module, Log.ERROR, TAG, "Activity.startActivity hook error", error)
                    }
                    chain.proceed()
                }
            InstallerDiag.log(module, preferences) { "hooked Activity.startActivity" }
        }.onFailure { error ->
            HookModuleLogger.log(module, Log.ERROR, TAG, "Could not hook Activity.startActivity", error)
        }
    }

    private fun hookActivityStartActivityForResult(
        classLoader: ClassLoader,
        preferences: SharedPreferences,
    ) {
        runCatching {
            val method = classLoader.loadClass("android.app.Activity")
                .getDeclaredMethod(
                    "startActivityForResult",
                    Intent::class.java,
                    Int::class.javaPrimitiveType!!,
                )
            module.hook(method)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("$ID_PREFIX:act_start_for_result")
                .intercept { chain ->
                    runCatching {
                        (chain.getArg(0) as? Intent)?.let {
                            handleIntentIfNeeded(it, preferences, "Activity.startActivityForResult")
                        }
                    }.onFailure { error ->
                        HookModuleLogger.log(module, Log.ERROR, TAG, "Activity.startActivityForResult hook error", error)
                    }
                    chain.proceed()
                }
            InstallerDiag.log(module, preferences) { "hooked Activity.startActivityForResult" }
        }.onFailure { error ->
            HookModuleLogger.log(module, Log.ERROR, TAG, "Could not hook Activity.startActivityForResult", error)
        }
    }

    private fun handleIntentIfNeeded(
        intent: Intent,
        preferences: SharedPreferences,
        source: String,
    ) {
        val settings = readInstallerSettings(preferences)
        val relevant = InstallerDiag.enabled(preferences) &&
            InstallerDiag.isInstallRelevant(intent)
        if (relevant) {
            InstallerDiag.log(module, preferences) {
                "[$source] intent {${InstallerDiag.intentSummary(intent)}} " +
                    "settings {${InstallerDiag.settingsSummary(settings)}}"
            }
        }
        if (!settings.redirectConfigured) {
            if (relevant) {
                InstallerDiag.log(module, preferences) { "[$source] verdict SKIP not-configured" }
            }
            return
        }
        val decision = InstallerIntentAnalyzer.evaluate(intent, settings)
        if (relevant) {
            InstallerDiag.log(module, preferences) { "[$source] verdict $decision" }
        }
        if (decision != InstallerIntentAnalyzer.Decision.REDIRECT) return
        val logger = InstallerDiag.logger(module, preferences, source)
        logger("Processing intent $intent")
        InstallerRedirector.redirect(intent, settings, logger)
        if (relevant) {
            InstallerDiag.log(module, preferences) {
                "[$source] after redirect {${InstallerDiag.intentSummary(intent)}}"
            }
        }
    }

    private companion object {
        const val TAG = "HyperChangerInstallerHook"
        const val ID_PREFIX = "hyperchanger:installer"
        val installedOnce = AtomicBoolean(false)
    }
}
