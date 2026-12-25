package dev.ondt.zulix.push

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class PushModule {
    @Binds
    abstract fun tokenSource(source: PlayServicesTokenSource): PushTokenSource
}
