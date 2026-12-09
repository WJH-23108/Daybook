package com.daybook.journal.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.daybook.journal.data.local.dao.BlockDao
import com.daybook.journal.data.local.dao.EntryDao
import com.daybook.journal.data.local.dao.ImageDao
import com.daybook.journal.data.local.dao.RecentEmojiDao
import com.daybook.journal.data.local.entity.BlockEntity
import com.daybook.journal.data.local.entity.EntryEntity
import com.daybook.journal.data.local.entity.ImageEntity
import com.daybook.journal.data.local.entity.RecentEmojiEntity

/**
 * 本地数据库。
 *
 * [exportSchema] 打开，schema JSON 输出到 `app/schemas/`，既是交付物，
 * 也让每次加字段/删表都能写迁移测试。
 */
@Database(
    entities = [
        EntryEntity::class,
        BlockEntity::class,
        ImageEntity::class,
        RecentEmojiEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class DaybookDatabase : RoomDatabase() {

    abstract fun entryDao(): EntryDao
    abstract fun blockDao(): BlockDao
    abstract fun imageDao(): ImageDao
    abstract fun recentEmojiDao(): RecentEmojiDao

    companion object {
        const val NAME = "daybook.db"

        /**
         * v1 → v2：移除标签功能，连带两张表一起删。
         *
         * **这是破坏性迁移** —— 已存的标签数据永久消失，用户确认过这个取舍。
         * 用 DROP TABLE 而不是重建空表，因为整张表都不再需要。
         * 老数据里 `blocks.type = 'divider'` 的行不在这里处理：读取时被
         * [com.daybook.journal.data.local.mapper.toDomainOrNull] 直接丢弃，
         * 留着不动反而更安全（万一将来又想恢复分隔线）。
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `entry_tags`")
                db.execSQL("DROP TABLE IF EXISTS `tags`")
            }
        }

        /**
         * v2 → v3：给时间线的排序补一条复合索引。
         *
         * `ORDER BY pinned DESC, createdAt DESC` 原本只能走 createdAt 那条单列索引，
         * 之后还要按 pinned 排一遍。数据量一大，这就是列表打开时的一次额外排序。
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_entries_pinned_createdAt` " +
                        "ON `entries` (`pinned`, `createdAt`)",
                )
            }
        }

        /**
         * v3 → v4：加 `pinnedAt`，让「最后置顶的排最前」成立。
         *
         * 之前只有 `pinned` 布尔值，同属置顶的几篇只能退而按创建时间排，
         * 于是刚置顶的旧日记会掉到历史置顶的下面。存下置顶那一刻的时间就没有这个问题。
         *
         * 老数据：已置顶的用 createdAt 兜底（等价于「它们一直就在那儿」），
         * 未置顶的留 null。索引一并换成按 pinnedAt 排。
         */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `entries` ADD COLUMN `pinnedAt` INTEGER")
                db.execSQL(
                    "UPDATE `entries` SET `pinnedAt` = `createdAt` WHERE `pinned` = 1",
                )
                db.execSQL("DROP INDEX IF EXISTS `index_entries_pinned_createdAt`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_entries_pinnedAt_createdAt` " +
                        "ON `entries` (`pinnedAt`, `createdAt`)",
                )
            }
        }

        val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
    }
}
