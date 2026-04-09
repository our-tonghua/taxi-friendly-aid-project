package com.taxifriendlyaid.core.testing

import com.taxifriendlyaid.core.datastore.UserPreferencesRepository
import com.taxifriendlyaid.core.model.ThemeMode
import com.taxifriendlyaid.core.model.UserPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class FakeUserPreferencesRepository(initial: UserPreferences = UserPreferences()) : UserPreferencesRepository {
    private val state = MutableStateFlow(initial)
    override val userPreferences: StateFlow<UserPreferences> = state

    override suspend fun setThemeMode(themeMode: ThemeMode) {
        state.value = state.value.copy(themeMode = themeMode)
    }
}
