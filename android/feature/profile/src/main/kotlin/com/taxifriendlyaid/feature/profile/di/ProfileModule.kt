package com.taxifriendlyaid.feature.profile.di

import com.taxifriendlyaid.feature.profile.driver.document.ContentResolverDocumentReader
import com.taxifriendlyaid.feature.profile.driver.document.DocumentFileReader
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
internal abstract class ProfileModule {
    @Binds
    abstract fun bindDocumentFileReader(reader: ContentResolverDocumentReader): DocumentFileReader
}
