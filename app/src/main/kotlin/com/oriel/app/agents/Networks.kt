package com.oriel.app.agents

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** Which network the app uses. */
class Networks @Inject constructor(@ApplicationContext context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private var watcher: ConnectivityManager.NetworkCallback? = null

    /** `onChange` gets `null` while there is none. */
    fun watch(onChange: (id: String?, kind: String) -> Unit) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var isBlocked = false
            private var current: Pair<String, String>? = null

            override fun onCapabilitiesChanged(network: Network, can: NetworkCapabilities) {
                val isMobile = can.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                current = network.toString() to if (isMobile) "mobile" else "other"
                tell()
            }

            /** The phone rests, and does not let this app use the network. */
            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                isBlocked = blocked
                tell()
            }

            override fun onLost(network: Network) {
                current = null
                tell()
            }

            private fun tell() {
                val (id, kind) = current?.takeIf { !isBlocked } ?: return onChange(null, "")
                onChange(id, kind)
            }
        }
        manager.registerDefaultNetworkCallback(callback)
        watcher = callback
    }

    fun ignore() {
        watcher?.let(manager::unregisterNetworkCallback)
        watcher = null
    }
}
