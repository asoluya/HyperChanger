// SPDX-License-Identifier: AGPL-3.0-or-later
// Ported from InxLocker (GPL-3.0-or-later): IntentAnalyzer, IntentRedirector,
// ComponentResolver and IntentSnapshot.
// Copyright (C) Chimioo and contributors
// HyperChanger adaptation: the analyzer and redirector read an InstallerSettings snapshot
// (taken live from the shared remote preferences at hook time) instead of InxLocker's
// PrefsProvider cache. Decision and mutation logic is unchanged.
@file:Suppress("DEPRECATION")

package btm.m.os4.systemuihook.installer

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

internal object InstallerIntentAnalyzer {
    private const val ACTION_CONFIRM_INSTALL = "android.content.pm.action.CONFIRM_INSTALL"
    private const val ACTION_CONFIRM_PERMISSIONS = "android.content.pm.action.CONFIRM_PERMISSIONS"

    /** Reason-coded outcome of [evaluate]; [shouldRedirect] is exactly `this == REDIRECT`. */
    enum class Decision {
        REDIRECT,
        ACTION_NOT_ALLOWED,
        NO_INSTALL_SIGNATURE,
        COMPONENT_NOT_FORCED,
        UNINSTALL_NOT_INTERCEPTED,
        SESSION_NOT_INTERCEPTED,
        EVALUATION_ERROR,
    }

    fun isAllowedAction(action: String?): Boolean = action in allowedActions

    fun evaluate(intent: Intent, settings: InstallerSettings): Decision = runCatching {
        if (intent.action !in allowedActions) return@runCatching Decision.ACTION_NOT_ALLOWED

        val forcedComponentPackages = settings.forcedInstallerComponents
            .mapNotNull {
                it.substringBefore('/', missingDelimiterValue = "").takeIf { pkg -> pkg.isNotBlank() }
            }
            .toSet()

        val hasSignature = mimeTypeFromIntent(intent) || hasValidAction(intent) ||
            mimeTypeFromData(intent)
        if (!hasSignature) return@runCatching Decision.NO_INSTALL_SIGNATURE
        if (hasSpecificComponent(intent) &&
            intent.component?.packageName !in forcedComponentPackages
        ) {
            return@runCatching Decision.COMPONENT_NOT_FORCED
        }

        when (intent.action) {
            Intent.ACTION_DELETE,
            Intent.ACTION_UNINSTALL_PACKAGE ->
                if (settings.interceptUninstall) Decision.REDIRECT
                else Decision.UNINSTALL_NOT_INTERCEPTED

            ACTION_CONFIRM_INSTALL,
            ACTION_CONFIRM_PERMISSIONS ->
                if (settings.interceptSessionInstall) Decision.REDIRECT
                else Decision.SESSION_NOT_INTERCEPTED

            else -> Decision.REDIRECT
        }
    }.getOrDefault(Decision.EVALUATION_ERROR)

    fun shouldRedirect(intent: Intent, settings: InstallerSettings): Boolean =
        evaluate(intent, settings) == Decision.REDIRECT

    fun formatExtras(intent: Intent): String {
        return intent.extras?.let { bundle ->
            if (bundle.isEmpty) "{}"
            else bundle.keySet().joinToString(", ", "{", "}") { key ->
                "$key=${bundle.get(key)}"
            }
        } ?: "null"
    }

    private fun hasValidAction(intent: Intent): Boolean {
        return intent.action in listOf(
            Intent.ACTION_INSTALL_PACKAGE,
            ACTION_CONFIRM_INSTALL,
            ACTION_CONFIRM_PERMISSIONS,
            Intent.ACTION_UNINSTALL_PACKAGE,
            Intent.ACTION_DELETE,
        )
    }

    private fun mimeTypeFromIntent(intent: Intent): Boolean {
        return intent.type == "application/vnd.android.package-archive"
    }

