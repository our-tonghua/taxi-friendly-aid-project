package com.taxifriendlyaid.app.di

import com.taxifriendlyaid.core.common.coroutines.DefaultDispatcherProvider
import com.taxifriendlyaid.core.common.coroutines.DispatcherProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    fun provideDispatcherProvider(): DispatcherProvider = DefaultDispatcherProvider

    /** Rules such as "the license must not have expired" read today's date from here, so tests can fix it. */
    @Provides
    fun provideClock(): Clock = Clock.systemDefaultZone()
}
