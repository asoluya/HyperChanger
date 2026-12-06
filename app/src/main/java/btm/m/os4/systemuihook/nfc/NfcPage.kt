// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright 2026 btm_m
package btm.m.os4.systemuihook.nfc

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

/** NFC page holding the switches ported from HyperCeiler. */
@Composable
internal fun NfcPage(back: () -> Unit) {
    val context = LocalContext.current
    val service by HookApplication.service.collectAsState()
    val store = remember(context) { NfcSettingsStore(context) }
    var settings by remember { mutableStateOf(store.settings) }

    LaunchedEffect(service) {
        service?.let {
            store.syncRemote(it)
            settings = store.settings
        }
    }

    AppPage(
        tr("NFC 服务", "NFC 服务"),
        back,
        restartScopes = setOf(ScopeApplication.NFC),
    ) { padding, scroll ->
        AppList(padding, scroll, 28) {
            item {
                Card(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp) {
                    NfcFeature.entries.forEach { feature ->
                        SwitchPreference(
                            title = tr(feature.title, feature.title),
                            summary = null,
                            checked = feature in settings,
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
