package com.daybook.journal.feature.editor

import android.content.Context
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.daybook.journal.data.local.DaybookDatabase
import com.daybook.journal.data.media.ImageStore
import com.daybook.journal.data.media.SystemVoiceRecognizer
import com.daybook.journal.data.media.VoiceInputController
import com.daybook.journal.data.media.VoiceModelDownloader
import com.daybook.journal.data.media.VoiceRecognizer
import com.daybook.journal.data.repository.RecentlyDeletedHolder
import com.daybook.journal.data.repository.RoomJournalRepository
import com.daybook.journal.data.settings.SettingsRepository
import com.daybook.journal.domain.model.EntryBlock
import com.daybook.journal.domain.model.Mood
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class EditorViewModelTest {
    @Test
    fun `closing immediately persists newly typed text before the debounce`() = runTest {
        withEditor { editor, repository ->
            val block = editor.state.blocks.single()
            editor.onTextChange(block.id, "刚写下的字")
            editor.onClose()
            editor.onClose()
            val entries = repository.observeTimeline().first { entries ->
                entries.any { it.plainText == "刚写下的字" }
            }

            assertThat(testScheduler.currentTime).isEqualTo(0)
            assertThat(entries.single().plainText).isEqualTo("刚写下的字")
        }
    }

    @Test
    fun `closing immediately persists a mood without text`() = runTest {
        withEditor { editor, repository ->
            val mood = Mood.entries.first()
            editor.setMood(mood)
            editor.onClose()
            val entries = repository.observeTimeline().first { entries -> entries.any { it.mood == mood } }

            assertThat(testScheduler.currentTime).isEqualTo(0)
            assertThat(entries.single().mood).isEqualTo(mood)
        }
    }

    @Test
    fun `emoji replaces selection and voice follows the focused paragraph`() = runTest {
        withEditor { editor, _ ->
            val first = editor.state.blocks.single()
            editor.onTextChange(first.id, "First")
            editor.insertTextBlockAfter(first.id)
            val second = editor.state.blocks.last()
            editor.onTextChange(second.id, "A red flower")
            editor.onSelectionChange(second.id, TextRange(2, 5))
            editor.insertEmoji("🌷")
            assertThat(editor.state.cursorEdit?.selection).isEqualTo(TextRange(4))

            editor.appendText("today")
            assertThat(editor.state.blocks.filterIsInstance<EntryBlock.Text>().map { it.text })
                .containsExactly("First", "A 🌷 flower today").inOrder()
        }
    }

    private suspend fun TestScope.withEditor(
        block: suspend (EditorViewModel, RoomJournalRepository) -> Unit,
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, DaybookDatabase::class.java).build()
        val imageStore = ImageStore(context)
        val repository = RoomJournalRepository(database, imageStore)
        val settings = SettingsRepository(context)
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val editor = EditorViewModel(
            repository,
            imageStore,
            RecentlyDeletedHolder(repository),
            settings,
            VoiceInputController(
                settings,
                VoiceRecognizer(context, VoiceModelDownloader(context, settings)),
                SystemVoiceRecognizer(context),
            ),
            SavedStateHandle(),
        )
        try {
            runCurrent()
            block(editor, repository)
        } finally {
            editor.viewModelScope.cancel()
            runCurrent()
            database.close()
            Dispatchers.resetMain()
        }
    }
}
