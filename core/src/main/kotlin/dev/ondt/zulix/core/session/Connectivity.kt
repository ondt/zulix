package dev.ondt.zulix.core.session

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Which kind of network the phone is on. */
interface Connectivity {
    /** Whether it's on Wi-Fi, ethernet or another network that doesn't count data. */
    val isUnmetered: Flow<Boolean>

    companion object {
        /** For tests, and wherever data is free. */
        val Unmetered = object : Connectivity {
            override val isUnmetered: Flow<Boolean> = flowOf(true)
        }
    }
}
