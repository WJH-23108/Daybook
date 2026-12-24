package com.daybook.journal.feature.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daybook.journal.core.util.DayKeys
import com.daybook.journal.domain.model.JournalEntry
import com.daybook.journal.domain.repository.JournalRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import javax.inject.Inject

data class CalendarUiState(
    /** 当前显示的月份，用该月第一天的 dayKey 表示。 */
    val visibleMonth: Int = 0,
    val selectedDay: Int = 0,
    /** 该月每天有几篇，用于打点。 */
    val markers: Map<Int, Int> = emptyMap(),
    val selectedDayEntries: List<JournalEntry> = emptyList(),
    val today: Int = DayKeys.of(System.currentTimeMillis()),
    val isLoading: Boolean = true,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CalendarViewModel @Inject constructor(
    private val repository: JournalRepository,
) : ViewModel() {

    private val today: Int get() = DayKeys.of(System.currentTimeMillis())

    private val _visibleMonth = MutableStateFlow(DayKeys.firstDayOfMonth(today))
    private val _selectedDay = MutableStateFlow(today)

    val uiState: StateFlow<CalendarUiState> =
        combine(_visibleMonth, _selectedDay) { month, day -> month to day }
            .flatMapLatest { (month, day) ->
                combine(
                    repository.observeDayMarkers(
                        fromDayKey = DayKeys.firstDayOfMonth(month),
                        toDayKey = DayKeys.lastDayOfMonth(month),
                    ),
                    repository.observeEntriesOnDay(day),
                ) { markers, entries ->
                    CalendarUiState(
                        visibleMonth = month,
                        selectedDay = day,
                        markers = markers,
                        selectedDayEntries = entries,
                        today = today,
                        isLoading = false,
                    )
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = CalendarUiState(visibleMonth = DayKeys.firstDayOfMonth(today), selectedDay = today),
            )

    fun showPreviousMonth() {
        _visibleMonth.update { DayKeys.firstDayOfMonth(DayKeys.plusMonths(it, -1)) }
    }

    fun showNextMonth() {
        _visibleMonth.update { DayKeys.firstDayOfMonth(DayKeys.plusMonths(it, 1)) }
    }

    fun selectDay(dayKey: Int) {
        _selectedDay.value = dayKey
        // 点到的日子可能不在当前显示的月份里（理论上不会，但保持一致性）
        val monthOfDay = DayKeys.firstDayOfMonth(dayKey)
        if (_visibleMonth.value != monthOfDay) {
            _visibleMonth.value = monthOfDay
        }
    }

    /** 右上角「回到今天」：月份和选中日一起复位。 */
    fun goToToday() {
        _selectedDay.value = today
        _visibleMonth.value = DayKeys.firstDayOfMonth(today)
    }
}
