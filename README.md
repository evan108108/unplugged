# Unplugged

Cloud-free smart plug flasher for Android. Ports the [tuya-cloudcutter](https://github.com/tuya-cloudcutter/tuya-cloudcutter) exploit to run entirely from a phone — no Linux, no Raspberry Pi, no USB WiFi adapter needed.

## What It Does

Unplugged flashes custom firmware (OpenBeken) onto Tuya-based smart plugs over WiFi, enabling direct local Alexa control without any cloud dependency. The app walks you through a step-by-step wizard:

1. Connect to the plug's AP (SmartLife-XXXX)
2. Send the cloudcutter exploit payload via UDP
3. Direct the plug to connect to your phone's hotspot
4. Serve a fake Tuya cloud (HTTP + MQTT) to activate the device
5. Deliver OpenBeken firmware via OTA update

After flashing, the plug runs OpenBeken with WeMo emulation — Alexa discovers it as a local switch with no skill, no cloud, no hub.

## How It Works

The app implements the full cloudcutter exploit chain in Kotlin:

- **Exploit Engine** — Builds the buffer overflow UDP payload that overwrites the device's credentials via a COP chain targeting `__mf_cmd_process`
- **Fake Cloud Server** — NanoHTTPD server impersonating Tuya's cloud API (url_config, device activation, OTA delivery)
- **MQTT Broker** — Embedded Moquette broker for firmware update triggering and progress monitoring
- **WiFi Management** — WifiNetworkSpecifier for programmatic AP connection on Android 10+

Ships with 12 device profiles covering BK7231N and BK7231T chips with v1.0.2 firmware.

## Known Limitations

**Patched firmware is not exploitable.** The Eightree ET01 (FCC ID: 2A67O-ET01) with firmware v1.0.2 was tested and found to be **patched** against the cloudcutter vulnerability. Despite v1.0.2 not appearing on Tuya's known-patched list, the specific build on the ET01 does not crash when any of the 12 known exploit address sets are sent. This means the vulnerability in `__udp_ap_v3` has been silently patched in this firmware build.

If your device's firmware is patched, the only alternative is serial flashing via UART (requires opening the device and soldering to the chip).

Devices that **should work**:
- Tuya BK7231N/BK7231T devices with genuinely unpatched firmware
- Devices where the SmartLife AP disappears/freezes when the exploit is sent (indicates the payload hit the right address)

## Tech Stack

- Kotlin + Jetpack Compose
- NanoHTTPD (embedded HTTP server)
- Moquette (embedded MQTT broker)
- Eclipse Paho (MQTT client)
- Android API 29+ (Android 10+)

## Building

```bash
# Prerequisites
# - JDK 17
# - Android SDK (API 35, Build-Tools 35.0.0)

# Build
./gradlew assembleDebug

# Install to connected device
adb install app/build/outputs/apk/debug/app-debug.apk
```

## Hotspot Setup

Before flashing, configure your Android hotspot:
- **Network name:** `cloudcutterflash`
- **Password:** `abcdabcd`
- **Band:** 2.4 GHz

The app will tell you when to turn it on.

## References

- [tuya-cloudcutter](https://github.com/tuya-cloudcutter/tuya-cloudcutter) — Original exploit
- [Exploit writeup](https://rb9.nl/posts/2022-03-29-light-jailbreaking-exploiting-tuya-iot-devices/) — Technical details of the vulnerability
- [OpenBeken](https://github.com/openshwprojects/OpenBK7231T_App) — Custom firmware with Alexa support
- [cloudcutter-android](https://github.com/tuya-cloudcutter/cloudcutter-android) — Original Android PoC (Lightleak only)

## License

MIT
