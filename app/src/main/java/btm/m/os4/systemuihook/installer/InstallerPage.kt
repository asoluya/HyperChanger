// SPDX-License-Identifier: AGPL-3.0-or-later
// Page ported from InxLocker's settings UI (GPL-3.0-or-later).
// Copyright (C) Chimioo and contributors
// HyperChanger adaptation: the page is a top-level "安装器" category built from
// HyperChanger's own page components. The installer/uninstaller pickers keep InxLocker's
// semantics: tap selects, long-press toggles the forced component for that list entry.
// Hiding the launcher icon is not duplicated here; HyperChanger already provides it in
// the module settings.
package btm.m.os4.systemuihook.installer

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import btm.m.os4.systemuihook.AppList
import btm.m.os4.systemuihook.AppPage
import btm.m.os4.systemuihook.HookApplication
import btm.m.os4.systemuihook.SharedViewArrowPreference
import btm.m.os4.systemuihook.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import btm.m.os4.systemuihook.SeamlessCard as Card
import btm.m.os4.systemuihook.InterfaceSwitchPreference as SwitchPreference

private const val INSTALLER_TIP =
    "安装重定向对系统框架与已勾选作用域的应用生效：在 LSPosed 中为系统框架和需要拦截的应用勾选本模块。选择默认安装器后，系统会优先使用该应用安装 APK；长按列表中的安装器可开启强制组件调用。"

private const val INSTALLER_INSTRUCTIONS =
    "确保模块已在 Xposed 框架中激活\n" +
        "选择默认安装器后，系统会优先使用该应用安装 APK\n" +
        "开启拦截卸载后，卸载操作会重定向到指定安装器\n" +
        "开启拦截会话安装后，CONFIRM_INSTALL 请求会被重定向"

internal data class InstallerAppEntry(
    val label: String,
    val packageName: String,
    val activityName: String,
)

private enum class InstallerPickerKind { INSTALLER, UNINSTALLER }

private fun queryInstallerApps(packageManager: PackageManager): List<InstallerAppEntry> =
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType("content://nya.apk".toUri(), "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        packageManager.queryIntentActivities(
            intent,
            PackageManager.MATCH_ALL or PackageManager.MATCH_DEFAULT_ONLY,
        ).filter { it.activityInfo.exported }.map { resolveInfo ->
            InstallerAppEntry(
                label = resolveInfo.loadLabel(packageManager).toString(),
                packageName = resolveInfo.activityInfo.packageName,
                activityName = resolveInfo.activityInfo.name,
            )
        }.sortedBy { it.label }
    }.getOrDefault(emptyList())

