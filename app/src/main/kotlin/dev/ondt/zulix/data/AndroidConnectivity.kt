package dev.ondt.zulix.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.ondt.zulix.core.session.Connectivity
import dev.ondt.zulix.data.debug.NetworkKind
import dev.ondt.zulix.data.debug.NetworkSimulation
import dev.ondt.zulix.data.debug.Simulation
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject
import javax.inject.Singleton

/** Watches the phone's default network, for whether it counts data and whether the app can use it. */
@Singleton
class AndroidConnectivity @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val simulation: NetworkSimulation,
) : Connectivity {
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
    }.butNotOffline()

    /** Not while the debug page simulates that there's no network. */
    private fun Flow<Boolean>.butNotOffline() =
        combine(simulation.modes) { works, simulation -> works && simulation != Simulation.OFFLINE }.distinctUntilChanged()

    /** For the connection log. Android calls when it changes; nothing is asked. */
    val kind: Flow<NetworkKind> = watch { capabilities, isBlocked ->
        when {
            capabilities == null -> NetworkKind.NONE
            isBlocked -> NetworkKind.BLOCKED
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkKind.WIFI
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkKind.MOBILE_DATA
            else -> NetworkKind.OTHER
        }
    }

    /**
     * Online once the default network reaches the internet (Android checked it) and isn't
     * blocked for the app. Android blocks it for apps in the background, and Android 15 does
     * so for every app that isn't on screen or running a foreground service.
     */
    override val isOnline: Flow<Boolean> = watch { capabilities, isBlocked ->
        val works = capabilities?.run {
            hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } == true
        works && !isBlocked
    }.butNotOffline()

    /** What [read] makes of the default network, if there's one, and of whether it's blocked for the app. */
    private fun <T> watch(read: (NetworkCapabilities?, isBlocked: Boolean) -> T): Flow<T> = callbackFlow {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        var capabilities: NetworkCapabilities? = null
        var isBlocked = false
        fun update() {
            trySend(read(capabilities, isBlocked))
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
