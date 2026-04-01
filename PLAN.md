# Unplugged — Cloud-Free Smart Plug Flasher for Android

## Overview

An Android app (Kotlin) that ports the tuya-cloudcutter exploit to run entirely from a Samsung phone. No Linux, no Raspberry Pi, no USB WiFi adapter. Flash custom firmware onto Eightree ET01 smart plugs over WiFi, enabling direct local Alexa control without any cloud dependency.

**Target device:** Eightree ET01 (4-pack), firmware v1.0.2, likely BK7231N chip
**Target phone:** Samsung Galaxy (Android 10+), 2.4GHz WiFi
**Target firmware:** OpenBeken (with Wemo emulation for native Alexa discovery)

---

## Architecture

```
┌─────────────────────────────────────────────────────┐
│                   Unplugged App                      │
│                                                      │
│  ┌──────────┐  ┌──────────┐  ┌───────────────────┐  │
│  │ WiFi     │  │ Exploit  │  │ Fake Cloud Server │  │
│  │ Scanner  │  │ Engine   │  │                   │  │
│  │          │  │          │  │ - HTTP (NanoHTTPD) │  │
│  │ WifiMgr  │  │ UDP 6669 │  │ - MQTT (Moquette) │  │
│  │ + Specif │  │ payloads │  │ - DNS (wildcard)  │  │
│  └──────────┘  └──────────┘  │ - OTA file server │  │
│                               └───────────────────┘  │
│  ┌──────────────────────────────────────────────┐    │
│  │            Step-by-Step UI Wizard             │    │
│  └──────────────────────────────────────────────┘    │
└─────────────────────────────────────────────────────┘

Flow:
  Phone ──WiFi──► Plug AP (SmartLife-XXXX)     Phase 1-2: Exploit
  Phone ──WiFi──► Plug AP (A-XXXX)             Phase 3: Reconfigure
  Plug  ──WiFi──► Phone Hotspot (cloudcutterflash)  Phase 4-6: Flash
```

---

## The Exploit Protocol (What the App Must Do)

### Phase 1: Discovery & Connection
- Scan for open WiFi APs matching `SmartLife-*` or `A-*` pattern
- Connect using `WifiNetworkSpecifier` (system dialog confirms)
- Validate gateway is `192.168.175.1` (or `.176.1` / `.43.1`)

### Phase 2: Buffer Overflow Exploit
- Send crafted UDP datagram to `192.168.175.1:6669`
- Packet format: 16-byte header (`0x55AA` magic) + JSON payload + 8-byte tail (CRC32 + `0xAA55`)
- JSON payload contains overflow in `token` field that overwrites `finish_cb` function pointer
- COP chain redirects execution to `__mf_cmd_process` which writes attacker's UUID/AuthKey to flash
- Send 5x with 200ms delay between each
- Addresses come from device profile JSON (firmware-version-specific)

### Phase 3: Reconfigure Device WiFi
- User power-cycles plug back into AP mode
- App reconnects to AP (should now be `A-XXXX` confirming exploit success)
- Send normal UDP config message to port 6669:
  ```json
  {"ssid": "cloudcutterflash", "token": "AAAAAAAA", "passwd": "abcdabcd"}
  ```
- Send 4x with 50ms delay

### Phase 4: Fake Cloud Infrastructure
- User enables pre-configured hotspot (SSID: `cloudcutterflash`, password: `abcdabcd`, 2.4GHz)
- App starts on the hotspot interface:
  - **HTTP server** (NanoHTTPD, port 80) — serves API endpoints + firmware file
  - **MQTT broker** (Moquette, port 1883) — anonymous access
  - **DNS not needed** — Android hotspot already acts as DNS; we just need HTTP endpoints to respond correctly on any hostname

