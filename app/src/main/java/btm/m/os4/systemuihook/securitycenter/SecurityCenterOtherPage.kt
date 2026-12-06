// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright 2026 btm_m
package btm.m.os4.systemuihook.securitycenter

import androidx.compose.foundation.layout.fillMaxWidth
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
import btm.m.os4.systemuihook.ScopeApplication
import btm.m.os4.systemuihook.tr
import btm.m.os4.systemuihook.SeamlessCard as Card
import btm.m.os4.systemuihook.InterfaceSwitchPreference as SwitchPreference

/**
 * Security Center page holding the switches ported from HyperCeiler. The "direct" countdown
 * variant only takes effect together with its parent switch, mirroring the original
 * preference dependency.
 */
@Composable
internal fun SecurityCenterOtherPage(back: () -> Unit) {
    val context = LocalContext.current
    val service by HookApplication.service.collectAsState()
    val store = remember(context) { SecurityCenterOtherSettingsStore(context) }
    var settings by remember { mutableStateOf(store.settings) }

    LaunchedEffect(service) {
        service?.let {
            store.syncRemote(it)
            settings = store.settings
        }
    }

    AppPage(
        tr("手机管家", "手机管家"),
        back,
        restartScopes = setOf(ScopeApplication.SECURITY_CENTER),
    ) { padding, scroll ->
        AppList(padding, scroll, 28) {
            item {
                Card(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp) {
                    SecurityCenterOtherFeature.entries.forEach { feature ->
                        SwitchPreference(
                            title = tr(feature.title, feature.title),
                            summary = feature.summary?.let { tr(it, it) },
                            checked = feature in settings,
                            enabled = feature != SecurityCenterOtherFeature.SKIP_COUNT_DOWN_LIMIT_DIRECT ||
                                SecurityCenterOtherFeature.SKIP_COUNT_DOWN_LIMIT in settings,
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
