package dev.ondt.zulip

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.ondt.zulip.data.AccountStore
import dev.ondt.zulip.data.LoginRepository
import dev.ondt.zulip.ui.home.HomeTabs

/** Lets whole-app tests prepare and check accounts. Not in release builds. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface TestGraph {
    fun accounts(): AccountStore
    fun logins(): LoginRepository
    fun homeTabs(): HomeTabs
}
