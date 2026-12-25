package com.screentrace.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.screentrace.domain.SynthResult
import com.screentrace.domain.Synthesizer
import java.util.concurrent.TimeUnit

/**
 * 事件与会话的唯一数据入口。
 *
 * 设计原则：**t_event 是唯一真相源，t_session / t_screen 是可重建的派生物。**
 * 任何时候只要原始事件还在，会话表被删空也能完整还原。这样「合成算法改版」不需要数据迁移，
 * 重算即可；也让排查问题变得简单——先看事件对不对，再看会话对不对。
 */
class EventRepository(context: Context) {

    private val helper = Db.get(context)

    // ---------------------------------------------------------------- 写入

    /**
     * 幂等写入原始事件。重复时间戳由唯一索引拦截，返回实际新增条数。
     */
    fun insertEvents(events: List<RawEvent>, source: Int = Source.USAGE_STATS): Int {
        if (events.isEmpty()) return 0
        val db = helper.writableDatabase
        val now = System.currentTimeMillis()
        var inserted = 0
        db.transaction {
            val stmt = compileStatement(
                """
                INSERT OR IGNORE INTO t_event(kind, ts, pkg, cls, source, ingested_at)
                VALUES(?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            for (e in events) {
                stmt.clearBindings()
                stmt.bindLong(1, e.kind.toLong())
                stmt.bindLong(2, e.ts)
                stmt.bindString(3, e.pkg)
                stmt.bindString(4, e.cls)
                stmt.bindLong(5, source.toLong())
                stmt.bindLong(6, now)
                if (stmt.executeInsert() != -1L) inserted++
            }
            stmt.close()
        }
        return inserted
    }

    // ---------------------------------------------------------------- 游标

    fun maxEventTs(): Long = scalarLong("SELECT IFNULL(MAX(ts), 0) FROM t_event")

    fun minEventTs(): Long = scalarLong("SELECT IFNULL(MIN(ts), 0) FROM t_event")

    fun maxSessionEnd(): Long = scalarLong("SELECT IFNULL(MAX(end_ts), 0) FROM t_session")

    fun eventCount(): Int = scalarLong("SELECT COUNT(*) FROM t_event").toInt()

    /**
     * 区间内事件的最早/最晚时间戳。
     *
     * 用来区分「真的熄屏」和「当时根本没有采集到数据」——两者在时间线上都必须显示，
     * 但语义完全不同，不能混为一谈。返回 (0, 0) 表示该区间没有任何记录。
     */
    fun eventSpanIn(fromTs: Long, toTs: Long): Pair<Long, Long> {
        helper.readableDatabase.rawQuery(
            "SELECT IFNULL(MIN(ts), 0), IFNULL(MAX(ts), 0) FROM t_event WHERE ts >= ? AND ts < ?",
            arrayOf(fromTs.toString(), toTs.toString())
        ).use { c ->
            return if (c.moveToFirst()) c.getLong(0) to c.getLong(1) else 0L to 0L
        }
    }

    fun sessionCount(): Int = scalarLong("SELECT COUNT(*) FROM t_session").toInt()

    // ---------------------------------------------------------------- 读取事件

    fun eventsBetween(fromTs: Long, toTs: Long): List<RawEvent> {
        val out = ArrayList<RawEvent>(512)
        helper.readableDatabase.rawQuery(
            "SELECT kind, ts, pkg, cls FROM t_event WHERE ts >= ? AND ts <= ? ORDER BY ts ASC",
            arrayOf(fromTs.toString(), toTs.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += RawEvent(
                    kind = c.getInt(0),
                    ts = c.getLong(1),
                    pkg = c.getString(2),
                    cls = c.getString(3)
                )
            }
        }
        return out
    }

    // ---------------------------------------------------------------- 会话重建

    /**
     * 增量重建会话表。
     *
     * 为什么不是全量重算：一年积累下来事件表可能上百万行，每次采集都全量合成会造成明显卡顿。
     * 为什么不是纯增量：新事件可能改变「上一个会话的结束时间」，边界处的会话必须重算。
     *
     * 因此采用：**从 (最近会话结束时间 - [REBUILD_WINDOW]) 开始，向后全量重算**，
     * 并额外向前多读 [SEED_LOOKBACK] 的事件用来重建窗口起点的「初始状态」。
     */
    fun rebuildSessions(synth: Synthesizer = Synthesizer()): SynthResult {
        val db = helper.writableDatabase
        val lastSessionEnd = maxSessionEnd()
        val eventMin = minEventTs()
        val now = System.currentTimeMillis()

        val rebuildFrom = when {
            lastSessionEnd == 0L -> eventMin
            else -> maxOf(lastSessionEnd - REBUILD_WINDOW, eventMin)
        }
        if (rebuildFrom <= 0L) return SynthResult(emptyList(), emptyList())

        val seedFrom = maxOf(rebuildFrom - SEED_LOOKBACK, eventMin)
        val events = eventsBetween(seedFrom, now)

        val result = synth.synth(events, tailTs = now)

        db.transaction {
            // 只清理窗口内的派生物，窗口之前的历史保持不动
            delete("t_session", "end_ts >= ?", arrayOf(rebuildFrom.toString()))
            delete("t_screen", "end_ts >= ?", arrayOf(rebuildFrom.toString()))

            val appStmt = compileStatement(
                """
                INSERT INTO t_session(pkg, cls, start_ts, end_ts, end_reason, ongoing)
                VALUES(?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            for (s in result.appSessions) {
                if (s.end < rebuildFrom) continue
                appStmt.clearBindings()
                appStmt.bindString(1, s.pkg)
                appStmt.bindString(2, s.cls)
                appStmt.bindLong(3, s.start)
                appStmt.bindLong(4, s.end)
                appStmt.bindLong(5, s.endReason.toLong())
                appStmt.bindLong(6, if (s.ongoing) 1L else 0L)
                appStmt.executeInsert()
            }
            appStmt.close()

            val scrStmt = compileStatement(
                """
                INSERT INTO t_screen(start_ts, end_ts, end_reason, ongoing)
                VALUES(?, ?, ?, ?)
                """.trimIndent()
            )
            for (s in result.screenSessions) {
                if (s.end < rebuildFrom) continue
                scrStmt.clearBindings()
                scrStmt.bindLong(1, s.start)
                scrStmt.bindLong(2, s.end)
                scrStmt.bindLong(3, s.endReason.toLong())
                scrStmt.bindLong(4, if (s.ongoing) 1L else 0L)
                scrStmt.executeInsert()
            }
            scrStmt.close()
        }
        return result
    }

    // ---------------------------------------------------------------- 会话查询

    fun appSessions(fromTs: Long, toTs: Long, pkg: String? = null): List<AppSession> {
        val sql = StringBuilder(
            """
            SELECT id, pkg, cls, start_ts, end_ts, end_reason, ongoing
            FROM t_session
            WHERE end_ts > ? AND start_ts < ?
            """.trimIndent()
        )
        if (pkg != null) sql.append(" AND pkg = ?")
        sql.append(" ORDER BY start_ts ASC")
        val args = if (pkg != null) {
            arrayOf(fromTs.toString(), toTs.toString(), pkg)
        } else {
            arrayOf(fromTs.toString(), toTs.toString())
        }
        val out = ArrayList<AppSession>(256)
        helper.readableDatabase.rawQuery(sql.toString(), args).use { c ->
            while (c.moveToNext()) out += c.toAppSession()
        }
        return out
    }

    fun screenSessions(fromTs: Long, toTs: Long): List<ScreenSession> {
        val out = ArrayList<ScreenSession>(64)
        helper.readableDatabase.rawQuery(
            """
            SELECT id, start_ts, end_ts, end_reason, ongoing
            FROM t_screen
            WHERE end_ts > ? AND start_ts < ?
            ORDER BY start_ts ASC
            """.trimIndent(),
            arrayOf(fromTs.toString(), toTs.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += ScreenSession(
                    id = c.getLong(0),
                    start = c.getLong(1),
                    end = c.getLong(2),
                    endReason = c.getInt(3),
                    ongoing = c.getInt(4) == 1
                )
            }
        }
        return out
    }

    /**
     * 区间内按应用聚合。跨出区间的会话会按区间裁剪，不会把整天时长算到相邻日期上。
     *
     * 时间参数一律拼进 SQL，不用 `?` 绑定 —— rawQuery 只能传字符串，而 SQLite 拿
     * 字符串和数值比较时，只有「带亲和性的列」才会自动转换：
     * - `(end_ts - start_ts) >= '1000'`：左边是表达式，没有亲和性 → 整数恒小于文本 → 恒假，
     *   查询静默返回空表（统计页应用排行整块消失）。
     * - `MIN(end_ts, '1795...')`：MIN/MAX 是函数，参数不做转换 → 文本被当成更大的值当选，
     *   区间裁剪失效，退化成 `end_ts - 区间起点` 求和（排行里出现 2000+ 小时的假数字）。
     * 参数都是内部 Long，不存在注入问题。
     */
    fun appTotals(fromTs: Long, toTs: Long, minDurationMs: Long = MIN_SESSION_MS): List<AppUsageTotal> {
        val out = ArrayList<AppUsageTotal>(64)
        helper.readableDatabase.rawQuery(
            """
            SELECT pkg,
                   SUM(MIN(end_ts, $toTs) - MAX(start_ts, $fromTs)) AS dur,
                   COUNT(*) AS cnt
            FROM t_session
            WHERE end_ts > $fromTs AND start_ts < $toTs AND (end_ts - start_ts) >= $minDurationMs
            GROUP BY pkg
            HAVING dur > 0
            ORDER BY dur DESC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += AppUsageTotal(c.getString(0), c.getLong(1), c.getInt(2))
            }
        }
        return out
    }

    fun screenOnMs(fromTs: Long, toTs: Long): Long =
        scalarLong(
            """
            SELECT IFNULL(SUM(MIN(end_ts, $toTs) - MAX(start_ts, $fromTs)), 0)
            FROM t_screen
            WHERE end_ts > $fromTs AND start_ts < $toTs
            """.trimIndent()
        )

    fun screenOnCount(fromTs: Long, toTs: Long): Int =
        scalarLong(
            "SELECT COUNT(*) FROM t_screen WHERE start_ts >= $fromTs AND start_ts < $toTs"
        ).toInt()

    /** 当天之前最后一段亮屏会话，用于给跨午夜的锁屏段配电量。 */
    fun screenEndingBefore(ts: Long): ScreenSession? {
        helper.readableDatabase.rawQuery(
            """
            SELECT id, start_ts, end_ts, end_reason, ongoing
            FROM t_screen
            WHERE end_ts <= $ts
            ORDER BY end_ts DESC
            LIMIT 1
            """.trimIndent(),
            null
        ).use { c ->
            if (!c.moveToFirst()) return null
            return ScreenSession(
                id = c.getLong(0),
                start = c.getLong(1),
                end = c.getLong(2),
                endReason = c.getInt(3),
                ongoing = c.getInt(4) == 1
            )
        }
    }

    /** 当天之后第一段亮屏会话，用于给跨午夜的锁屏段配电量。 */
    fun screenStartingAfter(ts: Long): ScreenSession? {
        helper.readableDatabase.rawQuery(
            """
            SELECT id, start_ts, end_ts, end_reason, ongoing
            FROM t_screen
            WHERE start_ts >= $ts
            ORDER BY start_ts ASC
            LIMIT 1
            """.trimIndent(),
            null
        ).use { c ->
            if (!c.moveToFirst()) return null
            return ScreenSession(
                id = c.getLong(0),
                start = c.getLong(1),
                end = c.getLong(2),
                endReason = c.getInt(3),
                ongoing = c.getInt(4) == 1
            )
        }
    }

    // ---------------------------------------------------------------- 电量快照

    /** 写入亮屏 / 熄屏时的电量百分比；重复广播由唯一索引幂等拦截。 */
    fun insertBatterySample(ts: Long, level: Int, kind: Int): Boolean {
        if (level !in 0..100) return false
        return DbLock.withLock {
            val cv = ContentValues().apply {
                put("ts", ts)
                put("level", level)
                put("kind", kind)
            }
            helper.writableDatabase.insertWithOnConflict(
                "t_battery", null, cv, SQLiteDatabase.CONFLICT_IGNORE
            ) != -1L
        }
    }

    fun batterySamples(fromTs: Long, toTs: Long): List<BatterySample> {
        val out = ArrayList<BatterySample>(64)
        helper.readableDatabase.rawQuery(
            """
            SELECT ts, level, kind
            FROM t_battery
            WHERE ts >= $fromTs AND ts <= $toTs
            ORDER BY ts ASC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += BatterySample(c.getLong(0), c.getInt(1), c.getInt(2))
            }
        }
        return out
    }

    // ---------------------------------------------------------------- 应用元信息

    fun putAppMeta(pkg: String, label: String) {
        val cv = ContentValues().apply {
            put("pkg", pkg)
            put("label", label)
            put("last_seen", System.currentTimeMillis())
        }
        helper.writableDatabase.insertWithOnConflict(
            "t_app_meta", null, cv, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun appLabels(): Map<String, String> {
        val out = HashMap<String, String>()
        helper.readableDatabase.rawQuery("SELECT pkg, label FROM t_app_meta", null).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = c.getString(1)
        }
        return out
    }

    // ---------------------------------------------------------------- 维护

    /**
     * 清理超过保留期的数据。
     *
     * DELETE 只把释放出来的页放回 SQLite 的空闲列表，数据库文件本身不会变小，
     * 所以长期使用后「应用信息」里的数据占用只涨不降。这里在空闲页积到一定规模后
     * 补一次 VACUUM，把文件真正缩回去；平时不整库重写，避免反复 IO。
     */
    fun pruneBefore(cutoffTs: Long): Int = DbLock.withLock {
        val db = helper.writableDatabase
        var removed = 0
        db.transaction {
            removed += delete("t_event", "ts < ?", arrayOf(cutoffTs.toString()))
            delete("t_battery", "ts < ?", arrayOf(cutoffTs.toString()))
            delete("t_session", "end_ts < ?", arrayOf(cutoffTs.toString()))
            delete("t_screen", "end_ts < ?", arrayOf(cutoffTs.toString()))
        }
        if (removed > 0) compactIfWorthwhile(db)
        removed
    }

    /**
     * 空闲页达到阈值（≥512 页约 2MB，且占全库四分之一以上）才做一次 VACUUM。
     * 数据库通常只有几 MB，重写一次是几十毫秒级，不会和采集抢太久。
     */
    private fun compactIfWorthwhile(db: SQLiteDatabase) {
        runCatching {
            val pageCount = db.rawQuery("PRAGMA page_count", null).use { c ->
                if (c.moveToFirst()) c.getLong(0) else 0L
            }
            val freeCount = db.rawQuery("PRAGMA freelist_count", null).use { c ->
                if (c.moveToFirst()) c.getLong(0) else 0L
            }
            if (freeCount >= COMPACT_MIN_FREE_PAGES && freeCount * 4 >= pageCount) {
                db.execSQL("VACUUM")
            }
        }
    }

    fun clearAll() = DbLock.withLock {
        val db = helper.writableDatabase
        db.transaction {
            delete("t_event", null, null)
            delete("t_battery", null, null)
            delete("t_session", null, null)
            delete("t_screen", null, null)
        }
    }

    // ---------------------------------------------------------------- 内部工具

    private fun scalarLong(sql: String): Long =
        helper.readableDatabase.rawQuery(sql, null).use { c ->
            if (c.moveToFirst()) c.getLong(0) else 0L
        }

    private fun Cursor.toAppSession(): AppSession = AppSession(
        id = getLong(0),
        pkg = getString(1),
        cls = getString(2),
        start = getLong(3),
        end = getLong(4),
        endReason = getInt(5),
        ongoing = getInt(6) == 1
    )

    companion object {
        /** 低于 1 秒的会话视为误触/噪声，不参与统计（但保留在时间线上）。 */
        const val MIN_SESSION_MS = 1000L

        /** 每次采集重算的时间回溯窗口。 */
        private val REBUILD_WINDOW = TimeUnit.HOURS.toMillis(24)

        /** 为重建窗口起点补充初始状态而额外向前读取的时长。 */
        private val SEED_LOOKBACK = TimeUnit.HOURS.toMillis(12)

        /** 空闲页至少这么多（约 2MB）才考虑 VACUUM 回收磁盘。 */
        private const val COMPACT_MIN_FREE_PAGES = 512L
    }
}
