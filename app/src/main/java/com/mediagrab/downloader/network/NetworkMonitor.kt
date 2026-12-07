package com.mediagrab.downloader.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class NetState(val online: Boolean, val unmetered: Boolean)

/** Tracks connectivity so downloads can wait for a network (or Wi-Fi) and resume on their own. */
class NetworkMonitor(context: Context) {
    private val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private val _state = MutableStateFlow(snapshot())
    val state: StateFlow<NetState> = _state

    init {
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = update()
                override fun onLost(network: Network) = update()
                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = update()
            })
        } catch (ignored: Exception) {
            // Without the callback the state simply stays at its last value.
        }
    }

    private fun update() {
        _state.value = snapshot()
    }

    private fun snapshot(): NetState {
        val network = cm.activeNetwork ?: return NetState(online = false, unmetered = false)
        val caps = cm.getNetworkCapabilities(network) ?: return NetState(online = false, unmetered = false)
        val online = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        return NetState(online, unmetered)
    }
}
