package dev.icode.mobile.data.setup

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dev.icode.mobile.domain.setup.SetupNetwork
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** The phone's way to the internet as it changes: a page that offers a download says "No internet", or that it is mobile data. */
internal fun Context.phoneNetwork(): Flow<SetupNetwork> = callbackFlow {
    val networks = getSystemService(ConnectivityManager::class.java) ?: return@callbackFlow awaitClose()
    val watch = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            trySend(networkCapabilities.way())
        }

        override fun onLost(network: Network) {
            trySend(SetupNetwork.None)
        }
    }
    // Without any network no callback comes: what is there now is said first.
    trySend(networks.getNetworkCapabilities(networks.activeNetwork)?.way() ?: SetupNetwork.None)
    networks.registerDefaultNetworkCallback(watch)
    awaitClose { networks.unregisterNetworkCallback(watch) }
}.distinctUntilChanged()

private fun NetworkCapabilities.way(): SetupNetwork = when {
    !hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) || !hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> SetupNetwork.None
    hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) -> SetupNetwork.Free
    else -> SetupNetwork.Metered
}
