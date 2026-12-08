package com.taxifriendlyaid.core.data.di

import com.taxifriendlyaid.core.data.auth.SupabaseAuthRepository
import com.taxifriendlyaid.core.data.driver.SupabaseDriverOnboardingRepository
import com.taxifriendlyaid.core.data.profile.SupabaseProfileRepository
import com.taxifriendlyaid.core.domain.auth.AuthRepository
import com.taxifriendlyaid.core.domain.driver.DriverOnboardingRepository
import com.taxifriendlyaid.core.domain.profile.ProfileRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
internal abstract class DataModule {
    @Binds
    abstract fun bindAuthRepository(repository: SupabaseAuthRepository): AuthRepository

    @Binds
    abstract fun bindProfileRepository(repository: SupabaseProfileRepository): ProfileRepository

    @Binds
    abstract fun bindDriverOnboardingRepository(
        repository: SupabaseDriverOnboardingRepository,
    ): DriverOnboardingRepository
}
