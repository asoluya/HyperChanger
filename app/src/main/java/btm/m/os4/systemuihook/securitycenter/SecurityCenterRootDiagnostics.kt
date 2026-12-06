// SPDX-License-Identifier: AGPL-3.0-or-later
// Ported from HyperCeiler DisableRootedCheck.java and DisableRootCheck.kt.
// Copyright (C) 2023-2026 HyperCeiler Contributions
// HyperChanger adaptation: target package is com.miui.securitycenter
package btm.m.os4.systemuihook.securitycenter

import android.util.Log
import btm.m.os4.systemuihook.HookModuleLogger
import io.github.libxposed.api.XposedInterface.ExceptionMode
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindClass
import org.luckypray.dexkit.query.FindField
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.matchers.ClassMatcher
import org.luckypray.dexkit.query.matchers.FieldMatcher
import org.luckypray.dexkit.query.matchers.MethodMatcher
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicBoolean

internal const val KEY_SECURITYCENTER_ROOTED_DIAGNOSTICS = "securitycenter_rooted_check_diagnostics"
internal const val KEY_SECURITYCENTER_ROOT_DIAGNOSTICS = "securitycenter_root_check_diagnostics"

/** Strict Kotlin adaptation of HyperCeiler's two original Root-check hooks, scoped to com.miui.securitycenter */
internal object SecurityCenterRootDiagnostics {
    private const val PACKAGE = "com.miui.securitycenter"
    private const val TAG = "HyperChangerAOOptRootHook"

    private val rootedScanStarted = AtomicBoolean(false)
    private val rootScanStarted = AtomicBoolean(false)

    private data class RootedMembers(
        val returnEnvironment: Method,
        val clientApiRequest: Class<*>,
        val environmentPut: Method,
        val riskAppClass: Class<*>,
        val riskAppField: Field,
        val unsetEnvironment: Method,
        val setEnvironmentMethods: List<Method>,
        val checkRootMethods: List<Method>,
    )

    fun inspectRootedCheck(module: XposedModule, param: PackageLoadedParam) {
        if (param.packageName != PACKAGE) return
        runCatching {
            val appInfo = param.applicationInfo
            val loader = param.defaultClassLoader
            val key = SecurityCenterRootDexKitCache.cacheKey(appInfo)
            val cacheFile = SecurityCenterRootDexKitCache.cacheFile(
                appInfo, SecurityCenterRootDexKitCache.ROOTED_FILE_NAME,
            )
            val cached = SecurityCenterRootDexKitCache.read(cacheFile, key)?.let { lines ->
                runCatching { restoreRootedMembers(lines, loader) }.getOrNull()
            }
            if (cached != null) {
                installRootedHooks(module, cached, fromCache = true)
                return@runCatching
            }
            // Cache miss: scan once on a daemon thread so the (1.5-3.5s) DexKit
            // pass never blocks the host process start path, then install.
            if (!rootedScanStarted.compareAndSet(false, true)) return@runCatching
            Thread({
                runCatching {
                    System.loadLibrary("dexkit")
                    val bridge = DexKitBridge.create(appInfo.sourceDir)
                    val members = try {
                        findRootedMembers(bridge, loader)
                    } finally {
                        bridge.close()
                    }
                    SecurityCenterRootDexKitCache.write(cacheFile, key, describeRootedMembers(members))
                    installRootedHooks(module, members, fromCache = false)
                }.onFailure { error ->
                    HookModuleLogger.log(module, Log.ERROR, TAG, "DisableRootedCheck initialization failed for ${param.packageName}", error)
                }
            }, "hc-sc-rooted-dexkit").apply { isDaemon = true }.start()
        }.onFailure { error ->
            HookModuleLogger.log(module, Log.ERROR, TAG, "DisableRootedCheck initialization failed for ${param.packageName}", error)
        }
    }

