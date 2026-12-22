package ch.nutrisnap.app.utils

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

class NetworkMonitor(context: Context) {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    /**
     * Folgt nur dem Netz, das Android gerade benutzt. Vorher hiess es «Kein Internet», sobald irgendein
     * Netz wegfiel: im WLAN zum Beispiel jedes Mal, wenn kurz danach der Mobilfunk abgebaut wurde.
     */
    val isOnline: Flow<Boolean> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                trySend(networkCapabilities.hasInternet())
            }

            /** Kommt beim Standardnetz nur, wenn kein anderes übernimmt. */
            override fun onLost(network: Network) {
                trySend(false)
            }
        }
        trySend(isCurrentlyOnline())
        cm.registerDefaultNetworkCallback(callback)
        awaitClose { cm.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()

    fun isCurrentlyOnline(): Boolean =
        cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }?.hasInternet() == true

    private fun NetworkCapabilities.hasInternet() = hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}
