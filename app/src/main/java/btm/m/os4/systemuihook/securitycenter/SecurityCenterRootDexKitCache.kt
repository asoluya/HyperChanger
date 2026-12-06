// SPDX-License-Identifier: AGPL-3.0-or-later
// On-disk cache for the DexKit member resolutions of SecurityCenterRootDiagnostics.
// Mirrors the HyperCeiler DexKitCacheManager semantics (resolve once per target
// app version, restore by reflection afterwards) following the in-repo pattern
// of SettingsTitleBarBlurHooks: the payload lives in the target app's own
// device-protected cache directory and is keyed by the target APK identity.
package btm.m.os4.systemuihook.securitycenter

import android.content.pm.ApplicationInfo
import android.os.Process
import java.io.File

internal object SecurityCenterRootDexKitCache {
    const val ROOTED_FILE_NAME = "hyperchanger_sc_rooted_dexkit.cache"
    const val ROOT_FILE_NAME = "hyperchanger_sc_root_dexkit.cache"

    private const val PACKAGE = "com.miui.securitycenter"

    fun cacheFile(appInfo: ApplicationInfo, fileName: String): File? {
        val base = appInfo.deviceProtectedDataDir?.takeIf { it.isNotEmpty() }
            ?: appInfo.dataDir?.takeIf { it.isNotEmpty() }
            ?: return null
        return File(File(base, "cache"), fileName)
    }

    /**
     * Identity of the installed Security Center APK. Primary key is its
     * versionCode + lastUpdateTime (via the package manager service, no
     * Context needed); if that is unavailable, fall back to the APK file
     * fingerprint used elsewhere in this codebase. Any app update changes
     * the key and invalidates the cache.
     */
    fun cacheKey(appInfo: ApplicationInfo): String {
        runCatching {
            val activityThread = Class.forName("android.app.ActivityThread")
            val packageManager = activityThread.getMethod("currentPackageManager").invoke(null)
                ?: error("IPackageManager unavailable")
            val userId = Process.myUid() / 100000
            val method = packageManager.javaClass.methods.firstOrNull { candidate ->
                candidate.name == "getPackageInfo" && candidate.parameterTypes.size == 3
            } ?: error("IPackageManager.getPackageInfo unavailable")
            val info = if (method.parameterTypes[1] == Long::class.javaPrimitiveType) {
                method.invoke(packageManager, PACKAGE, 0L, userId)
            } else {
                method.invoke(packageManager, PACKAGE, 0, userId)
            } ?: error("PackageInfo unavailable")
            val versionCode = info.javaClass.getField("longVersionCode").getLong(info)
            val lastUpdateTime = info.javaClass.getField("lastUpdateTime").getLong(info)
            return "vc=$versionCode|lut=$lastUpdateTime"
        }
        val apk = File(appInfo.sourceDir)
        return "apk|${appInfo.sourceDir}|${apk.length()}|${apk.lastModified()}"
    }

    /** Returns the payload lines when [cacheFile] exists and its first line equals [key]. */
    fun read(cacheFile: File?, key: String): List<String>? {
        if (cacheFile == null || !cacheFile.isFile) return null
        return runCatching {
            val lines = cacheFile.readLines()
            if (lines.size < 2 || lines[0] != key) return null
            lines.drop(1)
        }.getOrNull()
    }

    fun write(cacheFile: File?, key: String, payload: List<String>) {
        if (cacheFile == null) return
        runCatching {
            cacheFile.parentFile?.mkdirs()
            val text = buildString {
                append(key).append('\n')
                payload.forEach { append(it).append('\n') }
            }
            val temp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
            temp.writeText(text)
            if (!temp.renameTo(cacheFile)) {
                cacheFile.writeText(text)
                temp.delete()
            }
        }
    }
}
