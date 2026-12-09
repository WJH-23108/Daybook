package com.daybook.journal.di

import android.content.Context
import androidx.room.Room
import com.daybook.journal.data.local.DaybookDatabase
import com.daybook.journal.data.local.dao.BlockDao
import com.daybook.journal.data.local.dao.EntryDao
import com.daybook.journal.data.local.dao.ImageDao
import com.daybook.journal.data.local.dao.RecentEmojiDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): DaybookDatabase =
        Room.databaseBuilder(context, DaybookDatabase::class.java, DaybookDatabase.NAME)
            // 显式登记迁移：用户手机上可能已经有 v1 的库，没有迁移会直接崩
            .addMigrations(*DaybookDatabase.ALL_MIGRATIONS)
            .build()

    @Provides
    fun provideEntryDao(db: DaybookDatabase): EntryDao = db.entryDao()

    @Provides
    fun provideBlockDao(db: DaybookDatabase): BlockDao = db.blockDao()

    @Provides
    fun provideImageDao(db: DaybookDatabase): ImageDao = db.imageDao()

    @Provides
    fun provideRecentEmojiDao(db: DaybookDatabase): RecentEmojiDao = db.recentEmojiDao()
}