    // String-based data analysis, as in the original: an apk-like file/content URI counts
    // as an install request even when the intent carries no MIME type.
    private fun mimeTypeFromData(intent: Intent): Boolean {
        val uri = intent.data?.toString().orEmpty()
        return hasApkFileExtension(uri) &&
            (uri.startsWith("file://") || uri.startsWith("content://"))
    }

    private fun hasApkFileExtension(uri: String): Boolean {
        val ext = uri.lowercase()
        return listOf(".apk", ".apks", ".apk.1").any { ext.endsWith(it) }
    }

    private fun hasSpecificComponent(intent: Intent): Boolean {
        return intent.component != null
    }

    private val allowedActions = listOf(
        Intent.ACTION_VIEW,
        Intent.ACTION_INSTALL_PACKAGE,
        ACTION_CONFIRM_INSTALL,
        ACTION_CONFIRM_PERMISSIONS,
        Intent.ACTION_UNINSTALL_PACKAGE,
        Intent.ACTION_DELETE,
    )
}

internal object InstallerRedirector {
    private const val TAG = "HyperChangerInstaller"
    private const val ACTION_INSTALL_PACKAGE = "android.intent.action.INSTALL_PACKAGE"

    fun redirect(
        intent: Intent,
        settings: InstallerSettings,
        logger: (String) -> Unit = {},
    ) {
        try {
            applyRedirection(intent, settings, logger)
            logRedirection(intent, logger)
        } catch (e: Exception) {
            logger("Redirect intent error: ${e.message}")
        }
    }

    private fun getTargetPackageForIntent(intent: Intent, settings: InstallerSettings): String? {
        val isUninstall = intent.action == Intent.ACTION_DELETE ||
            intent.action == Intent.ACTION_UNINSTALL_PACKAGE
        return if (isUninstall) {
            if (settings.followUninstallWithInstaller) settings.selectedInstallerPackage
            else settings.selectedUninstallerPackage
        } else {
            settings.selectedInstallerPackage
        }
    }

    private fun getForcedComponentForPackage(
        settings: InstallerSettings,
        packageName: String,
    ): ComponentName? {
        val entry = settings.forcedInstallerComponents
            .firstOrNull { it.startsWith("$packageName/") } ?: return null
        val className = entry.substringAfter('/', "")
        if (className.isBlank()) return null
        return ComponentName(packageName, className)
    }

    private fun applyRedirection(
        intent: Intent,
        settings: InstallerSettings,
        logger: (String) -> Unit,
    ) {
        val isUninstall = intent.action == Intent.ACTION_DELETE ||
            intent.action == Intent.ACTION_UNINSTALL_PACKAGE
        val targetPackage = getTargetPackageForIntent(intent, settings)
        // Normalize the action first: INSTALL_PACKAGE becomes VIEW, and the component
        // resolution below must match against the final action.
        normalizeAction(intent, logger)

        if (!targetPackage.isNullOrBlank()) {
            if (isUninstall) {
                intent.component = null
                intent.setPackage(targetPackage)
            } else {
                val forcedComponent = getForcedComponentForPackage(settings, targetPackage)
                if (forcedComponent != null) {
                    intent.component = forcedComponent
                    intent.`package` = null
                } else {
                    // Keep the original package-only behavior first; if the system would hand
                    // the intent to a third-party resolver (HarmonyOS/EMUI HwResolverActivity
                    // ignores the package), fall back to an explicit component.
                    intent.component = null
                    intent.setPackage(targetPackage)
                    val explicitComponent =
                        InstallerComponentResolver.resolveExplicitComponent(intent, targetPackage)
                    if (explicitComponent != null) {
                        intent.component = explicitComponent
                        intent.`package` = null
                        logger("Using explicit component to bypass resolver hijack: $explicitComponent")
                    }
                }
            }
            intent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } else {
            if (isUninstall) {
                intent.component = null
                intent.`package` = null
            }
        }
    }

