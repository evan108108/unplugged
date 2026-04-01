package com.unplugged.model

/**
 * State machine for the flashing wizard.
 * Each state represents a screen in the UI.
 */
sealed class FlashState {
    data object Welcome : FlashState()
    data object HotspotSetup : FlashState()
    data object PreparePlug : FlashState()
    data object ConnectingToPlug : FlashState()
    data class ExploitRunning(val status: String = "Sending exploit...") : FlashState()
    data object PowerCycleAgain : FlashState()
    data object VerifyAndReconfigure : FlashState()
    data object TurnOnHotspot : FlashState()
    data class Flashing(val progress: Int = 0, val status: String = "Waiting for device...") : FlashState()
    data object Complete : FlashState()
    data class Error(val message: String, val retryFrom: FlashState? = null) : FlashState()
}

/**
 * Credentials generated during the exploit, needed for the fake cloud phase.
 */
data class DeviceCredentials(
    val uuid: String,
    val authKey: String,
    val secKey: String,
    val localKey: String,
    val deviceId: String
)
