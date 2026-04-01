package com.unplugged.cloud

import com.unplugged.exploit.TuyaCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage

/**
 * MQTT client that publishes the firmware upgrade trigger and monitors flash progress.
 * Connects to the local Moquette broker.
 */
class MqttFlashClient(
    private val brokerAddress: String,
    private val deviceId: String,
    private val localKey: String,
    private val onProgress: (Int) -> Unit = {}
) {
    private var client: MqttClient? = null

    suspend fun connectAndTriggerFlash() = withContext(Dispatchers.IO) {
        val mqttClient = MqttClient("tcp://$brokerAddress:1883", MqttClient.generateClientId(), null)

        val options = MqttConnectOptions().apply {
            isCleanSession = true
            connectionTimeout = 10
            keepAliveInterval = 20
        }

        mqttClient.connect(options)
        client = mqttClient

        // Subscribe to all topics to monitor device messages
        mqttClient.subscribe("#") { topic, message ->
            handleMessage(topic, message)
        }

        // Wait 2 seconds for device to complete activation, then trigger OTA
        delay(2000)

        // Publish firmware update trigger
        val triggerJson = """{"data":{"firmwareType":0},"protocol":15,"t":${System.currentTimeMillis() / 1000}}"""
        val encrypted = TuyaCipher.encryptMqttPayload(triggerJson, localKey)

        val msg = MqttMessage(encrypted).apply { qos = 1 }
        mqttClient.publish("smart/device/in/$deviceId", msg)
    }

    private fun handleMessage(topic: String, message: MqttMessage) {
        try {
            val payload = message.payload
            // Try to decrypt and parse progress
            if (payload.size > 15) {
                // Protocol 2.2 format: "2.2" + CRC32(4) + timestamp(8) + encrypted
                val prefix = String(payload.copyOfRange(0, 3))
                if (prefix == "2.2") {
                    val encrypted = payload.copyOfRange(15, payload.size)
                    val decrypted = String(TuyaCipher.decrypt(encrypted, localKey.toByteArray()))
                    val progressMatch = Regex(""""progress":\s*(\d+)""").find(decrypted)
                    progressMatch?.groupValues?.get(1)?.toIntOrNull()?.let { onProgress(it) }
                }
            }
        } catch (_: Exception) {
            // Not all messages are parseable
        }
    }

    fun disconnect() {
        try {
            client?.disconnect()
            client?.close()
        } catch (_: Exception) {}
        client = null
    }
}