    fun inspectRootCheck(module: XposedModule, param: PackageLoadedParam) {
        if (param.packageName != PACKAGE) return
        runCatching {
            val appInfo = param.applicationInfo
            val loader = param.defaultClassLoader
            val key = SecurityCenterRootDexKitCache.cacheKey(appInfo)
            val cacheFile = SecurityCenterRootDexKitCache.cacheFile(
                appInfo, SecurityCenterRootDexKitCache.ROOT_FILE_NAME,
            )
            val cached = SecurityCenterRootDexKitCache.read(cacheFile, key)?.let { lines ->
                runCatching { restoreRootCheckMethod(lines, loader) }.getOrNull()
            }
            if (cached != null) {
                installRootCheckHook(module, cached, fromCache = true)
                return@runCatching
            }
            if (!rootScanStarted.compareAndSet(false, true)) return@runCatching
            Thread({
                runCatching {
                    System.loadLibrary("dexkit")
                    val bridge = DexKitBridge.create(appInfo.sourceDir)
                    val method = try {
                        bridge.findMethod(
                            FindMethod.create().matcher(
                                MethodMatcher.create()
                                    .usingEqStrings("key_check_item_root")
                                    .returnType(Boolean::class.javaPrimitiveType!!),
                            ),
                        ).single().getMethodInstance(loader)
                    } finally {
                        bridge.close()
                    }
                    SecurityCenterRootDexKitCache.write(cacheFile, key, listOf(describeMethod(method)))
                    installRootCheckHook(module, method, fromCache = false)
                }.onFailure { error ->
                    HookModuleLogger.log(module, Log.ERROR, TAG, "DisableRootCheck initialization failed for ${param.packageName}", error)
                }
            }, "hc-sc-root-dexkit").apply { isDaemon = true }.start()
        }.onFailure { error ->
            HookModuleLogger.log(module, Log.ERROR, TAG, "DisableRootCheck initialization failed for ${param.packageName}", error)
        }
    }

    private fun installRootedHooks(module: XposedModule, members: RootedMembers, fromCache: Boolean) {
        HookModuleLogger.log(
            module, Log.INFO, TAG,
            "DisableRootedCheck: resolved original member set for $PACKAGE" + if (fromCache) " (cached)" else "",
        )

        module.hook(members.returnEnvironment)
            .setExceptionMode(ExceptionMode.PROTECTIVE)
            .setId("hyperchanger:com.miui.securitycenter:DisableRootedCheck:return-environment")
            .intercept { chain ->
                runCatching {
                    val request = chain.getArg(0)
                    if (request != null && members.clientApiRequest.isInstance(request)) {
                        members.environmentPut.isAccessible = true
                        members.environmentPut.invoke(request)
                        val owner = chain.thisObject
                        members.riskAppField.isAccessible = true
                        val riskApp = members.riskAppField.get(owner)
                        if (riskApp != null) {
                            members.setEnvironmentMethods
                                .filter { it != members.unsetEnvironment }
                                .forEach { method ->
                                    runCatching {
                                        method.isAccessible = true
                                        method.invoke(riskApp, request)
                                    }.onFailure { error ->
                                        HookModuleLogger.log(module, Log.WARN, TAG, "SetEnvironment call failed: ${method.toGenericString()}", error)
                                    }
                                }
                        }
                    }
                }.onFailure { error ->
                    HookModuleLogger.log(module, Log.WARN, TAG, "ReturnEnvironment pre-hook failed; proceeding with original method", error)
                }
                chain.proceed()
            }

        members.checkRootMethods.forEachIndexed { index, method ->
            HookModuleLogger.log(module, Log.INFO, TAG, "DisableRootedCheck: hooking CheckRoot method: $method")
            module.hook(method)
                .setExceptionMode(ExceptionMode.PROTECTIVE)
                .setId("hyperchanger:com.miui.securitycenter:DisableRootedCheck:check-root:$index:${method.name}")
                .intercept {
                    false
                }
        }
        HookModuleLogger.log(module, Log.INFO, TAG, "DisableRootedCheck installed: ${members.checkRootMethods.size} CheckRoot method(s)")
    }