### Phase 5: Device Activation (Fake Tuya Cloud)
- Device connects to hotspot, hits HTTP endpoints:
  1. `POST /v1/url_config` or `/v2/url_config` — return URLs pointing to `10.204.0.1` (hotspot IP)
  2. `POST /d.json?a=tuya.device.active` — AES-128-ECB encrypted with AuthKey, return device config
  3. `POST /d.json?a=tuya.device.uuid.pskkey.get` — return `{"pskKey": "NA"}`
  4. Various other schema endpoints — return success responses
- All request bodies are AES-ECB encrypted (key = first 16 bytes of AuthKey), hex-encoded
- All responses are AES-ECB encrypted, base64-encoded, with MD5 signature

### Phase 6: OTA Firmware Delivery
- Device calls `tuya.device.upgrade.get` — respond with firmware URL + HMAC
- HMAC = `HMAC-SHA256(sec_key, SHA256(firmware).hex().upper())`
- Device downloads firmware via HTTP GET with Range headers
- App publishes MQTT trigger on `smart/device/in/<device_id>` (protocol 15)
- MQTT messages encrypted: `"2.2" + CRC32 + timestamp + AES_ECB(payload, local_key)`
- Device reports progress via MQTT; wait for 95%+ then done

---

## Tech Stack

| Component | Choice | Why |
|---|---|---|
| Language | Kotlin | Native Android, good crypto/networking libs |
| Min SDK | API 29 (Android 10) | WifiNetworkSpecifier requires it |
| HTTP Server | NanoHTTPD | Tiny (~50KB), battle-tested on Android, port 80 works without root |
| MQTT Broker | Moquette | Embedded Java MQTT broker, runs in-process |
| MQTT Client | Eclipse Paho | Standard Android MQTT client for publishing OTA triggers |
| HTTP Client | OkHttp | For any outbound requests (if needed) |
| WiFi | WifiNetworkSpecifier | Only reliable programmatic WiFi connection on Android 10+ |
| Crypto | javax.crypto | AES-128-ECB, HMAC-SHA256, MD5, CRC32 — all in stdlib |
| UI | Jetpack Compose | Modern, wizard-style step UI |

---

## Device Profile Strategy

**No ET01-specific cloudcutter profile exists.** Options:

1. **Try generic BK7231N v1.0.2 profile** — `bk7231n-common-user-config-ty-1.0.2-sdk-2.3.1-40.00`
   - Has exploit addresses: `address_finish: 0x1B3A7`, `address_ssid: 0xCC729`
   - Good chance this works if ET01 uses standard BK7231N firmware
2. **If that fails** — need to dump firmware and create a profile
   - Could add Lightleak support to the app as a secondary feature

**Ship with:** Bundle the generic profile + a curated list of common plug profiles in the APK as JSON assets.

---

## Firmware Strategy

**OpenBeken** is the target firmware for the ET01:
- Direct local Alexa control via built-in Wemo emulation (SSDP + UPnP)
- No hub, no cloud, no Home Assistant required
- Post-flash setup: `backlog startDriver SSDP; startDriver Wemo`
- Alexa discovers the plug as a WeMo switch — native on/off control

**Firmware file:** Bundle `OpenBK7231N_x.xx.xxx.ug.bin` in the APK's assets folder.
- Format: `.ug.bin` (Tuya OTA package format) — this is what the stock bootloader expects
- ~300KB–500KB compressed

---

## Android Constraints & Solutions

### Hotspot SSID (Solved)
- Android 10+ cannot set hotspot SSID programmatically (no public API)
- **Solution:** User pre-configures hotspot to `cloudcutterflash` / `abcdabcd` / 2.4GHz
- App shows setup instructions with screenshots before starting

### WiFi Connection (System Dialog)
- `WifiNetworkSpecifier` shows a mandatory system bottom-sheet dialog
- User must tap to confirm connection to `SmartLife-XXXX`
- **Mitigation:** Clear UI instructions, prefix pattern match shows only relevant APs

