// SPDX-License-Identifier: AGPL-3.0-or-later
// Page ported from HyperCeiler's "Package manager service" (CorePatch) settings
// (AGPL-3.0-or-later). Copyright (C) 2023-2026 HyperCeiler Contributions
package btm.m.os4.systemuihook.framework

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import btm.m.os4.systemuihook.AppList
import btm.m.os4.systemuihook.AppPage
import btm.m.os4.systemuihook.HookApplication
import btm.m.os4.systemuihook.tr
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import btm.m.os4.systemuihook.SeamlessCard as Card
import btm.m.os4.systemuihook.InterfaceSwitchPreference as SwitchPreference

private val REGULAR_FEATURES = listOf(
    CorePatchFeature.ENABLE,
    CorePatchFeature.DOWNGRADE,
    CorePatchFeature.AUTH_CREAK,
    CorePatchFeature.DISABLE_INTEGRITY,
    CorePatchFeature.SHARED_USER,
    CorePatchFeature.DIGEST_CREAK,
    CorePatchFeature.EXACT_SIGNATURE_CHECK,
    CorePatchFeature.USE_PRE_SIGNATURE,
)

private val EXTENDED_FEATURES = listOf(
    CorePatchFeature.DISABLE_LOW_API_CHECK,
    CorePatchFeature.DISABLE_PERSISTENT,
    CorePatchFeature.DISABLE_VERIFICATION_AGENT,
    CorePatchFeature.BYPASS_ISOLATION_VIOLATION,
    CorePatchFeature.ALLOW_UPDATE_SYSTEM_APP,
    CorePatchFeature.UNLOSS_FINGERPRINT,
)

/**
 * Package manager service page holding the CorePatch switches ported from HyperCeiler.
 * The regular switches only take effect together with the master switch, mirroring the
 * original gating; the shared-user switch additionally depends on the package-manager
 * signature switch, as declared by the original preference dependency.
 */
@Composable
internal fun CorePatchPage(back: () -> Unit) {
    val context = LocalContext.current
    val service by HookApplication.service.collectAsState()
    val store = remember(context) { CorePatchSettingsStore(context) }
    var settings by remember { mutableStateOf(store.settings) }

    LaunchedEffect(service) {
        service?.let {
            store.syncRemote(it)
            settings = store.settings
        }
    }

    fun switchEnabled(feature: CorePatchFeature): Boolean = when (feature) {
        CorePatchFeature.ENABLE -> true
        CorePatchFeature.SHARED_USER ->
            settings.masterEnabled && CorePatchFeature.AUTH_CREAK in settings
        CorePatchFeature.USE_PRE_SIGNATURE ->
            settings.masterEnabled && CorePatchFeature.DIGEST_CREAK in settings
        in REGULAR_FEATURES -> settings.masterEnabled
        else -> true
    }

    AppPage(tr("包管理服务", "包管理服务"), back) { padding, scroll ->
        AppList(padding, scroll, 28) {
            item {
                Text(
                    tr(CORE_PATCH_TIP, CORE_PATCH_TIP),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                )
            }
            item {
                Card(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp) {
                    REGULAR_FEATURES.forEach { feature ->
                        SwitchPreference(
                            title = tr(feature.title, feature.title),
                            summary = feature.summary?.let { tr(it, it) },
                            checked = feature in settings,
                            enabled = switchEnabled(feature),
                            onCheckedChange = { value ->
                                store.update(service, feature, value)
                                settings = store.settings
                            },
                        )
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp) {
                    EXTENDED_FEATURES.forEach { feature ->
                        SwitchPreference(
                            title = tr(feature.title, feature.title),
                            summary = feature.summary?.let { tr(it, it) },
                            checked = feature in settings,
                            enabled = switchEnabled(feature),
                            onCheckedChange = { value ->
                                store.update(service, feature, value)
                                settings = store.settings
                            },
                        )
                    }
                }
            }
        }
    }
}