    private fun normalizeAction(intent: Intent, logger: (String) -> Unit) {
        when {
            intent.action == ACTION_INSTALL_PACKAGE -> intent.action = Intent.ACTION_VIEW
            intent.action == Intent.ACTION_DELETE ||
                intent.action == Intent.ACTION_UNINSTALL_PACKAGE -> {
                logger("Intercept uninstall intent, redirecting to specified installer")
            }

            intent.action.isNullOrEmpty() -> intent.action = Intent.ACTION_VIEW
        }
    }

    private fun logRedirection(current: Intent, logger: (String) -> Unit) {
        logger("Intent redirection:")
        logger("- Target package: ${current.`package` ?: "<system default>"}")
        logger("- Target component: ${current.component ?: "<none>"}")
        logger("- Intent action: ${current.action}")
        logger("- Intent extras: ${InstallerIntentAnalyzer.formatExtras(current)}")
    }
}

/**
 * Some OEM ROMs (known: HarmonyOS / EMUI) hand install intents to their own resolver
 * activity even when the intent already names a package, swallowing the redirection.
 * This resolver mirrors InxLocker's ComponentResolver: if the system resolution lands on
 * such a hijacking resolver, it picks the target package's real install activity from the
 * package manager and lets the caller dispatch an explicit component instead.
 */
internal object InstallerComponentResolver {
    private const val TAG = "HyperChangerInstallerResolver"
    private const val CACHE_TTL_MS = 60_000L
    private const val CACHE_MAX_SIZE = 128

    private const val MATCH_FLAGS = PackageManager.MATCH_ALL or PackageManager.MATCH_DEFAULT_ONLY

    /** A candidate must reach this score before an explicit component is dispatched. */
    private const val CONFIDENT_SCORE = 50

    /** Class-name fragments that usually mark unrelated "can also open apk" screens. */
    private val negativeHints = listOf(
        "scanner", "viewer", "explorer", "details", "manifest", "share",
        "settings", "about", "help", "shortcut", "editor", "picker",
    )

    private data class CacheEntry(val component: ComponentName?, val timestamp: Long)

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    private var packageManager: PackageManager? = null
    private var packageManagerLoaded = false

    /**
     * @return the explicit component to dispatch, or null to keep package-only behavior.
     */
    fun resolveExplicitComponent(intent: Intent, targetPackage: String): ComponentName? {
        val pm = obtainPackageManager() ?: return null
        val key = cacheKey(intent, targetPackage)

        cache[key]?.let { entry ->
            if (SystemClock.elapsedRealtime() - entry.timestamp < CACHE_TTL_MS) {
                entry.component?.let {
                    Log.i(TAG, "Resolved $targetPackage -> $it (cached)")
                }
                return entry.component
            }
            cache.remove(key)
        }

        val component = try {
            doResolve(pm, intent, targetPackage)
        } catch (t: Throwable) {
            Log.w(TAG, "Resolve component for $targetPackage failed: ${t.message}")
            null
        }

        if (cache.size >= CACHE_MAX_SIZE) cache.clear()
        cache[key] = CacheEntry(component, SystemClock.elapsedRealtime())
        return component
    }

    fun invalidate() {
        cache.clear()
    }

