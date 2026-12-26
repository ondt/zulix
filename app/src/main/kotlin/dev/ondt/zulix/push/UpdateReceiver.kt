package dev.ondt.zulix.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.ondt.zulix.data.AppScope
import dev.ondt.zulix.data.debug.StartTimes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Has the server's record checked after every update of the app, with the push token asked for again. */
class UpdateReceiver : BroadcastReceiver() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun registrar(): PushRegistrar

        @AppScope fun appScope(): CoroutineScope
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        StartTimes.runsWithoutScreen()
        val dependencies = EntryPointAccessors.fromApplication(context, Dependencies::class.java)
        val result = goAsync()
        dependencies.appScope().launch {
            try {
                dependencies.registrar().requestRegistrations()
            } finally {
                result.finish()
            }
        }
    }
}
