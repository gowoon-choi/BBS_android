package com.gowoon.data.di

import com.gowoon.genai.OnDevicePromptGenerator
import com.gowoon.genai.PromptGenerator
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal object GenAiModule {
    @Provides
    @Singleton
    fun providePromptGenerator(): PromptGenerator = OnDevicePromptGenerator()
}
