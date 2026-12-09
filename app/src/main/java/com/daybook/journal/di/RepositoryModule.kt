package com.daybook.journal.di

import com.daybook.journal.data.repository.RoomJournalRepository
import com.daybook.journal.domain.repository.JournalRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindJournalRepository(impl: RoomJournalRepository): JournalRepository
}
