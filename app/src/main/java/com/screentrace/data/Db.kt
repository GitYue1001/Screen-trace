package com.screentrace.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * 直接使用 [SQLiteOpenHelper] 而不是 Room。
 *
 * 取舍说明：本项目只有几张表、写入路径单一、无复杂关联查询，引入 Room 会带来
 * KSP/注解处理器与编译器版本的耦合成本（Kotlin 2.x + AGP 的组合经常在这里踩坑），
 * 却换不到实质收益。手写 SQL 让「合成会话」这类事务性重算更容易控制。
 */
class Db private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, NAME, null, VERSION) {

    init {
        // 必须在任何 getWritableDatabase() 之前设置。
        // WAL 的意义：默认的 rollback journal 模式下，每个事务要写 journal 文件 + 刷盘两次；
        // 本应用每 20 秒就有一次小事务，一天下来是几万次 fsync。
        // WAL 把随机写合并成顺序追加，写入成本降低一个数量级，同时读写不互相阻塞。
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        // WAL + synchronous=NORMAL：牺牲「掉电时可能丢失最后一个事务」换取大幅减少 fsync。
        // 这个取舍在本应用是安全的——原始事件随时可以从系统 UsageEvents 重新拉取，
        // 真正不能丢的数据不在这里。
        db.execSQL("PRAGMA synchronous=NORMAL")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE t_event (
                id          INTEGER PRIMARY KEY AUTOINCREMENT,
                kind        INTEGER NOT NULL,
                ts          INTEGER NOT NULL,
                pkg         TEXT    NOT NULL DEFAULT '',
                cls         TEXT    NOT NULL DEFAULT '',
                source      INTEGER NOT NULL,
                ingested_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        // 幂等落库的关键：同一时刻同一类型同一组件的事件只允许存在一条。
        // 采集时用 insertWithOnConflict(CONFLICT_IGNORE)，重复回填不会产生脏数据。
        db.execSQL(
            "CREATE UNIQUE INDEX ux_event ON t_event(kind, ts, pkg, cls)"
        )
        db.execSQL("CREATE INDEX ix_event_ts ON t_event(ts)")

        db.execSQL(
            """
            CREATE TABLE t_session (
                id         INTEGER PRIMARY KEY AUTOINCREMENT,
                pkg        TEXT    NOT NULL,
                cls        TEXT    NOT NULL DEFAULT '',
                start_ts   INTEGER NOT NULL,
                end_ts     INTEGER NOT NULL,
                end_reason INTEGER NOT NULL,
                ongoing    INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX ix_session_start ON t_session(start_ts)")
        db.execSQL("CREATE INDEX ix_session_pkg_start ON t_session(pkg, start_ts)")
        db.execSQL("CREATE INDEX ix_session_end ON t_session(end_ts)")

        db.execSQL(
            """
            CREATE TABLE t_screen (
                id         INTEGER PRIMARY KEY AUTOINCREMENT,
                start_ts   INTEGER NOT NULL,
                end_ts     INTEGER NOT NULL,
                end_reason INTEGER NOT NULL,
                ongoing    INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX ix_screen_start ON t_screen(start_ts)")
        db.execSQL("CREATE INDEX ix_screen_end ON t_screen(end_ts)")

        db.execSQL(
            """
            CREATE TABLE t_app_meta (
                pkg       TEXT PRIMARY KEY,
                label     TEXT NOT NULL DEFAULT '',
                last_seen INTEGER NOT NULL
            )
            """.trimIndent()
        )

        createBatterySchema(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // v2：会话合成规则变更——同包名的应用内 Activity 跳转不再切分会话。
            //
            // 会话表是纯派生物，直接清空即可：下一次 ingest() 会因为 maxSessionEnd()==0
            // 从最早事件开始全量重算，历史数据一条不少。事件表 t_event 不动。
            db.execSQL("DELETE FROM t_session")
            db.execSQL("DELETE FROM t_screen")
        }
        if (oldVersion < 3) {
            // v3：修 APP_STOP 误判——旧 Activity 的 STOPPED 会把一次连续使用切成多条碎片。
            // 同上，清空派生表让下次 ingest() 从 t_event 重算，已有碎片一并修正。
            db.execSQL("DELETE FROM t_session")
            db.execSQL("DELETE FROM t_screen")
        }
        if (oldVersion < 4) {
            createBatterySchema(db)
        }
    }

    private fun createBatterySchema(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE t_battery (
                id    INTEGER PRIMARY KEY AUTOINCREMENT,
                ts    INTEGER NOT NULL,
                level INTEGER NOT NULL,
                kind  INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX ux_battery ON t_battery(kind, ts)")
        db.execSQL("CREATE INDEX ix_battery_ts ON t_battery(ts)")
    }

    companion object {
        private const val NAME = "screentrace.db"
        private const val VERSION = 4

        @Volatile
        private var instance: Db? = null

        fun get(context: Context): Db =
            instance ?: synchronized(this) {
                instance ?: Db(context).also { instance = it }
            }
    }
}

/** 事务封装，避免每处都写 beginTransaction / setTransactionSuccessful / endTransaction。 */
inline fun <T> SQLiteDatabase.transaction(block: SQLiteDatabase.() -> T): T {
    beginTransaction()
    try {
        val result = block()
        setTransactionSuccessful()
        return result
    } finally {
        endTransaction()
    }
}
