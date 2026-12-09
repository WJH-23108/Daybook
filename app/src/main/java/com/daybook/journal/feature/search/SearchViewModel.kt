package com.daybook.journal.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daybook.journal.domain.model.JournalEntry
import com.daybook.journal.domain.repository.JournalRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class SearchUiState(
    val results: List<JournalEntry> = emptyList(),
    /** 有关键词时才显示结果区。 */
    val isSearching: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val repository: JournalRepository,
) : ViewModel() {

    private val _query = MutableStateFlow("")

    /**
     * 给输入框用的**即时**值，供页面初始化时取一次初值。
     *
     * 页面本身应当把输入框的值放在 UI 本地（见 `SearchScreen`），不要直接绑这个 Flow：
     * 受控输入框的值必须与输入同帧更新，绕一趟 StateFlow 会引入一帧延迟，
     * 表现为吞字与光标回跳。
     */
    val query: StateFlow<String> = _query.asStateFlow()

    val uiState: StateFlow<SearchUiState> = _query
        .debounce(SEARCH_DEBOUNCE_MS)
        .flatMapLatest { raw ->
            val keyword = raw.trim()
            val source = if (keyword.isBlank()) {
                flowOf(emptyList())
            } else {
                repository.search(keyword)
            }
            source.map { entries ->
                SearchUiState(results = entries, isSearching = keyword.isNotBlank())
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = SearchUiState(),
        )

    fun onQueryChange(value: String) {
        _query.value = value
    }

    private companion object {
        /** 只在查库前节流；输入框本身走即时值。 */
        const val SEARCH_DEBOUNCE_MS = 250L
    }
}
