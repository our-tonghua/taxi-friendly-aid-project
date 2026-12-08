package com.taxifriendlyaid.core.network.di

import com.taxifriendlyaid.core.common.coroutines.DispatcherProvider
import com.taxifriendlyaid.core.network.BackendConfig
import com.taxifriendlyaid.core.network.BackendHealthChecker
import com.taxifriendlyaid.core.network.BuildConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.storage.Storage
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun provideBackendConfig(): BackendConfig = BackendConfig(
        supabaseUrl = BuildConfig.SUPABASE_URL,
        supabaseAnonKey = BuildConfig.SUPABASE_ANON_KEY,
    )

    @Provides
    fun provideBackendHealthChecker(config: BackendConfig, dispatchers: DispatcherProvider): BackendHealthChecker =
        BackendHealthChecker(config, dispatchers)

    /**
     * The one authenticated client for Auth, PostgREST and Storage. Realtime
     * and Functions are installed in the phases that first use them.
     *
     * Injecting this with an unusable configuration is a programming error:
     * callers reach it only after [BackendConfig.isUsable] has been checked at
     * startup, so it fails fast with the specific problem instead of producing
     * confusing network errors later.
     */
    @Provides
    @Singleton
    fun provideSupabaseClient(config: BackendConfig): SupabaseClient {
        check(config.isUsable) { "Backend is not configured: ${config.problem()}" }
        return createSupabaseClient(
            supabaseUrl = config.supabaseUrl.trim(),
            supabaseKey = config.supabaseAnonKey.trim(),
        ) {
            install(Auth)
            install(Postgrest)
            install(Storage)
        }
    }
}
