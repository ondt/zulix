package dev.ondt.zulix

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.ondt.zulix.data.AccountStore
import dev.ondt.zulix.data.LoginRepository
import dev.ondt.zulix.ui.home.HomeTabs

/** Lets whole-app tests prepare and check accounts. Not in release builds. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface TestGraph {
    fun accounts(): AccountStore
    fun logins(): LoginRepository
    fun homeTabs(): HomeTabs
}