    private fun installRootCheckHook(module: XposedModule, method: Method, fromCache: Boolean) {
        HookModuleLogger.log(
            module, Log.INFO, TAG,
            "DisableRootCheck: resolved original method: ${method.toGenericString()}" + if (fromCache) " (cached)" else "",
        )
        module.hook(method)
            .setExceptionMode(ExceptionMode.PROTECTIVE)
            .setId("hyperchanger:com.miui.securitycenter:DisableRootCheck:${method.declaringClass.name}.${method.name}")
            .intercept {
                false
            }
        HookModuleLogger.log(module, Log.INFO, TAG, "DisableRootCheck installed")
    }

    private fun findRootedMembers(bridge: DexKitBridge, loader: ClassLoader): RootedMembers {
        val returnEnvironment = bridge.findMethod(
            FindMethod.create().matcher(
                MethodMatcher.create().usingStrings("Invalid Task , reason:  [canceled, "),
            ),
        ).single().getMethodInstance(loader)

        val clientApiRequestData = bridge.findClass(
            FindClass.create().matcher(ClassMatcher.create().usingStrings("ClientApiRequest")),
        ).single()
        val clientApiRequestClass = clientApiRequestData.getInstance(loader)

        val environmentPut = bridge.findMethod(
            FindMethod.create().matcher(
                MethodMatcher.create()
                    .declaredClass(clientApiRequestClass)
                    .returnType(Boolean::class.javaPrimitiveType!!),
            ),
        ).single().getMethodInstance(loader)

        val riskAppClass = bridge.findClass(
            FindClass.create().matcher(ClassMatcher.create().usingStrings("RiskAppManager")),
        ).single().getInstance(loader)

        val riskAppField = bridge.findField(
            FindField.create().matcher(
                FieldMatcher.create()
                    .type(riskAppClass)
                    .modifiers(Modifier.PRIVATE),
            ),
        ).single().getFieldInstance(loader)

        val unsetEnvironment = bridge.findMethod(
            FindMethod.create().matcher(MethodMatcher.create().usingStrings("RiskAppManager")),
        ).single().getMethodInstance(loader)

        val setEnvironmentMethods = bridge.findMethod(
            FindMethod.create().matcher(
                MethodMatcher.create()
                    .returnType(Void.TYPE)
                    .paramTypes(clientApiRequestClass)
                    .declaredClass(riskAppClass),
            ),
        ).map { it.getMethodInstance(loader) }

        val checkRootMethods = bridge.findMethod(
            FindMethod.create().matcher(
                MethodMatcher.create()
                    .usingStrings("/system/bin/")
                    .returnType(Boolean::class.javaPrimitiveType!!),
            ),
        ).map { it.getMethodInstance(loader) }

        return RootedMembers(
            returnEnvironment = returnEnvironment,
            clientApiRequest = clientApiRequestClass,
            environmentPut = environmentPut,
            riskAppClass = riskAppClass,
            riskAppField = riskAppField,
            unsetEnvironment = unsetEnvironment,
            setEnvironmentMethods = setEnvironmentMethods,
            checkRootMethods = checkRootMethods,
        )
    }

    // ---- DexKit resolution cache: member <-> descriptor lines ----
    // Line formats: M|<declaring class>|<method>|<param type,...>
    //               C|<class>
    //               F|<declaring class>|<field>
    //               L|<count>  (introduces a method list)

    private fun describeMethod(method: Method): String =
        "M|${method.declaringClass.name}|${method.name}|" +
            method.parameterTypes.joinToString(",") { it.name }

    private fun describeRootedMembers(members: RootedMembers): List<String> {
        val lines = mutableListOf<String>()
        lines += describeMethod(members.returnEnvironment)
        lines += "C|${members.clientApiRequest.name}"
        lines += describeMethod(members.environmentPut)
        lines += "C|${members.riskAppClass.name}"
        lines += "F|${members.riskAppField.declaringClass.name}|${members.riskAppField.name}"
        lines += describeMethod(members.unsetEnvironment)
        lines += "L|${members.setEnvironmentMethods.size}"
        members.setEnvironmentMethods.forEach { lines += describeMethod(it) }
        lines += "L|${members.checkRootMethods.size}"
        members.checkRootMethods.forEach { lines += describeMethod(it) }
        return lines
    }

