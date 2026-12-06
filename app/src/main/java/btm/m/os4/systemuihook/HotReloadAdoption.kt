// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright 2026 btm_m
package btm.m.os4.systemuihook

import android.app.AppComponentFactory
import android.app.Application
import android.content.pm.ApplicationInfo
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared hot-reload adoption support for the module entries whose hooks are installed
 * from onPackageLoaded: the entry records the packages it dispatched, hands the list to
 * the next generation as the saved instance state, and the new generation replays its
 * own onPackageLoaded for each of them through a synthetic param. Nearly every hook in
 * this module carries an id, so re-registration replaces the old hook atomically; a
 * package whose re-install fails keeps its old hooks (they are never unhooked here),
 * which leaves the old code running that feature until the process restarts.
 */
internal class HotReloadPackageTracker {
    private val packages = ConcurrentHashMap.newKeySet<String>()

    fun record(packageName: String) {
        packages += packageName
    }

    /** A classloader-neutral copy for HotReloadingParam.setSavedInstanceState. */
    fun snapshot(): ArrayList<String> = ArrayList(packages)

    companion object {
        fun packagesFrom(saved: Any?): List<String> =
            (saved as? ArrayList<*>)?.filterIsInstance<String>() ?: emptyList()
    }
}

/** The host classloader behind the old generation's hooks, when one can be found. */
internal object HotReloadClassLoaders {
    fun recover(oldHandles: List<XposedInterface.HookHandle>): ClassLoader? {
        for (handle in oldHandles) {
            val loader = runCatching { handle.executable?.declaringClass?.classLoader }.getOrNull()
            if (loader != null) return loader
        }
        return null
    }
}

/**
 * A PackageReadyParam (and therefore PackageLoadedParam) rebuilt for a hot-reloaded
 * generation: package lifecycle callbacks are not replayed by the framework, so the
 * entry feeds its recorded packages back through its own onPackageLoaded with this.
 * The ApplicationInfo is resolved inside the host process; installers that need it
 * (the DexKit based ones) run in their own app's process, where this resolves exactly.
 */
internal class ReloadedPackageParam(
    private val packageName: String,
    private val classLoader: ClassLoader,
    private val processName: String,
    private val firstPackage: Boolean,
) : XposedModuleInterface.PackageReadyParam {

    private val applicationInfoLazy: ApplicationInfo? by lazy {
        runCatching {
            val activityThread = Class.forName("android.app.ActivityThread")
            val app = activityThread.getMethod("currentApplication").invoke(null) as? Application
            when {
                app == null -> null
                app.packageName == packageName -> app.applicationInfo
                else -> app.packageManager.getApplicationInfo(packageName, 0)
            }
        }.getOrNull()
    }

    override fun getPackageName(): String = packageName

    override fun getDefaultClassLoader(): ClassLoader = classLoader

    override fun getClassLoader(): ClassLoader = classLoader

    override fun isFirstPackage(): Boolean = firstPackage

    override fun getApplicationInfo(): ApplicationInfo =
        applicationInfoLazy
            ?: throw IllegalStateException("ApplicationInfo unavailable for $packageName during hot reload")

    override fun getAppComponentFactory(): AppComponentFactory {
        val factoryName = runCatching { applicationInfoLazy?.appComponentFactory }.getOrNull()
        if (factoryName != null) {
            runCatching {
                return classLoader.loadClass(factoryName)
                    .getDeclaredConstructor().newInstance() as AppComponentFactory
            }
        }
        return AppComponentFactory()
    }

    override fun toString(): String =
        "ReloadedPackageParam(packageName=$packageName, processName=$processName)"
}

/**
 * Replays [redispatch] (the entry's own onPackageLoaded) for every package the old
 * generation recorded. Each package is isolated: a failure is logged and that package
 * keeps its old hooks; it never takes the other packages down with it.
 */
internal fun XposedModule.adoptPackagesForReload(
    param: XposedModuleInterface.HotReloadedParam,
    tag: String,
    redispatch: (XposedModuleInterface.PackageLoadedParam) -> Unit,
) {
    val loader = HotReloadClassLoaders.recover(param.oldHookHandles)
    if (loader == null) {
        HookModuleLogger.log(
            this, Log.WARN, tag,
            "Hot reload: no class loader recoverable from the old hooks; old hooks stay active",
        )
        return
    }
    HotReloadPackageTracker.packagesFrom(param.savedInstanceState).forEach { pkg ->
        runCatching {
            redispatch(
                ReloadedPackageParam(
                    packageName = pkg,
                    classLoader = loader,
                    processName = param.processName,
                    firstPackage = pkg == param.processName.substringBefore(':'),
                ),
            )
        }.onFailure { error ->
            HookModuleLogger.log(
                this, Log.ERROR, tag,
                "Hot reload: re-install failed for $pkg; its old hooks stay active", error,
            )
        }
    }
}
