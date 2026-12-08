package com.screentrace.ui

import android.Manifest
import android.app.Application
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.screentrace.collect.CollectorService
import com.screentrace.collect.IngestBus
import com.screentrace.collect.Permissions
import com.screentrace.ui.screens.AppDetailScreen
import com.screentrace.ui.screens.PermissionGate
import com.screentrace.ui.screens.RestScreen
import com.screentrace.ui.screens.SettingsScreen
import com.screentrace.ui.screens.StatsScreen
import com.screentrace.ui.screens.TimelineScreen
import java.time.LocalDate

@Composable
fun AppRoot() {
    val context = LocalContext.current
    val app = context.applicationContext as Application
    val vm: AppViewModel = viewModel(factory = AppViewModel.factory(app))

    val perms by vm.perms.collectAsStateWithLifecycle()
    val timeline by vm.timeline.collectAsStateWithLifecycle()
    val stats by vm.stats.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val detail by vm.detail.collectAsStateWithLifecycle()

    val snackbar = remember { SnackbarHostState() }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { vm.refreshAll() }

    // 回到前台时刷新并补采：用户可能刚从系统设置授权回来，
    // 也可能是刚点开本应用——后者需要立刻采集，否则时间线停在上一次采集的快照上，
    // 连「当前前台是谁」都是错的。详见 AppViewModel.onForeground。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.onForeground()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        vm.message.collect { snackbar.showSnackbar(it) }
    }

    // 采集器写入新事件 → 界面重新查询。
    // 只在 RESUMED 时收集：服务熄屏后也会每 5 分钟跑一轮，后台跟着重算是纯浪费。
    // 之前只有 ON_RESUME 刷新，导致「应用一直开着时停留在 0 秒」，要退到后台再回来才对。
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            IngestBus.inserted.collect { vm.refreshAll() }
        }
    }

    // 权限就绪且开关打开时，确保常驻服务在跑
    LaunchedEffect(perms.canCollect, settings.collecting) {
        if (perms.canCollect && settings.collecting) {
            CollectorService.start(context)
        }
    }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        if (!perms.canCollect) {
            PermissionGate(
                perms = perms,
                onOpenUsageSettings = { Permissions.openUsageAccessSettings(context) },
                onRequestNotification = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        Permissions.openAppDetailsSettings(context)
                    }
                },
                onRequestBattery = { Permissions.requestIgnoreBatteryOptimizations(context) }
            )
            return@Surface
        }

        var tab by remember { mutableIntStateOf(0) }

        BackHandler(enabled = detail != null) { vm.closeDetail() }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp
                ) {
                    NavItem(
                        selected = tab == 0 && detail == null,
                        label = "时间线",
                        icon = { Icon(Icons.Outlined.Schedule, contentDescription = null) },
                        onClick = { tab = 0; vm.closeDetail() }
                    )
                    NavItem(
                        selected = tab == 1 && detail == null,
                        label = "护眼",
                        icon = { Icon(Icons.Outlined.Visibility, contentDescription = null) },
                        onClick = { tab = 1; vm.closeDetail(); vm.refreshAll() }
                    )
                    NavItem(
                        selected = tab == 2 && detail == null,
                        label = "统计",
                        icon = { Icon(Icons.Outlined.Assessment, contentDescription = null) },
                        onClick = { tab = 2; vm.closeDetail(); vm.enterStats() }
                    )
                    NavItem(
                        selected = tab == 3 && detail == null,
                        label = "设置",
                        icon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                        onClick = { tab = 3; vm.closeDetail() }
                    )
                }
            }
        ) { inner ->
            Box(Modifier.padding(inner)) {
                val d = detail
                when {
                    d != null -> AppDetailScreen(
                        vm = vm,
                        ui = d,
                        onBack = vm::closeDetail
                    )
                    tab == 0 -> TimelineScreen(
                        vm = vm,
                        ui = timeline,
                        onOpenDetail = { vm.openDetail(it) }
                    )
                    tab == 1 -> RestScreen(vm = vm, perms = perms, ui = settings)
                    tab == 2 -> StatsScreen(
                        vm = vm,
                        ui = stats,
                        onOpenDetail = { vm.openDetail(it, LocalDate.now()) }
                    )
                    else -> SettingsScreen(vm = vm, perms = perms, ui = settings)
                }
            }
        }
    }
}

@Composable
private fun RowScope.NavItem(
    selected: Boolean,
    label: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit
) {
    NavigationBarItem(
        selected = selected,
        onClick = onClick,
        icon = icon,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        colors = NavigationBarItemDefaults.colors(
            selectedIconColor = MaterialTheme.colorScheme.primary,
            selectedTextColor = MaterialTheme.colorScheme.primary,
            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
        )
    )
}