    private fun doResolve(
        pm: PackageManager,
        intent: Intent,
        targetPackage: String,
    ): ComponentName? {
        val probe = Intent(intent).apply {
            component = null
            `package` = targetPackage
            // Resolution does not need launch flags, and MATCH_EXTERNAL style flags would
            // disturb the candidate set.
            flags = flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        val resolved = runCatching { pm.resolveActivity(probe, MATCH_FLAGS) }.getOrNull()
        val resolvedPackage = resolved?.activityInfo?.packageName
        if (resolved == null || resolvedPackage == targetPackage) {
            // Nothing would launch anyway, or the system resolves straight to the target:
            // the ROM behaves normally, keep the original behavior.
            return null
        }
        if (!isHijackingResolver(resolved)) {
            // Only take over when an OEM resolver hijacks the intent (known: HarmonyOS/EMUI
            // HwResolverActivity). In other cases (e.g. AOSP's ResolverActivity when the
            // target package has several install entries) the user keeps the choice.
            Log.i(
                TAG,
                "System resolved $probe to $resolvedPackage/${resolved.activityInfo?.name}, " +
                    "keep package-only behavior",
            )
            return null
        }

        Log.i(
            TAG,
            "System resolved $probe to " +
                "${resolved.activityInfo?.let { "${it.packageName}/${it.name}" }}, " +
                "falling back to explicit component for $targetPackage",
        )

        val candidates = runCatching { pm.queryIntentActivities(probe, MATCH_FLAGS) }
            .getOrNull()
            .orEmpty()
            .filter { info ->
                info.activityInfo != null &&
                    info.activityInfo.packageName == targetPackage &&
                    info.activityInfo.exported
            }

        if (candidates.isEmpty()) {
            Log.i(TAG, "No exported activity in $targetPackage for $probe")
            return null
        }

        val best = candidates.sortedWith(
            compareByDescending<android.content.pm.ResolveInfo> { score(it.activityInfo.name) }
                .thenByDescending { it.priority }
                .thenBy { it.activityInfo.name },
        ).first()
        val bestScore = score(best.activityInfo.name)
        if (bestScore < CONFIDENT_SCORE && candidates.size > 1) {
            // No candidate is confidently the install entry; do not pick one for the user.
            Log.i(
                TAG,
                "No confident install activity in $targetPackage " +
                    "(best=${best.activityInfo.name}, score=$bestScore)",
            )
            return null
        }

        Log.i(
            TAG,
            "Pick ${best.activityInfo.packageName}/${best.activityInfo.name} " +
                "(score=$bestScore) from ${candidates.size} candidate(s)",
        )

        return ComponentName(best.activityInfo.packageName, best.activityInfo.name)
    }

    /**
     * HarmonyOS / EMUI rewires install intents to com.huawei's HwResolverActivity even when
     * the intent already specifies a package (the PMS resolve side is rewritten while the
     * query side stays intact).
     */
    private fun isHijackingResolver(info: android.content.pm.ResolveInfo): Boolean {
        val className = info.activityInfo?.name.orEmpty()
        return className.contains("HwResolverActivity", ignoreCase = true)
    }

    private fun score(className: String): Int {
        val simple = className.substringAfterLast('.').lowercase()
        var score = 0
        if (simple.contains("packageinstaller")) score += 100
        if (simple.contains("install")) score += 50
        if (simple.contains("intercept")) score += 20
        if (negativeHints.any { simple.contains(it) }) score -= 100
        return score
    }

    private fun cacheKey(intent: Intent, targetPackage: String): String {
        val categories = intent.categories?.sorted()?.joinToString(",").orEmpty()
        return listOf(
            targetPackage,
            intent.action.orEmpty(),
            intent.type.orEmpty(),
            intent.data?.scheme.orEmpty(),
            categories,
        ).joinToString("|")
    }

    /**
     * Finds a usable PackageManager in both system_server and app processes. Hidden APIs
     * are reached by reflection; failure returns null and the caller keeps the original
     * behavior.
     */
    @SuppressLint("PrivateApi")
    private fun obtainPackageManager(): PackageManager? {
        packageManager?.let { return it }
        if (packageManagerLoaded) return packageManager
        packageManagerLoaded = true

        val pm = runCatching {
            val activityThreadClass = Class.forName("android.app.ActivityThread")
            val current = activityThreadClass.getMethod("currentActivityThread").invoke(null)
                ?: return@runCatching null
            val context = activityThreadClass.getMethod("getSystemContext").invoke(current) as? Context
                ?: return@runCatching null
            context.packageManager
        }.getOrNull()

        if (pm != null) {
            Log.i(TAG, "PackageManager ready: $pm")
            packageManager = pm
        } else {
            Log.w(TAG, "PackageManager unavailable, redirect will keep package-only behavior")
        }
        return pm
    }
}