### Network Binding
- Must bind HTTP/MQTT traffic to correct interface (hotspot vs plug AP)
- Phase 1-3: `bindProcessToNetwork(plugApNetwork)` for UDP to plug
- Phase 4-6: Unbind, let HTTP server bind to hotspot IP (typically `192.168.43.1`)
- Use `NanoHTTPD(hostname, port)` constructor with hotspot IP for interface pinning

### DNS Wildcard
- The exploit requires ALL DNS to resolve to the server IP
- On Android hotspot, the phone IS the DNS server (dnsmasq built into Android)
- **Problem:** Android's dnsmasq resolves real DNS — doesn't wildcard
- **Solution options:**
  - A) Run a lightweight DNS server on port 5353 + hope device uses it (unlikely)
  - B) The HTTP server responds on ANY Host header — since the hotspot has no internet, DNS queries will fail/timeout and the Tuya firmware falls back to cached IPs from `url_config` response
  - C) Use `url_config` response to point all URLs to the hotspot IP — device uses those directly
- **Best bet:** Option C — the `url_config` endpoint returns explicit IPs in the `ips` array, and the device uses those. No wildcard DNS needed.

### Foreground Service
- Flashing takes 30-60 seconds of active networking
- Use `FOREGROUND_SERVICE_CONNECTED_DEVICE` to keep alive
- Persistent notification: "Flashing firmware — do not disconnect"

---

## Permissions

```
ACCESS_WIFI_STATE          — WiFi scanning
CHANGE_WIFI_STATE          — WiFi operations
ACCESS_NETWORK_STATE       — Network monitoring
CHANGE_NETWORK_STATE       — Network binding
ACCESS_FINE_LOCATION       — Required for WiFi scan on Android 10+
NEARBY_WIFI_DEVICES        — Android 13+ (replaces location for WiFi)
INTERNET                   — Socket operations (HTTP server, MQTT, UDP)
FOREGROUND_SERVICE         — Keep alive during flash
FOREGROUND_SERVICE_CONNECTED_DEVICE
WAKE_LOCK                  — Prevent CPU sleep during flash
```

Runtime permissions: `ACCESS_FINE_LOCATION` (and `NEARBY_WIFI_DEVICES` on 13+)

---

## App UI Flow (Wizard)

### Screen 1: Welcome
- "Unplugged" branding
- "Flash your Eightree ET01 for cloud-free Alexa control"
- "Get Started" button

### Screen 2: Hotspot Setup
- Instructions with visual guide:
  - Go to Settings > Connections > Mobile Hotspot
  - Set Network name: `cloudcutterflash`
  - Set Password: `abcdabcd`
  - Set Band: 2.4 GHz
  - Don't turn it on yet
- "I've configured my hotspot" button

### Screen 3: Prepare Plug
- "Power cycle your plug 6 times (1 second on, 1 second off)"
- "The plug should start slow-blinking"
- Animation showing the power cycle pattern
- "My plug is blinking" button

### Screen 4: Connect to Plug
- App scans for SmartLife-XXXX APs
- Shows system WiFi picker dialog
- Status: "Connecting to plug..."
- Auto-advances when connected

### Screen 5: Running Exploit
- Progress indicator
- "Sending exploit payload..."
- "Exploit sent! Power cycle your plug once more."
- "My plug is blinking again" button

### Screen 6: Verify & Reconfigure
- App scans for A-XXXX AP (confirms exploit worked)
- Connects and sends WiFi config (cloudcutterflash credentials)
- "Now turn on your hotspot" prompt
- "Hotspot is on" button

### Screen 7: Flashing
- Progress bar (0-100%)
- "Device connected to hotspot"
- "Activating device..."
- "Downloading firmware... 45%"
- "Flashing complete!"

### Screen 8: Setup Alexa
- "Your plug is now running OpenBeken!"
- "Open the Alexa app and discover devices"
- "Your plug will appear as a switch"
- Link to OpenBeken web UI at device IP for advanced config

---

## Project Structure

