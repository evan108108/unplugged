package com.unplugged.network

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Scans for Tuya device APs (SmartLife-XXXX or A-XXXX patterns).
 */
class WifiScanner(private val context: Context) {

    private val wifiManager: WifiManager by lazy {
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    }

    /**
     * Scan for SmartLife-XXXX APs (pre-exploit device AP mode).
     */
    fun scanForSmartLifeAPs(): Flow<List<ScanResult>> = scanForPattern("SmartLife-")

    /**
     * Scan for A-XXXX APs (post-exploit device AP mode).
     */
    fun scanForExploitedAPs(): Flow<List<ScanResult>> = scanForPattern("A-")

    private fun scanForPattern(prefix: String): Flow<List<ScanResult>> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val results = wifiManager.scanResults.filter { it.SSID.startsWith(prefix) }
                trySend(results)
            }
        }

        context.registerReceiver(
            receiver,
            IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        )

        wifiManager.startScan()

        awaitClose {
            context.unregisterReceiver(receiver)
        }
    }
}
