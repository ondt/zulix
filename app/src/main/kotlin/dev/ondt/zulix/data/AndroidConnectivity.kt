package dev.ondt.zulix.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.session.Connectivity
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject
import javax.inject.Singleton

/** Watches the phone's default network, for whether it counts data and whether the app can use it. */
@Singleton
class AndroidConnectivity @Inject constructor(@ApplicationContext private val context: Context) : Connectivity {
    override val isUnmetered: Flow<Boolean> = callbackFlow {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        fun NetworkCapabilities?.isUnmetered() = this?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                trySend(capabilities.isUnmetered())
            }

            override fun onLost(network: Network) {
                trySend(false)
            }
        }
        trySend(manager.getNetworkCapabilities(manager.activeNetwork).isUnmetered())
        manager.registerDefaultNetworkCallback(callback)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()

    /**
     * Online once the default network reaches the internet (Android checked it) and isn't
     * blocked for the app. Android blocks it for apps in the background, and Android 15 does
     * so for every app that isn't on screen or running a foreground service.
     */
    override val isOnline: Flow<Boolean> = callbackFlow {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        var capabilities: NetworkCapabilities? = null
        var isBlocked = false
        fun update() {
            val works = capabilities?.run {
                hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            } == true
            trySend(works && !isBlocked)
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                capabilities = networkCapabilities
                update()
            }

            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                isBlocked = blocked
                update()
            }

            override fun onLost(network: Network) {
                capabilities = null
                update()
            }
        }
        // Until the callback says more, which it does at once for the current network.
        capabilities = manager.getNetworkCapabilities(manager.activeNetwork)
        update()
        manager.registerDefaultNetworkCallback(callback)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()
}
