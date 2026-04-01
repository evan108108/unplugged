package com.unplugged.cloud

import io.moquette.broker.Server
import io.moquette.broker.config.MemoryConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Properties

/**
 * Embedded MQTT broker (Moquette) that runs on the hotspot interface.
 * The Tuya device connects here after activation, thinking it's Tuya's MQTT cloud.
 */
class MqttBroker(private val bindAddress: String) {

    private var server: Server? = null

    suspend fun start() = withContext(Dispatchers.IO) {
        val props = Properties().apply {
            setProperty("port", "1883")
            setProperty("host", bindAddress)
            setProperty("allow_anonymous", "true")
            setProperty("netty.mqtt.message_size", "8092")
        }

        server = Server().also {
            it.startServer(MemoryConfig(props))
        }
    }

    fun stop() {
        server?.stopServer()
        server = null
    }

    val isRunning: Boolean get() = server != null
}