```
unplugged/
├── app/
│   ├── src/main/
│   │   ├── java/com/unplugged/
│   │   │   ├── MainActivity.kt
│   │   │   ├── ui/
│   │   │   │   ├── wizard/           # Compose wizard screens
│   │   │   │   ├── theme/            # Material3 theme
│   │   │   │   └── components/       # Shared UI components
│   │   │   ├── exploit/
│   │   │   │   ├── ExploitEngine.kt  # UDP exploit payload builder + sender
│   │   │   │   ├── TuyaCipher.kt     # AES-ECB encryption/decryption
│   │   │   │   ├── TuyaProtocol.kt   # Packet framing (header/CRC/tail)
│   │   │   │   └── DeviceProfile.kt  # Profile JSON parser
│   │   │   ├── cloud/
│   │   │   │   ├── FakeCloudServer.kt    # NanoHTTPD server (url_config, d.json, OTA)
│   │   │   │   ├── MqttBroker.kt         # Moquette wrapper
│   │   │   │   ├── MqttFlashClient.kt    # Paho client for OTA trigger messages
│   │   │   │   └── ResponseBuilder.kt    # Tuya API response templates
│   │   │   ├── network/
│   │   │   │   ├── WifiScanner.kt        # Scan for SmartLife-XXXX APs
│   │   │   │   ├── WifiConnector.kt      # WifiNetworkSpecifier connection
│   │   │   │   ├── NetworkBinder.kt      # Interface binding (plug AP vs hotspot)
│   │   │   │   └── UdpSender.kt          # Raw UDP datagram sender
│   │   │   ├── service/
│   │   │   │   └── FlashingService.kt    # Foreground service for flash session
│   │   │   └── model/
│   │   │       ├── FlashState.kt         # State machine for the wizard
│   │   │       └── DeviceInfo.kt         # Device metadata
│   │   ├── assets/
│   │   │   ├── profiles/                 # Device profile JSONs
│   │   │   └── firmware/                 # OpenBeken .ug.bin
│   │   └── res/
│   └── build.gradle.kts
├── build.gradle.kts
├── settings.gradle.kts
└── PLAN.md
```

---

## Dev Environment Setup

### Installed
- [x] **JDK 17** — `brew install openjdk@17` → `/opt/homebrew/opt/openjdk@17`
- [x] **Android Studio** — `brew install --cask android-studio` → `/Applications/Android Studio.app`
- [x] **JDK symlink** — `sudo ln -sfn ...` done
- [x] **Android SDK** — API 35, Build-Tools 35.0.0, Platform-Tools (adb)
- [x] **SDK licenses accepted**
- [x] **Environment variables** added to `~/.zshrc`

### Remaining (For Testing on Device)
- [ ] **Enable Developer Options on Samsung**: Settings > About Phone > tap Build Number 7 times
- [ ] **Enable USB Debugging**: Settings > Developer Options > USB Debugging ON
- [ ] **Connect phone via USB** and accept the debugging prompt

### Environment Variables (add to ~/.zshrc)
```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export ANDROID_HOME=$HOME/Library/Android/sdk
export PATH=$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH
```

### Building & Installing the APK
```bash
# Build debug APK
cd /Users/evan/projects/unplugged
./gradlew assembleDebug

# Install to connected phone via USB
adb install app/build/outputs/apk/debug/app-debug.apk

# Or: build + install in one step
./gradlew installDebug
```

### Hotspot Config (One-Time)
- SSID: `cloudcutterflash`
- Password: `abcdabcd`
- Band: 2.4 GHz
- Restore to personal settings after flashing all 4 plugs

---

## Implementation Phases

### Phase 1: Project Scaffold + Core Crypto (Day 1)
- [ ] Android project setup (Kotlin, Compose, API 29+)
- [ ] `TuyaCipher.kt` — AES-128-ECB encrypt/decrypt, hex encode/decode
- [ ] `TuyaProtocol.kt` — UDP packet framing (header, CRC32, tail)
- [ ] `DeviceProfile.kt` — Parse profile JSON, extract exploit addresses
- [ ] Unit tests for crypto + protocol (test vectors from cloudcutter source)

