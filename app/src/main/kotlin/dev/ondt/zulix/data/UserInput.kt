package dev.ondt.zulix.data

import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** Whether you touched or typed in the app since the server last heard you were active. */
@Singleton
class UserInput @Inject constructor() {
    val happened = AtomicBoolean(false)
}
