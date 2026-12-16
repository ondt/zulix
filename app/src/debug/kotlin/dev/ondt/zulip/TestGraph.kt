package dev.ondt.zulip

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.ondt.zulip.data.AccountStore

/** Lets whole-app tests prepare an account. Not in release builds. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface TestGraph {
    fun accounts(): AccountStore
}
