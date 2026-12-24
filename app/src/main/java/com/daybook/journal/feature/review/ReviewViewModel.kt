package com.daybook.journal.feature.review

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daybook.journal.domain.model.EntryDetail
import com.daybook.journal.domain.repository.JournalRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ReviewUiState(
    val detail: EntryDetail? = null,
    val isLoading: Boolean = true,
    val canShuffle: Boolean = false,
)

/** 随机回顾：抽一条历史日记，只读展示，可换一条或跳去编辑。 */
@HiltViewModel
class ReviewViewModel @Inject constructor(
    private val repository: JournalRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ReviewUiState())
    val uiState: StateFlow<ReviewUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            repository.observeStats().collect { stats ->
                _uiState.update { it.copy(canShuffle = stats.entryCount > 1) }
            }
        }
        loadNext()
    }

    fun shuffle() {
        if (!_uiState.value.canShuffle || _uiState.value.isLoading) return
        loadNext()
    }

    private fun loadNext() {
        _uiState.update { it.copy(isLoading = true) }
        viewModelScope.launch {
            val previousId = _uiState.value.detail?.entry?.id
            val entry = repository.randomEntry(excludingId = previousId)
                ?: previousId?.let { repository.randomEntry() }
            val detail = entry?.let { repository.getDetail(it.id) }
            _uiState.update { it.copy(detail = detail, isLoading = false) }
        }
    }
}
