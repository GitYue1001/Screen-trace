package com.screentrace.util

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.screentrace.data.EndReason
import com.screentrace.data.EventRepository
import java.io.File

/**
 * CSV 导出。
 *
 * 只导出会话（已合成、可直接用于分析），不导出原始事件明细——
 * 后者对用户没有阅读价值，却会把「你几点打开了哪个 App 的哪个 Activity」这种
 * 颗粒度过细的信息扩散出去。需要排障时再单独开一个调试入口更合理。
 */
object CsvExport {

    private const val HEADER = "type,start_time,end_time,duration_sec,duration_readable,end_reason,package,app_name"

    fun export(context: Context, repo: EventRepository): File? = runCatching {
        val dir = File(context.getExternalFilesDir(null), "exports").apply { mkdirs() }
        // 每次导出都包含全部会话，旧文件没有保留价值；不清理的话导出目录会随次数无限增长
        dir.listFiles { f ->
            f.isFile && f.name.startsWith("screentrace_") && f.name.endsWith(".csv")
        }?.forEach { runCatching { it.delete() } }
        val stamp = Fmt.isoTime(System.currentTimeMillis()).replace(Regex("[^0-9]"), "")
        val file = File(dir, "screentrace_$stamp.csv")
        val labels = repo.appLabels()

        file.bufferedWriter().use { w ->
            w.write(HEADER)
            w.newLine()

            val now = System.currentTimeMillis()
            val from = 0L
            val to = now

            // 屏幕点亮记录
            repo.screenSessions(from, to).forEach { s ->
                w.write(
                    listOf(
                        "screen",
                        Fmt.isoTime(s.start),
                        Fmt.isoTime(s.end),
                        (s.duration / 1000).toString(),
                        Fmt.duration(s.duration),
                        reasonLabel(s.endReason),
                        "",
                        ""
                    ).joinToString(",")
                )
                w.newLine()
            }

            // 应用前台记录
            repo.appSessions(from, to).forEach { s ->
                val label = labels[s.pkg].orEmpty().ifBlank { AppInfo.label(s.pkg) }
                w.write(
                    listOf(
                        "app",
                        Fmt.isoTime(s.start),
                        Fmt.isoTime(s.end),
                        (s.duration / 1000).toString(),
                        Fmt.duration(s.duration),
                        reasonLabel(s.endReason),
                        s.pkg,
                        escape(label)
                    ).joinToString(",")
                )
                w.newLine()
            }
        }
        file
    }.getOrNull()

    fun share(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            context.startActivity(
                Intent.createChooser(intent, "导出使用记录").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    private fun reasonLabel(reason: Int): String = when (reason) {
        EndReason.LEFT_APP -> "left_app"
        EndReason.SWITCHED -> "switched"
        EndReason.SCREEN_OFF -> "screen_off"
        EndReason.SHUTDOWN -> "shutdown"
        EndReason.ONGOING -> "ongoing"
        else -> "unknown"
    }

    private fun escape(s: String): String =
        if (s.contains(',') || s.contains('"')) "\"${s.replace("\"", "\"\"")}\"" else s
}