private fun queryUninstallerApps(packageManager: PackageManager): List<InstallerAppEntry> =
    runCatching {
        val intent = Intent(Intent.ACTION_DELETE).apply {
            data = "package:meow".toUri()
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        packageManager.queryIntentActivities(
            intent,
            PackageManager.MATCH_ALL or PackageManager.MATCH_DEFAULT_ONLY,
        ).filter { it.activityInfo.exported }.map { resolveInfo ->
            InstallerAppEntry(
                label = resolveInfo.loadLabel(packageManager).toString(),
                packageName = resolveInfo.activityInfo.packageName,
                activityName = resolveInfo.activityInfo.name,
            )
        }.distinctBy { it.packageName }.sortedBy { it.label }
    }.getOrDefault(emptyList())

@Composable
internal fun InstallerPage(back: () -> Unit) {
    val context = LocalContext.current
    val service by HookApplication.service.collectAsState()
    val store = remember(context) { InstallerSettingsStore(context) }
    var settings by remember { mutableStateOf(store.settings) }

    LaunchedEffect(service) {
        service?.let {
            store.syncRemote(it)
            settings = store.settings
        }
    }

    fun update(transform: (InstallerSettings) -> InstallerSettings) {
        store.update(service, transform)
        settings = store.settings
    }

    val packageManager = context.packageManager
    var installerApps by remember { mutableStateOf<List<InstallerAppEntry>>(emptyList()) }
    var uninstallerApps by remember { mutableStateOf<List<InstallerAppEntry>>(emptyList()) }
    LaunchedEffect(Unit) {
        installerApps = withContext(Dispatchers.IO) { queryInstallerApps(packageManager) }
        uninstallerApps = withContext(Dispatchers.IO) { queryUninstallerApps(packageManager) }
    }

    var picker by remember { mutableStateOf<InstallerPickerKind?>(null) }
    val selectedInstaller = installerApps.firstOrNull {
        it.packageName == settings.selectedInstallerPackage
    }
    val selectedUninstaller = uninstallerApps.firstOrNull {
        it.packageName == settings.selectedUninstallerPackage
    }

    AppPage(tr("安装器", "安装器"), back) { padding, scroll ->
        AppList(padding, scroll, 28) {
            when (picker) {
                InstallerPickerKind.INSTALLER -> item {
                    InstallerPickerCard(
                        title = tr("选择默认安装器", "选择默认安装器"),
                        apps = installerApps,
                        packageManager = packageManager,
                        selectedPackage = settings.selectedInstallerPackage,
                        forcedComponents = settings.forcedInstallerComponents,
                        defaultSummary = tr("使用系统默认安装器", "使用系统默认安装器"),
                        onSelect = { packageName ->
                            update { it.copy(selectedInstallerPackage = packageName) }
                            InstallerComponentResolver.invalidate()
                            picker = null
                        },
                        onToggleForce = { entry ->
                            val key = "${entry.packageName}/${entry.activityName}"
                            update {
                                it.copy(
                                    forcedInstallerComponents =
                                        it.forcedInstallerComponents.toMutableSet().apply {
                                            if (!add(key)) remove(key)
                                        },
                                )
                            }
                            InstallerComponentResolver.invalidate()
                        },
                    )
                }

                InstallerPickerKind.UNINSTALLER -> item {
                    InstallerPickerCard(
                        title = tr("选择默认卸载器", "选择默认卸载器"),
                        apps = uninstallerApps,
                        packageManager = packageManager,
                        selectedPackage = settings.selectedUninstallerPackage,
                        forcedComponents = emptySet(),
                        defaultSummary = tr("跟随系统卸载器", "跟随系统卸载器"),
                        onSelect = { packageName ->
                            update { it.copy(selectedUninstallerPackage = packageName) }
                            picker = null
                        },
                        onToggleForce = null,
                    )
                }

                null -> {
                    item {
                        Text(
                            tr(INSTALLER_TIP, INSTALLER_TIP),
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                        )
                    }
                    item {
                        Card(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp) {
                            SharedViewArrowPreference(
                                title = selectedInstaller?.label ?: tr("系统默认", "系统默认"),
                                summary = selectedInstaller?.packageName
                                    ?: tr("使用系统默认安装器", "使用系统默认安装器"),
                                startAction = if (selectedInstaller == null) {
                                    null
                                } else {
                                    {
                                        InstallerAppIcon(
                                            packageManager,
                                            selectedInstaller.packageName,
                                        )
                                    }
                                },
                                onClick = { picker = InstallerPickerKind.INSTALLER },
                            )
                        }
                    }
                    item {
                        Card(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp) {
                            SwitchPreference(
                                title = tr("拦截卸载", "拦截卸载"),
                                summary = tr(
                                    "仅拦截Intent，需要安装器支持卸载",
                                    "仅拦截Intent，需要安装器支持卸载",
                                ),
                                checked = settings.interceptUninstall,
                                onCheckedChange = { value ->
                                    update { it.copy(interceptUninstall = value) }
                                },
                            )
                            if (settings.interceptUninstall) {
                                SwitchPreference(
                                    title = tr("跟随安装器", "跟随安装器"),
                                    summary = tr(
                                        "卸载重定向目标与默认安装器保持一致",
                                        "卸载重定向目标与默认安装器保持一致",
                                    ),
                                    checked = settings.followUninstallWithInstaller,
                                    onCheckedChange = { value ->
                                        update { it.copy(followUninstallWithInstaller = value) }
                                    },
                                )
                                if (!settings.followUninstallWithInstaller) {
                                    SharedViewArrowPreference(
                                        title = selectedUninstaller?.label
                                            ?: tr("选择默认卸载器", "选择默认卸载器"),
                                        summary = selectedUninstaller?.packageName
                                            ?: tr("系统默认", "系统默认"),
                                        onClick = { picker = InstallerPickerKind.UNINSTALLER },
                                    )
                                }
                            }
                        }
                    }
                    item {
                        Card(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp) {
                            SwitchPreference(
                                title = tr("拦截会话安装", "拦截会话安装"),
                                summary = tr(
                                    "拦截 CONFIRM_INSTALL 请求",
                                    "拦截 CONFIRM_INSTALL 请求",
                                ),
                                checked = settings.interceptSessionInstall,
                                onCheckedChange = { value ->
                                    update {
                                        it.copy(
                                            interceptSessionInstall = value,
                                            fixPermissions = if (value) it.fixPermissions else false,
                                        )
                                    }
                                },
                            )
                            if (settings.interceptSessionInstall &&
                                Build.VERSION.SDK_INT >= 34
                            ) {
                                SwitchPreference(
                                    title = tr("修复权限", "修复权限"),
                                    summary = tr(
                                        "在 Android 14+ 上强制通过会话路径权限检查",
                                        "在 Android 14+ 上强制通过会话路径权限检查",
                                    ),
                                    checked = settings.fixPermissions,
                                    onCheckedChange = { value ->
                                        update { it.copy(fixPermissions = value) }
                                    },
                                )
                            }
                        }
                    }
                    item {
                        Card(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp) {
                            SwitchPreference(
                                title = tr("绕过 ColorOS ADB 拦截", "绕过 ColorOS ADB 拦截"),
                                summary = tr(
                                    "绕过 Oplus/ColorOS 将 adb install 重定向到默认安装器",
                                    "绕过 Oplus/ColorOS 将 adb install 重定向到默认安装器",
                                ),
                                checked = settings.bypassColorosAdbIntercept,
                                onCheckedChange = { value ->
                                    update { it.copy(bypassColorosAdbIntercept = value) }
                                },
                            )
                            SwitchPreference(
                                title = tr("启用日志", "启用日志"),
                                summary = tr("开启调试日志输出", "开启调试日志输出"),
                                checked = settings.enableDebugLog,
                                onCheckedChange = { value ->
                                    update { it.copy(enableDebugLog = value) }
                                },
                            )
                        }
                    }
                    item {
                        Card(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    tr("使用说明", "使用说明"),
                                    style = MiuixTheme.textStyles.title4,
                                )
                                Text(
                                    tr(INSTALLER_INSTRUCTIONS, INSTALLER_INSTRUCTIONS),
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InstallerPickerCard(
    title: String,
    apps: List<InstallerAppEntry>,
    packageManager: PackageManager,
    selectedPackage: String?,
    forcedComponents: Set<String>,
    defaultSummary: String,
    onSelect: (String?) -> Unit,
    onToggleForce: ((InstallerAppEntry) -> Unit)?,
) {
    Card(Modifier.fillMaxWidth(), cornerRadius = 22.5.dp) {
        Column {
            Text(
                title,
                style = MiuixTheme.textStyles.title4,
                modifier = Modifier.padding(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 4.dp),
            )
            InstallerPickerRow(
                label = tr("系统默认", "系统默认"),
                summary = defaultSummary,
                packageManager = packageManager,
                iconPackage = null,
                isSelected = selectedPackage == null,
                isForced = false,
                onClick = { onSelect(null) },
                onLongClick = null,
            )
            apps.forEach { entry ->
                val forced = forcedComponents.contains("${entry.packageName}/${entry.activityName}")
                InstallerPickerRow(
                    label = entry.label,
                    summary = if (forced) {
                        "${entry.packageName}\n${entry.activityName}"
                    } else {
                        entry.packageName
                    },
                    packageManager = packageManager,
                    iconPackage = entry.packageName,
                    isSelected = selectedPackage == entry.packageName,
                    isForced = forced,
                    onClick = { onSelect(entry.packageName) },
                    onLongClick = onToggleForce?.let { toggle -> { toggle(entry) } },
                )
            }
        }
    }
}

@Composable
private fun InstallerPickerRow(
    label: String,
    summary: String,
    packageManager: PackageManager,
    iconPackage: String?,
    isSelected: Boolean,
    isForced: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        InstallerAppIcon(packageManager, iconPackage)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                label,
                style = MiuixTheme.textStyles.subtitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                summary,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isForced) {
            Text(
                tr("强制组件调用", "强制组件调用"),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.primary,
            )
        }
        if (isSelected) {
            Text(
                tr("已选择", "已选择"),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun InstallerAppIcon(packageManager: PackageManager, packageName: String?) {
    if (packageName == null) {
        Spacer(Modifier.size(44.dp))
        return
    }
    val bitmap by produceState<ImageBitmap?>(initialValue = null, packageName) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                drawableToImageBitmap(packageManager.getApplicationIcon(packageName))
            }.getOrNull()
        }
    }
    if (bitmap != null) {
        Image(bitmap = bitmap!!, contentDescription = null, modifier = Modifier.size(44.dp))
    } else {
        Spacer(Modifier.size(44.dp))
    }
}

private fun drawableToImageBitmap(drawable: Drawable): ImageBitmap {
    if (drawable is BitmapDrawable && drawable.bitmap != null) {
        return drawable.bitmap.asImageBitmap()
    }
    val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: 1
    val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: 1
    return createBitmap(width, height).also { created ->
        val canvas = Canvas(created)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
    }.asImageBitmap()
}
