package com.screentrace.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.screentrace.collect.Permissions
import com.screentrace.ui.AppViewModel
import com.screentrace.ui.PermUi
import com.screentrace.ui.SettingsUi
import com.screentrace.ui.components.StatusDot
import com.screentrace.util.Fmt

@Composable
fun SettingsScreen(
    vm: AppViewModel,
    perms: PermUi,
    ui: SettingsUi
) {
    val context = LocalContext.current
    var showClearConfirm by remember { mutableStateOf(false) }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { vm.notify("通知权限已更新") }

    LazyColumn(
        contentPadding = PaddingValues(bottom = 20.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        item(key = "title") {
            Text(
                text = "设置",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 12.dp)
            )
        }

        // ---------------------------------------------------------- 采集
        item(key = "collect") {
            SettingCard("采集") {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(
                                color = when {
                                    !perms.canCollect -> MaterialTheme.colorScheme.error
                                    ui.collecting -> MaterialTheme.colorScheme.secondary
                                    else -> MaterialTheme.colorScheme.outline
                                }
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = when {
                                    !perms.canCollect -> "权限缺失，无法采集"
                                    ui.collecting -> "正在持续记录"
                                    else -> "已暂停"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "上次同步 ${Fmt.relative(ui.lastIngestAt)}" +
                                if (ui.lastInserted > 0) " · 新增 ${ui.lastInserted} 条" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = ui.collecting,
                        onCheckedChange = {
                            if (!perms.canCollect) {
                                Permissions.openUsageAccessSettings(context)
                            } else {
                                vm.setCollecting(it)
                            }
                        }
                    )
                }

                CardDivider()

                ActionRow(
                    title = "立即补采",
                    subtitle = "从系统重新拉取最近记录，用于回填数据缺口",
                    actionLabel = "执行",
                    onClick = vm::ingestNow
                )

                ui.lastError?.let { err ->
                    CardDivider()
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            Icons.Outlined.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "最近一次采集报错：$err",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        // ---------------------------------------------------------- 权限
        item(key = "perms") {
            SettingCard("权限") {
                PermissionRow(
                    title = "使用情况访问",
                    desc = "获取屏幕亮灭与应用切换事件的必要权限",
                    granted = perms.usageAccess,
                    onClick = { Permissions.openUsageAccessSettings(context) }
                )
                CardDivider()
                PermissionRow(
                    title = "通知",
                    desc = "用于显示采集服务的常驻通知",
                    granted = perms.notifications,
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            Permissions.openAppDetailsSettings(context)
                        }
                    }
                )
                CardDivider()
                PermissionRow(
                    title = "忽略电池优化",
                    desc = "降低后台进程被系统冻结的概率",
                    granted = perms.batteryWhitelist,
                    onClick = { Permissions.requestIgnoreBatteryOptimizations(context) }
                )
            }
            Spacer(Modifier.height(10.dp))
        }

        // ---------------------------------------------------------- 数据
        item(key = "data") {
            SettingCard("数据") {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "${ui.eventCount} 条事件 · ${ui.sessionCount} 段会话",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "全部存储在本机数据库中",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                CardDivider()

                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(
                        text = "数据保留",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "超过保留期的原始记录会被自动清理",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    // 六个选项一行放不下，按 3+3 两行排，保持每个按钮的点击区域足够大
                    val retentionRows = listOf(
                        listOf(7 to "7 天", 14 to "14 天", 30 to "30 天"),
                        listOf(90 to "90 天", 365 to "1 年", 0 to "永久")
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        retentionRows.forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                row.forEach { (days, label) ->
                                    val selected = ui.retentionDays == days
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(
                                                if (selected) MaterialTheme.colorScheme.primaryContainer
                                                else MaterialTheme.colorScheme.surfaceVariant
                                            )
                                            .clickable { vm.setRetentionDays(days) }
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                CardDivider()
                ActionRow(
                    title = "导出 CSV",
                    subtitle = "导出全部会话记录，可用表格软件打开",
                    actionLabel = "导出",
                    onClick = vm::exportCsv
                )
                CardDivider()
                ActionRow(
                    title = "清空全部记录",
                    subtitle = "不可恢复，会同时删除事件与会话",
                    actionLabel = "清空",
                    danger = true,
                    onClick = { showClearConfirm = true }
                )
            }
            Spacer(Modifier.height(10.dp))
        }

        // ---------------------------------------------------------- 查看
        item(key = "view") {
            SettingCard("查看") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(
                        text = "统计默认范围",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "点底部「统计」时打开的范围；在统计页内切换不会改这里",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(1 to "单日", 7 to "近 7 天").forEach { (days, label) ->
                            val selected = ui.statsDefaultRangeDays == days
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceVariant
                                    )
                                    .clickable { vm.setStatsDefaultRange(days) }
                                    .padding(horizontal = 11.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }

                CardDivider()
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "精简时间线",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "每段亮屏只显示解锁后第一个与锁屏前最后一个应用，\n" +
                                "中间点「查看详情」展开",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Switch(
                        checked = ui.compactTimeline,
                        onCheckedChange = vm::setTimelineCompact
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        // ---------------------------------------------------------- 说明
        item(key = "about") {
            SettingCard("关于") {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        text = "数据流向",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "本应用未申请 android.permission.INTERNET，进程不具备联网能力，" +
                            "所有记录只保存在本机 SQLite 数据库中。删除应用即删除全部数据。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "采集边界",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Android 没有「应用被关闭」这一事件，本应用记录的是「应用退出前台」。" +
                            "系统对使用记录有保留期限（通常几天），超出后无法回填，时间线上会标注为「无采集记录」。" +
                            "部分厂商系统会限制后台进程，建议在系统设置中允许自启动。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("清空全部记录？") },
            text = {
                Text(
                    "将删除本机的 ${ui.eventCount} 条事件与 ${ui.sessionCount} 段会话，" +
                        "操作不可恢复。建议先导出 CSV 备份。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    vm.clearAllData()
                }) {
                    Text("确认清空", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("取消") }
            }
        )
    }

}
