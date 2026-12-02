package com.screentrace.util

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import com.screentrace.data.EventRepository

/**
 * 应用名称与图标的解析与缓存。
 *
 * 解析 100 个包名如果每次都走 PackageManager，会让时间线滑动明显掉帧，
 * 所以这里做两级缓存：内存 LruCache + 数据库 t_app_meta（应用被卸载后仍能显示历史名称）。
 */
object AppInfo {

    @Volatile
    private var appContext: Context? = null

    private val labelCache = HashMap<String, String>(128)

    /**
     * 图标缓存。112px 已足够 44dp@2.5x 显示；96 张 112px 的 ARGB_8888 位图约占 5MB，
     * 再大就会在小内存机型上变成 GC 压力。
     */
    private val iconCache = object : LruCache<String, Bitmap>(64) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun pm(): PackageManager? = appContext?.packageManager

    fun label(pkg: String, storedLabel: String? = null): String {
        if (pkg.isEmpty()) return "系统"
        labelCache[pkg]?.let { return it }
        val fromPm = runCatching {
            val info = pm()?.getApplicationInfo(pkg, 0) ?: return@runCatching null
            pm()?.getApplicationLabel(info)?.toString()
        }.getOrNull()
        val resolved = fromPm ?: storedLabel?.takeIf { it.isNotBlank() } ?: pkg
        labelCache[pkg] = resolved
        return resolved
    }

    /**
     * 图标解析。会阻塞，必须在 IO 线程调用（Compose 侧用 produceState 包一层）。
     */
    fun icon(pkg: String): Bitmap? {
        if (pkg.isEmpty()) return null
        iconCache.get(pkg)?.let { return it }
        val bitmap = runCatching {
            val drawable: Drawable = pm()?.getApplicationIcon(pkg) ?: return@runCatching null
            drawable.toBitmap(width = 112, height = 112)
        }.getOrNull() ?: return null
        iconCache.put(pkg, bitmap)
        return bitmap
    }

    /**
     * 把新出现的包名对应的应用名固化到数据库，供卸载后仍能正确回显历史记录。
     */
    fun syncLabels(repo: EventRepository, packages: Collection<String>) {
        if (packages.isEmpty()) return
        val known = repo.appLabels()
        for (pkg in packages.distinct()) {
            // 屏幕事件没有包名，传进来是空串；不筛掉会白跑一次 PackageManager 异常
            if (pkg.isBlank()) continue
            if (known.containsKey(pkg)) continue
            val name = runCatching {
                val info = pm()?.getApplicationInfo(pkg, 0) ?: return@runCatching null
                pm()?.getApplicationLabel(info)?.toString()
            }.getOrNull() ?: continue
            repo.putAppMeta(pkg, name)
        }
    }
}
