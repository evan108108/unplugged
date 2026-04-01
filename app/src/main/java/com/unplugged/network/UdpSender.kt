package com.unplugged.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Sends raw UDP datagrams to the Tuya device on port 6669.
 */
object UdpSender {

    private const val TUYA_UDP_PORT = 6669

    /**
     * Send the exploit datagram 5 times with 200ms delay.
     */
    suspend fun sendExploit(datagram: ByteArray, targetIp: String) {
        repeat(5) {
            sendDatagram(datagram, targetIp, TUYA_UDP_PORT)
            delay(200)
        }
    }

    /**
     * Send the WiFi config datagram 4 times with 50ms delay.
     */
    suspend fun sendWifiConfig(datagram: ByteArray, targetIp: String) {
        repeat(4) {
            sendDatagram(datagram, targetIp, TUYA_UDP_PORT)
            delay(50)
        }
    }

    private suspend fun sendDatagram(data: ByteArray, host: String, port: Int) {
        withContext(Dispatchers.IO) {
            val socket = DatagramSocket()
            try {
                val address = InetAddress.getByName(host)
                val packet = DatagramPacket(data, data.size, address, port)
                socket.send(packet)
            } finally {
                socket.close()
            }
        }
    }
}
