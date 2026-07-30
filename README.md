# Android SSB Walkie-Talkie

A low-latency, real-time Android walkie-talkie application designed to interface with a remote PC ham radio relay server over TCP. This app allows you to use your Android phone as a wireless PTT (Push-To-Talk) microphone and speaker for a physical SSB (Single Sideband) radio connected to your PC.

## Overview

This application establishes a raw TCP socket connection to the `ywd-audio-relay` PC server. It captures microphone audio using Android's `AudioRecord` API and streams it in real-time, while simultaneously receiving radio audio and playing it back through Android's `AudioTrack` API.

The app is heavily optimized to eliminate the "clock skew" lag commonly found in real-time streaming, ensuring that audio remains perfectly synchronized even during hours of continuous operation.

## Architecture & Integration Guide (For Jim)

If you are looking to integrate this code into other Android projects, the core functionality is self-contained within `AudioEngine.kt`.

### The Network Protocol
- **Transport:** TCP Socket
- **Default Port:** 7373
- **Audio Format:** 48000 Hz, Mono (1 Channel), 16-bit PCM
- **Chunk Size:** 8192 bytes (4096 samples per chunk)

### Critical TCP Window Limiting
When dealing with real-time continuous audio over TCP, network buffering is the enemy. If the PC generates audio slightly faster than the phone plays it, the Android OS will quietly buffer the excess audio in its TCP receive window, causing a constantly increasing lag (clock drift).

To prevent this, `AudioEngine.kt` explicitly limits the socket's receive buffer size *before* connecting:
```kotlin
socket = Socket()
socket?.receiveBufferSize = 16384 // Exactly 2 chunks
socket?.sendBufferSize = 16384
socket?.connect(InetSocketAddress(ip, port), 5000)
```
By advertising a tiny 16KB TCP Window Size during the SYN handshake, the Android network stack physically prevents the PC from sending more than 2 packets of unacknowledged data. If the phone falls behind, the PC's TCP send window fills up instantly, forcing the PC to intentionally drop the oldest audio packets to keep the stream perfectly real-time.

### TX Jitter Buffering (The "Pre-Roll")
When you press the Push-To-Talk button, the physical radio relays take a fraction of a second to engage, and the network connection may experience an initial burst of latency.
To prevent audio popping and allow the relays to settle, `AudioEngine.kt` sends 4 chunks (~340ms) of absolute silence (zeros) the moment the button is pressed, *before* it begins streaming the actual microphone data. This pre-fills the PC server's jitter buffer and guarantees a clean, artifact-free voice transmission.

### Background Operation
To prevent Android's aggressive power management from putting the Wi-Fi or microphone to sleep while the app is active, `MainActivity.kt` utilizes `FLAG_KEEP_SCREEN_ON`. This is critical for long QSO sessions.

## Building the App
Open the project in Android Studio or build it via the command line:
```bash
./gradlew assembleDebug
```
The resulting APK will be located in `app/build/outputs/apk/debug/`.
