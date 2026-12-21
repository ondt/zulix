package dev.ondt.zulix.ui.feed

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import dev.ondt.zulix.core.model.Message

/** A message action that only some builds add to the long-press menu. Release adds none. */
interface ExtraMessageAction {
    @get:StringRes val label: Int

    @get:DrawableRes val icon: Int

    suspend fun run(message: Message)
}

@Module
@InstallIn(SingletonComponent::class)
interface ExtraMessageActionsModule {
    @Multibinds fun extraMessageActions(): Set<ExtraMessageAction>
}
