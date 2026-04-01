package com.unplugged.model

import android.app.Application
import android.content.Intent
import android.net.wifi.WifiManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.unplugged.cloud.FakeCloudServer
import com.unplugged.cloud.MqttBroker
import com.unplugged.cloud.MqttFlashClient
import com.unplugged.exploit.DeviceProfile
import com.unplugged.exploit.ExploitEngine
import com.unplugged.exploit.TuyaProtocol
import com.unplugged.network.NetworkBinder
import com.unplugged.network.UdpSender
import com.unplugged.network.WifiConnector
import com.unplugged.service.FlashingService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

class FlashViewModel(application: Application) : AndroidViewModel(application) {

    private val _state = MutableStateFlow<FlashState>(FlashState.Welcome)
    val state: StateFlow<FlashState> = _state

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log

    private var allProfiles: List<DeviceProfile> = emptyList()
    private var credentials: DeviceCredentials? = null
    private var wifiConnector: WifiConnector? = null
    private var fakeCloudServer: FakeCloudServer? = null
    private var mqttBroker: MqttBroker? = null
    private var mqttFlashClient: MqttFlashClient? = null
    private var activeProfile: DeviceProfile? = null

    private val context get() = getApplication<Application>()

    companion object {
        const val HOTSPOT_SSID = "cloudcutterflash"
        const val HOTSPOT_PASSWORD = "abcdabcd"
    }

    fun loadProfiles() {
        viewModelScope.launch {
            try {
                val profileFiles = context.assets.list("profiles") ?: emptyArray()
                allProfiles = profileFiles
                    .filter { it.endsWith(".json") }
                    .map { filename ->
                        val json = context.assets.open("profiles/$filename").bufferedReader().readText()
                        DeviceProfile.fromJson(json)
                    }
                log("Loaded ${allProfiles.size} profiles")
            } catch (e: Exception) {
                log("Error loading profiles: ${e.message}")
                _state.value = FlashState.Error("Failed to load profiles: ${e.message}")
            }
        }
    }

    fun advanceTo(state: FlashState) {
        _state.value = state
    }

    fun startExploit() {
        viewModelScope.launch {
            if (allProfiles.isEmpty()) {
                _state.value = FlashState.Error("No profiles loaded")
                return@launch
            }

            _state.value = FlashState.ConnectingToPlug

            // Start foreground service
            context.startForegroundService(Intent(context, FlashingService::class.java))

            try {
                // Connect to plug's AP
                log("Scanning for SmartLife-* AP...")
                wifiConnector = WifiConnector(context)
                val network = wifiConnector!!.connectAndWait("SmartLife-")

                if (network == null) {
                    _state.value = FlashState.Error("Could not connect to plug WiFi", FlashState.PreparePlug)
                    return@launch
                }

                log("Connected to plug AP")

                // Generate credentials (same for all attempts)
                val creds = DeviceCredentials(
                    uuid = ExploitEngine.generateUuid(),
                    authKey = ExploitEngine.generateAuthKey(),
                    secKey = ExploitEngine.generateSecKey(),
                    localKey = ExploitEngine.generateLocalKey(),
                    deviceId = ExploitEngine.generateDeviceId()
                )
                credentials = creds
                log("Generated credentials: uuid=${creds.uuid}")

                // Determine device IP from DHCP gateway
                val wifiManager = context.getSystemService(WifiManager::class.java)
                val gateway = NetworkBinder.getWifiGateway(wifiManager.dhcpInfo)
                log("Device gateway: $gateway")

                // Try ALL profiles in sequence
                for ((index, profile) in allProfiles.withIndex()) {
                    _state.value = FlashState.ExploitRunning(
                        "Trying profile ${index + 1}/${allProfiles.size}: ${profile.slug}"
                    )
                    log("Trying profile ${index + 1}/${allProfiles.size}: ${profile.slug} (${profile.chip})")

                    try {
                        val datagram = ExploitEngine.buildExploitDatagram(profile, creds.uuid, creds.authKey)
                        UdpSender.sendExploit(datagram, gateway)
                        activeProfile = profile
                    } catch (e: Exception) {
                        log("  Skipped (payload error): ${e.message}")
                        continue
                    }

                    // Brief pause between profiles
                    delay(500)
                }

                log("All ${allProfiles.size} profiles sent!")
                log("If exploit worked, the plug should freeze/reboot.")

                // Disconnect from plug AP
                wifiConnector?.disconnect()

                delay(1000)
                _state.value = FlashState.PowerCycleAgain

            } catch (e: Exception) {
                log("Exploit error: ${e.message}")
                _state.value = FlashState.Error("Exploit failed: ${e.message}", FlashState.PreparePlug)
            }
        }
    }