### Phase 2: Exploit Engine (Day 2)
- [ ] `ExploitEngine.kt` — Build exploit payload with COP chain addresses
- [ ] `UdpSender.kt` — Send UDP datagrams to plug
- [ ] `WifiScanner.kt` — Scan for SmartLife-XXXX / A-XXXX APs
- [ ] `WifiConnector.kt` — Connect via WifiNetworkSpecifier
- [ ] `NetworkBinder.kt` — Bind process to specific network
- [ ] Integration test: connect to plug AP + send exploit (can test with real plug)

### Phase 3: Fake Cloud Server (Day 3-4)
- [ ] `FakeCloudServer.kt` — NanoHTTPD routes:
  - `/v1/url_config`, `/v2/url_config` — return server URLs
  - `/d.json?a=tuya.device.active` — decrypt request, return activation response
  - `/d.json?a=*` — handle all other Tuya API endpoints
  - `/files/*` — serve firmware binary with Range header support
- [ ] `ResponseBuilder.kt` — Template responses with proper AES encryption + signing
- [ ] `MqttBroker.kt` — Moquette embedded broker
- [ ] `MqttFlashClient.kt` — Publish firmware update trigger, monitor progress
- [ ] Integration test: full activation + firmware serve flow

### Phase 4: UI Wizard (Day 5)
- [ ] Compose wizard with step navigation
- [ ] Screen implementations (8 screens per UI flow above)
- [ ] `FlashState.kt` — State machine driving the wizard
- [ ] `FlashingService.kt` — Foreground service wrapping the flash session
- [ ] Permission request flow (location for WiFi scan)

### Phase 5: End-to-End Test (Day 6)
- [ ] Full flash cycle on one ET01 plug
- [ ] Verify OpenBeken boots and web UI is accessible
- [ ] Configure Wemo emulation, verify Alexa discovery
- [ ] Flash remaining 3 plugs
- [ ] Bug fixes and polish

---

## Risk Register

| Risk | Impact | Mitigation |
|---|---|---|
| Generic BK7231N profile doesn't match ET01 | Exploit fails silently | Try multiple profiles; add Lightleak dump mode as fallback |
| ET01 uses BK7231T instead of BK7231N | Wrong firmware binary | Bundle both BK7231T and BK7231N OpenBeken builds |
| Android DNS doesn't wildcard to hotspot IP | Device can't reach fake cloud | Use explicit IPs in url_config response; device uses IP array |
| Moquette too heavy for Android | APK bloat, runtime issues | Fall back to minimal custom MQTT broker (~500 lines) |
| Samsung WiFi assistant interferes | Connection drops during exploit | removeCapability(NET_CAPABILITY_INTERNET) on NetworkRequest |
| Firmware v1.0.2 is actually patched | Exploit blocked | v1.0.2 predates all known patches; very low risk |
| Hotspot IP not 192.168.43.1 on all Samsungs | Server binds wrong IP | Detect hotspot IP dynamically via NetworkInterface enumeration |

---

## Key References

- Exploit writeup: https://rb9.nl/posts/2022-03-29-light-jailbreaking-exploiting-tuya-iot-devices/
- Cloudcutter source: https://github.com/tuya-cloudcutter/tuya-cloudcutter
- Cloudcutter Android (PoC): https://github.com/tuya-cloudcutter/cloudcutter-android
- OpenBeken firmware: https://github.com/openshwprojects/OpenBK7231T_App/releases
- OpenBeken device list: https://openbekeniot.github.io/webapp/devicesList.html
- LibreTiny cloudcutter docs: https://docs.libretiny.eu/docs/flashing/tools/cloudcutter/
- Device profiles repo: https://github.com/tuya-cloudcutter/tuya-cloudcutter.github.io
- FCC filing: https://fccid.io/2A67O-ET01
