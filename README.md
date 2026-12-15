# Nestling

**A local baby monitor for two Android phones, built with Kotlin, Jetpack Compose and Go.**

A Logitech C920 supplies the video encoder. A pocket OpenWrt router shares the camera and microphones between two independent viewers. Each phone can keep listening with the screen locked, switch to sound-activated playback or mute the room while keeping fault alerts enabled. Nestling streams over the local network.

<p align="center">
  <img src="docs/live.jpg" width="317" alt="Nestling Live on an Android phone showing a Christmas tree, active sound meter and continuous listening">
  &nbsp;&nbsp;
  <img src="docs/settings.png" width="295" alt="Camera settings, sound sensitivity and independent connection and video alerts">
</p>

*Left — a phone screenshot from a live C920 stream on the local network. Right — the Settings screen rendered by an Android UI test.*

## Saving a moment in version 1.2.2

The viewer can save a full-frame JPEG or start a timed MP4 clip from the live preview. The phone reuses the original H.264 video and encodes incoming stereo audio as AAC. A bounded queue keeps file writes off the live playback path. The router stores no recordings.

Clips include camera audio even when playback is muted. Saved files appear in the Nestling album and may be copied by gallery backup services. The screenshots above predate these controls. Version 1.2 saved photos and clips on hardware. Version 1.2.1 adds a rolling in-memory lead-in with sound so the viewer can start a clip without waiting for another keyframe. The 16 MiB packet budget applies to preview history. The timer counts from the tap, and Android receives a media scan request after saving. Version 1.2.2 adds daily file numbering for photos and clips, such as Nursery Dec 30, 001.jpg. On-device checks of the new names are pending.

## How it works

```mermaid
flowchart LR
    C[C920 camera] -->|H.264 via USB| R[OpenWrt · Go relay]
    M[Stereo microphones] -->|16 kHz PCM| R
    R -->|TLS| A[Android viewer A]
    R -->|TLS| B[Android viewer B]
```

- **One capture, two viewers.** The [Go relay](stream/main.go) assembles H.264 access units and starts each viewer on a sync frame. Bounded queues isolate slow connections. Each phone independently requests video or audio only.
- **On-demand capture.** In service mode the [capture controller](stream/capture.go) opens both devices for the first authenticated viewer. After the last disconnect a 30-second grace period absorbs short Wi-Fi gaps. Background listeners count as viewers. The controller reaps both child processes before allowing a new capture session. USB power remains connected.
- **Separate failure signals.** [MonitorHealth](app/src/main/java/MonitorHealth.kt) tracks audio packets, decoded samples, playback progress and video presentation timestamps. A silent room and a still image are valid input. A stalled stream hides its last image and raises a fault.
- **Continuous listening.** A foreground [Android service](app/src/main/java/Monitor.kt) owns the connection across UI changes. The [sound gate](app/src/main/java/Core.kt) keeps 200 ms of pre-roll and a five-second hold. Fault tones use separate volume controls.
- **Constrained storage.** The target GL-AR300M had less than 400 KiB available for persistent installation. The private deployment keeps a small startup service on the router. A paired phone can supply a verified runtime archive to RAM after power loss. Cold boot recovery remains unverified on hardware.
- **Local identity.** Each viewer verifies the pinned camera certificate before sending its pairing code. Android Keystore protects saved pairing data. The app does not request microphone access. Android screenshots are allowed and are subject to the phone’s own backup settings.

## Run the tests

The relay suite uses temporary in-memory TLS identities and synthetic packets. With Go 1.23 or later, run from the repository root.

```sh
(cd stream && go test -count=10 -timeout=90s .)
```

The Android tests require JDK 17, Android SDK platform 35 and build tools 36.0.0. Set `ANDROID_HOME` or configure `sdk.dir` in an ignored `local.properties` file. Use `gradlew.bat` on Windows.

```sh
./gradlew :app:testDebugUnitTest
```

This source snapshot includes the Android client, Go relay and tests. Debug tests run without a router, private certificate or recovery archive. A working deployment requires provisioning a matching camera service and pairing credentials. Release builds require deployment-specific assets. Signing keys, credentials, router configuration, private deployment scripts, APKs and media are excluded.

## Validation and limits

**Version 1.1** · Launching the paired Android app requests monitoring. Compatible clients negotiate an optional control channel over the same TLS stream. Either viewer can select Always on until the relay restarts. Legacy viewers receive only media. The [capture tests](stream/capture_test.go) exercise idle timing, viewer overlap, a revoked viewer, failed startup, process cleanup and reopening. The Android client uses the same foreground service for both modes.

**Hardware check** · The router reported both capture processes stopped while idle. On a physical C920, the blue lights came on when one paired phone launched the app and received live video and audio. After monitoring stopped, the lights went out again. USB power stayed connected.

**Version 1.0.1** · 30 Android tests passed in the public debug build. Ten runs of the Go suite exercised 100 simulated disconnect and rejoin cycles across two video profiles.

One issue surfaced only on physical phones. Moving between the dashboard and full screen discarded the decoder’s output surface, leaving the viewer waiting for a sync frame. The fix keeps a single [video view](app/src/main/java/Home.kt) mounted and resizes it. A [Compose regression test](app/src/test/java/FullScreenTest.kt) toggles the control four times and verifies the same view changes width. A phone retest confirmed uninterrupted playback and that swiping the app away stops monitoring.

The C920 negotiated 1080p at 30 fps with stereo audio on the router. Two physical Android phones played the same stream. On one phone, disabling Wi-Fi triggered an audible fault and restoring Wi-Fi brought the stream back automatically while the other viewer continued. These are observations from development builds. Sustained frame rate, overnight operation and cold boot recovery have not been verified.

A persistent ringing sound during playback remains under investigation. Android can stop the monitoring service, which prevents it from raising an alert. This is an experimental project. Keep an independent monitor available during testing.
