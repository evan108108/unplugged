package com.unplugged.cloud

import com.unplugged.exploit.TuyaCipher
import com.unplugged.exploit.hexToByteArray
import com.unplugged.exploit.toHexString
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.File

/**
 * Fake Tuya cloud HTTP server that runs on the hotspot interface.
 * Handles device activation, configuration, and firmware delivery.
 *
 * Listens on port 80. The device connects after joining the cloudcutterflash hotspot
 * and hits these endpoints thinking it's talking to Tuya's cloud.
 */
class FakeCloudServer(
    hostname: String,
    private val authKey: String,
    private val secKey: String,
    private val localKey: String,
    private val deviceId: String,
    private val firmwareFile: File?,
    private val schemaJson: String,
    private val onProgress: (Int) -> Unit = {}
) : NanoHTTPD(hostname, 80) {

    private val serverIp = hostname

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri
        val method = session.method

        return try {
            when {
                uri.contains("url_config") -> handleUrlConfig()
                uri == "/d.json" -> handleDeviceApi(session)
                uri.startsWith("/files/") -> handleFirmwareDownload(session)
                else -> newFixedLengthResponse(
                    Response.Status.OK,
                    "application/json",
                    """{"success":true,"t":${timestamp()}}"""
                )
            }
        } catch (e: Exception) {
            newFixedLengthResponse(
                Response.Status.INTERNAL_ERROR,
                "text/plain",
                "Error: ${e.message}"
            )
        }
    }

    /**
     * POST /v1/url_config or /v2/url_config
     * Returns URLs pointing all services to our fake server.
     */
    private fun handleUrlConfig(): Response {
        val body = """
        {
            "caArr": null,
            "httpUrl": {"addr": "http://$serverIp/d.json", "ips": ["$serverIp"]},
            "mqttUrl": {"addr": "$serverIp:1883", "ips": ["$serverIp"]},
            "ttl": 600
        }
        """.trimIndent()

        return jsonResponse(body)
    }

    /**
     * POST /d.json?a=<endpoint>
     * All device API calls come here. Request body is AES-ECB encrypted.
     */
    private fun handleDeviceApi(session: IHTTPSession): Response {
        val params = session.parms
        val endpoint = params["a"] ?: session.queryParameterString?.substringAfter("a=")?.substringBefore("&") ?: ""

        // Read POST body
        val bodyMap = mutableMapOf<String, String>()
        session.parseBody(bodyMap)
        val postData = bodyMap["postData"] ?: session.parms["data"] ?: ""

        return when (endpoint) {
            "tuya.device.active" -> handleActivation(postData)
            "tuya.device.uuid.pskkey.get" -> handlePskKeyGet()
            "tuya.device.dynamic.config.get" -> handleDynamicConfig()
            "tuya.device.upgrade.get",
            "tuya.device.upgrade.silent.get" -> handleUpgradeGet()
            "tuya.device.upgrade.status.update" -> {
                // Parse progress if available
                try {
                    val decrypted = decryptRequest(postData, secKey)
                    val progressMatch = Regex(""""progress":\s*(\d+)""").find(decrypted)
                    progressMatch?.groupValues?.get(1)?.toIntOrNull()?.let { onProgress(it) }
                } catch (_: Exception) {}
                successResponse()
            }
            else -> successResponse()
        }
    }

    /**
     * tuya.device.active — Main activation endpoint.
     * Decrypted with AuthKey, responds with device credentials.
     */
    private fun handleActivation(postData: String): Response {
        val t = timestamp()
        val result = """
        {
            "schema": ${schemaJson.ifEmpty { "\"{}\"" }},
            "devId": "$deviceId",
            "resetFactory": false,
            "timeZone": "+00:00",
            "capability": 1025,
            "secKey": "$secKey",
            "stdTimeZone": "+00:00",
            "schemaId": "0000000000",
            "dstIntervals": [],
            "localKey": "$localKey"
        }
        """.trimIndent()

        return encryptedResponse(result, authKey, t)
    }

    private fun handlePskKeyGet(): Response {
        val result = """{"pskKey":"NA"}"""
        return encryptedResponse(result, authKey, timestamp())
    }

    private fun handleDynamicConfig(): Response {
        val result = """{"validTime":1800,"time":${timestamp()},"config":{}}"""
        return encryptedResponse(result, secKey, timestamp())
    }

    /**
     * tuya.device.upgrade.get — Tells the device where to download firmware.
     */
    private fun handleUpgradeGet(): Response {
        if (firmwareFile == null || !firmwareFile.exists()) {
            return successResponse()
        }

        val firmwareBytes = firmwareFile.readBytes()
        val hmac = TuyaCipher.firmwareHmac(firmwareBytes, secKey)

        val result = """
        {
            "url": "http://$serverIp:80/files/${firmwareFile.name}",
            "hmac": "${hmac.uppercase()}",
            "version": "9.0.0",
            "size": "${firmwareFile.length()}",
            "type": 0
        }
        """.trimIndent()

        return encryptedResponse(result, secKey, timestamp())
    }

    /**
     * GET /files/<filename> — Serve the firmware binary.
     * Supports Range headers for partial downloads.
     */
    private fun handleFirmwareDownload(session: IHTTPSession): Response {
        if (firmwareFile == null || !firmwareFile.exists()) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "No firmware")
        }

        val rangeHeader = session.headers["range"]
        val fileBytes = firmwareFile.readBytes()

        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            val range = rangeHeader.removePrefix("bytes=")
            val parts = range.split("-")
            val start = parts[0].toLongOrNull() ?: 0
            val end = if (parts.size > 1 && parts[1].isNotEmpty()) {
                parts[1].toLongOrNull() ?: (fileBytes.size - 1).toLong()
            } else {
                (fileBytes.size - 1).toLong()
            }

            val length = (end - start + 1).toInt()
            val slice = fileBytes.copyOfRange(start.toInt(), (end + 1).toInt())

            val response = newFixedLengthResponse(
                Response.Status.PARTIAL_CONTENT,
                "application/octet-stream",
                ByteArrayInputStream(slice),
                length.toLong()
            )
            response.addHeader("Content-Range", "bytes $start-$end/${fileBytes.size}")
            response.addHeader("Accept-Ranges", "bytes")
            return response
        }

        return newFixedLengthResponse(
            Response.Status.OK,
            "application/octet-stream",
            ByteArrayInputStream(fileBytes),
            fileBytes.size.toLong()
        )
    }

    // --- Helpers ---

    private fun decryptRequest(hexData: String, key: String): String {
        return try {
            TuyaCipher.decryptFromHex(hexData, key)
        } catch (_: Exception) {
            "{}"
        }
    }

    private fun encryptedResponse(resultJson: String, key: String, t: Long): Response {
        val encryptedResult = TuyaCipher.encryptToBase64(resultJson, key)
        val sign = TuyaCipher.signResponse(encryptedResult, t, key)

        val body = """{"result":"$encryptedResult","t":$t,"success":true,"sign":"$sign"}"""
        return jsonResponse(body)
    }

    private fun successResponse(): Response {
        return jsonResponse("""{"success":true,"t":${timestamp()}}""")
    }

    private fun jsonResponse(body: String): Response {
        return newFixedLengthResponse(Response.Status.OK, "application/json", body)
    }

    private fun timestamp(): Long = System.currentTimeMillis() / 1000
}
