package com.sanjoyingti.sleep.calls

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.TelephonyNetworkSpecifier
import android.telephony.SubscriptionManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Watches the connection that phones use for calls over 4G and 5G. Any app may see whether it is there. With
 * Jio, which has nothing older, no call gets in without it.
 */
class CallLine(context: Context) {

    private val seen = ConcurrentHashMap<Network, Int>()
    private val _open = MutableStateFlow<Set<Int>>(emptySet())

    /** The SIMs that have the connection, by Android's number for them. */
    val open: StateFlow<Set<Int>> = _open

    fun isOpen(subscription: Int): Boolean = open.value.any { it == subscription || it == UNKNOWN }

    private val watcher = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, can: NetworkCapabilities) {
            seen[network] = (can.networkSpecifier as? TelephonyNetworkSpecifier)?.subscriptionId ?: UNKNOWN
            _open.value = seen.values.toSet()
        }

        override fun onLost(network: Network) {
            seen.remove(network)
            _open.value = seen.values.toSet()
        }
    }

    init {
        val calls = NetworkRequest.Builder()
            .clearCapabilities()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_IMS)
            .build()
        // Android limits how many of these an app may have. Without one the app cannot tell, and says so.
        runCatching { context.getSystemService(ConnectivityManager::class.java).registerNetworkCallback(calls, watcher) }
    }

    private companion object {
        const val UNKNOWN = SubscriptionManager.INVALID_SUBSCRIPTION_ID
    }
}