    fun verifyAndReconfigure() {
        viewModelScope.launch {
            _state.value = FlashState.VerifyAndReconfigure

            try {
                // Connect to post-exploit AP (A-XXXX)
                log("Scanning for A-* AP (confirms exploit success)...")
                wifiConnector = WifiConnector(context)
                val network = wifiConnector!!.connectAndWait("A-")

                if (network == null) {
                    _state.value = FlashState.Error(
                        "Could not find A-XXXX AP. The exploit likely did not work with any profile. The firmware may be patched.",
                        FlashState.PowerCycleAgain
                    )
                    return@launch
                }

                log("Connected to post-exploit AP — exploit confirmed!")

                // Send WiFi config to join cloudcutterflash hotspot
                val configDatagram = TuyaProtocol.buildWifiConfigDatagram(HOTSPOT_SSID, HOTSPOT_PASSWORD)
                val wifiManager = context.getSystemService(WifiManager::class.java)
                val gateway = NetworkBinder.getWifiGateway(wifiManager.dhcpInfo)

                UdpSender.sendWifiConfig(configDatagram, gateway)
                log("WiFi config sent — device will join $HOTSPOT_SSID")

                // Disconnect from plug AP
                wifiConnector?.disconnect()

                delay(500)
                _state.value = FlashState.TurnOnHotspot

            } catch (e: Exception) {
                log("Reconfigure error: ${e.message}")
                _state.value = FlashState.Error("Reconfigure failed: ${e.message}", FlashState.PowerCycleAgain)
            }
        }
    }

    fun startFlashing() {
        viewModelScope.launch {
            val creds = credentials ?: run {
                _state.value = FlashState.Error("No credentials — restart the process")
                return@launch
            }

            _state.value = FlashState.Flashing(0, "Starting servers...")

            try {
                val hotspotIp = NetworkBinder.getHotspotIpAddress()
                log("Hotspot IP: $hotspotIp")

                // Copy firmware from assets to cache
                val firmwareFile = File(context.cacheDir, "firmware.ug.bin")
                if (!firmwareFile.exists()) {
                    context.assets.open("firmware/OpenBK7231N.ug.bin").use { input ->
                        firmwareFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                }
                log("Firmware ready: ${firmwareFile.length()} bytes")

                // Get schema from profile
                val schemaJson = activeProfile?.schemas?.values?.firstOrNull()?.toString() ?: "{}"

                // Start MQTT broker
                mqttBroker = MqttBroker(hotspotIp)
                mqttBroker!!.start()
                log("MQTT broker started on $hotspotIp:1883")

                // Start HTTP server
                fakeCloudServer = FakeCloudServer(
                    hostname = hotspotIp,
                    authKey = creds.authKey,
                    secKey = creds.secKey,
                    localKey = creds.localKey,
                    deviceId = creds.deviceId,
                    firmwareFile = firmwareFile,
                    schemaJson = schemaJson,
                    onProgress = { progress ->
                        _state.value = FlashState.Flashing(progress, "Flashing firmware... $progress%")
                    }
                )
                fakeCloudServer!!.start()
                log("HTTP server started on $hotspotIp:80")

                _state.value = FlashState.Flashing(0, "Waiting for device to connect...")

                // Start MQTT flash client
                mqttFlashClient = MqttFlashClient(
                    brokerAddress = hotspotIp,
                    deviceId = creds.deviceId,
                    localKey = creds.localKey,
                    onProgress = { progress ->
                        _state.value = FlashState.Flashing(progress, "Flashing firmware... $progress%")
                        if (progress >= 95) {
                            viewModelScope.launch {
                                log("Flash progress >= 95%, waiting for completion...")
                                delay(15000)
                                cleanup()
                                _state.value = FlashState.Complete
                            }
                        }
                    }
                )
                mqttFlashClient!!.connectAndTriggerFlash()

                // Timeout after 5 minutes
                delay(300_000)
                if (_state.value is FlashState.Flashing) {
                    _state.value = FlashState.Error("Timed out waiting for device", FlashState.TurnOnHotspot)
                    cleanup()
                }

            } catch (e: Exception) {
                log("Flash error: ${e.message}")
                _state.value = FlashState.Error("Flashing failed: ${e.message}", FlashState.TurnOnHotspot)
                cleanup()
            }
        }
    }

    private fun cleanup() {
        fakeCloudServer?.stop()
        fakeCloudServer = null
        mqttFlashClient?.disconnect()
        mqttFlashClient = null
        mqttBroker?.stop()
        mqttBroker = null
        wifiConnector?.disconnect()
        wifiConnector = null
        context.stopService(Intent(context, FlashingService::class.java))
    }

    private fun log(message: String) {
        _log.value = _log.value + message
    }

    override fun onCleared() {
        super.onCleared()
        cleanup()
    }
}
