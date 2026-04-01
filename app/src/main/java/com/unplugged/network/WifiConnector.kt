package com.unplugged.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.PatternMatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

sealed class WifiConnectionResult {
    data class Connected(val network: Network, val ssid: String?) : WifiConnectionResult()
    data object Unavailable : WifiConnectionResult()
    data class Lost(val network: Network) : WifiConnectionResult()
}

/**
 * Connects to WiFi networks using WifiNetworkSpecifier (Android 10+).
 * Shows system bottom-sheet dialog for user confirmation.
 */
class WifiConnector(private val context: Context) {

    private val connectivityManager: ConnectivityManager by lazy {
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    }

    private var activeCallback: ConnectivityManager.NetworkCallback? = null

    /**
     * Connect to an open WiFi AP matching the given SSID prefix.
     * Returns a flow of connection state changes.
     */
    fun connectToOpenAP(ssidPrefix: String): Flow<WifiConnectionResult> = callbackFlow {
        val specifier = WifiNetworkSpecifier.Builder()
            .setSsidPattern(PatternMatcher(ssidPrefix, PatternMatcher.PATTERN_PREFIX))
            .build()

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                connectivityManager.bindProcessToNetwork(network)
                trySend(WifiConnectionResult.Connected(network, null))
            }

            override fun onLost(network: Network) {
                connectivityManager.bindProcessToNetwork(null)
                trySend(WifiConnectionResult.Lost(network))
            }

            override fun onUnavailable() {
                trySend(WifiConnectionResult.Unavailable)
            }
        }

        activeCallback = callback
        connectivityManager.requestNetwork(request, callback)

        awaitClose {
            disconnect()
        }
    }

    /**
     * Connect and wait for a single Connected result.
     */
    suspend fun connectAndWait(ssidPrefix: String): Network? =
        suspendCancellableCoroutine { cont ->
            val specifier = WifiNetworkSpecifier.Builder()
                .setSsidPattern(PatternMatcher(ssidPrefix, PatternMatcher.PATTERN_PREFIX))
                .build()

            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specifier)
                .build()

            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    connectivityManager.bindProcessToNetwork(network)
                    activeCallback = this
                    if (cont.isActive) cont.resume(network)
                }

                override fun onUnavailable() {
                    if (cont.isActive) cont.resume(null)
                }
            }

            connectivityManager.requestNetwork(request, callback)

            cont.invokeOnCancellation {
                try {
                    connectivityManager.unregisterNetworkCallback(callback)
                } catch (_: Exception) {}
            }
        }

    /**
     * Disconnect and unbind from the current network.
     */
    fun disconnect() {
        activeCallback?.let {
            try {
                connectivityManager.unregisterNetworkCallback(it)
            } catch (_: Exception) {}
            activeCallback = null
        }
        connectivityManager.bindProcessToNetwork(null)
    }
}
