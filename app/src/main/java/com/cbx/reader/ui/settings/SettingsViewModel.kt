package com.cbx.reader.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.cbx.reader.data.repository.ComicRepository
import com.cbx.reader.domain.model.ReadingMode
import com.cbx.reader.domain.model.ThemeMode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val readingMode: ReadingMode = ReadingMode.HORIZONTAL
)

class SettingsViewModel(
    private val repository: ComicRepository
) : ViewModel() {

    val uiState: StateFlow<SettingsUiState> = combine(
        repository.themeMode,
        repository.readingMode
    ) { theme, reading ->
        SettingsUiState(
            themeMode = theme,
            readingMode = reading
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState()
    )

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            repository.setThemeMode(mode)
        }
    }

    fun setReadingMode(mode: ReadingMode) {
        viewModelScope.launch {
            repository.setReadingMode(mode)
        }
    }

    class Factory(
        private val repository: ComicRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(repository) as T
        }
    }
}
