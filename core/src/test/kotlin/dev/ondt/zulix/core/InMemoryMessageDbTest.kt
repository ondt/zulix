package dev.ondt.zulix.core

import dev.ondt.zulix.core.store.InMemoryMessageDb
import dev.ondt.zulix.core.store.MessageDb
import dev.ondt.zulix.core.store.MessageDbContract

class InMemoryMessageDbTest : MessageDbContract() {
    override fun create(): MessageDb = InMemoryMessageDb()
}