    private fun restoreRootedMembers(lines: List<String>, loader: ClassLoader): RootedMembers {
        var index = 0
        fun next(): String = lines.getOrNull(index++) ?: error("truncated root diagnostics cache")
        fun method(): Method = parseMethod(next(), loader)
        fun clazz(): Class<*> {
            val parts = next().split('|')
            require(parts.size == 2 && parts[0] == "C") { "bad class line" }
            return loader.loadClass(parts[1])
        }
        fun methodList(): List<Method> {
            val parts = next().split('|')
            require(parts.size == 2 && parts[0] == "L") { "bad list line" }
            val count = parts[1].toInt()
            return List(count) { method() }
        }

        val returnEnvironment = method()
        val clientApiRequest = clazz()
        val environmentPut = method()
        val riskAppClass = clazz()
        val fieldParts = next().split('|')
        require(fieldParts.size == 3 && fieldParts[0] == "F") { "bad field line" }
        val riskAppField = loader.loadClass(fieldParts[1]).getDeclaredField(fieldParts[2])
        val unsetEnvironment = method()
        val setEnvironmentMethods = methodList()
        val checkRootMethods = methodList()
        require(index == lines.size) { "trailing root diagnostics cache lines" }

        // Validate against the original DexKit query constraints; any drift
        // means the cache is stale in shape and must be re-resolved.
        require(environmentPut.declaringClass == clientApiRequest) { "environmentPut owner drift" }
        require(environmentPut.returnType == Boolean::class.javaPrimitiveType) { "environmentPut type drift" }
        require(riskAppField.type == riskAppClass) { "riskAppField type drift" }
        require(Modifier.isPrivate(riskAppField.modifiers)) { "riskAppField modifier drift" }
        require(
            setEnvironmentMethods.all {
                it.declaringClass == riskAppClass && it.returnType == Void.TYPE &&
                    it.parameterTypes.contentEquals(arrayOf(clientApiRequest))
            },
        ) { "setEnvironment shape drift" }
        require(checkRootMethods.all { it.returnType == Boolean::class.javaPrimitiveType }) { "checkRoot type drift" }

        return RootedMembers(
            returnEnvironment = returnEnvironment,
            clientApiRequest = clientApiRequest,
            environmentPut = environmentPut,
            riskAppClass = riskAppClass,
            riskAppField = riskAppField,
            unsetEnvironment = unsetEnvironment,
            setEnvironmentMethods = setEnvironmentMethods,
            checkRootMethods = checkRootMethods,
        )
    }

    private fun restoreRootCheckMethod(lines: List<String>, loader: ClassLoader): Method {
        require(lines.size == 1) { "bad root check cache" }
        val method = parseMethod(lines[0], loader)
        require(method.returnType == Boolean::class.javaPrimitiveType) { "root check type drift" }
        return method
    }

    private fun parseMethod(line: String, loader: ClassLoader): Method {
        val parts = line.split('|')
        require(parts.size == 4 && parts[0] == "M") { "bad method line" }
        val owner = loader.loadClass(parts[1])
        val params = if (parts[3].isEmpty()) {
            emptyArray<Class<*>>()
        } else {
            parts[3].split(',').map { resolveType(it, loader) }.toTypedArray()
        }
        return owner.getDeclaredMethod(parts[2], *params)
    }

    private fun resolveType(name: String, loader: ClassLoader): Class<*> = when (name) {
        "boolean" -> Boolean::class.javaPrimitiveType!!
        "byte" -> Byte::class.javaPrimitiveType!!
        "char" -> Char::class.javaPrimitiveType!!
        "short" -> Short::class.javaPrimitiveType!!
        "int" -> Int::class.javaPrimitiveType!!
        "long" -> Long::class.javaPrimitiveType!!
        "float" -> Float::class.javaPrimitiveType!!
        "double" -> Double::class.javaPrimitiveType!!
        "void" -> Void.TYPE
        else -> loader.loadClass(name)
    }
}
