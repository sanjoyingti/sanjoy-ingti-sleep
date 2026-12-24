package com.sanjoyingti.sleep.calls

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/** The Wi-Fi that the phone is on, with or without internet. The phone's wireless debugging takes one. */
class Wifi(context: Context) {

    private val networks = context.getSystemService(ConnectivityManager::class.java)

    /** The one in use may be this app's own VPN, so it takes a look at all of them. */
    private val current: Network?
        @Suppress("DEPRECATION")
        get() = networks.allNetworks.firstOrNull { network ->
            networks.getNetworkCapabilities(network)?.run {
                hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            } == true
        }

    val isOn: Boolean get() = current != null

    /**
     * Tells one Wi-Fi from another as well as an app can that may not see its name: by the addresses that its
     * router gives out.
     */
    val mark: String?
        get() = current?.let(networks::getLinkProperties)?.run {
            val routers = routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway?.hostAddress?.substringBefore('%') }
            (routers + dhcpServerAddress?.hostAddress + domains).toSet().filterNotNull().sorted().joinToString(" ")
        }

    /** [isOn], and every change of it. */
    fun watch(): Flow<Boolean> = callbackFlow {
        val watcher = object : ConnectivityManager.NetworkCallback() {
            private val there = mutableSetOf<Network>()

            override fun onAvailable(network: Network) {
                there += network
                trySend(true)
            }

            // By now it may still be on the list that isOn looks at.
            override fun onLost(network: Network) {
                there -= network
                trySend(there.isNotEmpty())
            }
        }
        trySend(isOn)
        networks.registerNetworkCallback(REQUEST, watcher)
        awaitClose { networks.unregisterNetworkCallback(watcher) }
    }.conflate().distinctUntilChanged()

    companion object {
        val REQUEST: NetworkRequest = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
    }
}
