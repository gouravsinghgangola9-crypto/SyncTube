# How we built SyncTube

SyncTube lets you watch or work on a Linux laptop while listening through an Android phone and its Bluetooth earbuds. It started as a YouTube sync tool. It now also streams the laptop’s default system audio output directly to the phone.

## 1. Sync YouTube between two devices

The original goal was to keep the video on the laptop and send the sound to the phone. A Chromium extension observes the YouTube tab, mutes the laptop video, and sends the video ID, playback position, and play state to the Node.js relay over WebSocket. The relay forwards those updates and keeps the latest playback snapshot for reconnecting clients.

The phone page loads the same video in a YouTube embed. It uses the laptop’s snapshot and a configurable audio offset to correct its playback position, and defers routine time corrections during buffering. This mode requires a video YouTube allows the phone to embed.

[Extension](extension/) · [Relay](server.js) · [Phone player](phone/index.html)

## 2. Remove the need to copy the laptop’s IP address

Opening the phone page manually became tedious when the laptop’s address changed on a hotspot. We built a small Android app in Java and added IPv4 broadcast discovery on UDP port `3000`. The phone sends a request on the local network, and the running relay replies. The original Android app opened the existing phone player inside WebView.

[Android discovery](android/src/main/java/app/synctube/lan/ServerDiscovery.java) · [Relay](server.js)

## 3. Fix the initial playback and Audio Off state

The phone found the laptop and displayed the correct YouTube video, but the app still showed **Audio Off** and waited for a tap. The player page initialized audio as disabled, and WebView required a gesture before playing media.

We configured WebView to allow media playback without a gesture and made the Android player start with audio enabled unless the user had turned it off. We also added an explicit **Play** fallback when the YouTube embed reports blocked autoplay. The laptop-side tests verified the state logic. YouTube autoplay still had issues for the user on their phone, which helped motivate the direct audio mode.

[Android activity](android/src/main/java/app/synctube/lan/MainActivity.java) · [Phone player](phone/index.html)

## 4. Stream audio from the whole laptop

The YouTube approach only shared playback instructions. To support websites, desktop apps, music players, and system sounds, we added `npm run audio`. It captures the monitor for the laptop’s default PipeWire playback device and streams 48 kHz, 16-bit stereo PCM over HTTPS on TCP port `3443`. The Android app sends that audio to the phone’s media output through native `AudioTrack`.

The first connection uses a pairing code from `npm run audio:pair`. The phone uses it to verify the laptop’s TLS certificate and authorize the stream. It remembers a successful pairing so later connections can start automatically. The laptop’s own audio output stays active in this mode.

[Linux audio relay](system-audio.js) · [Android audio player](android/src/main/java/app/synctube/lan/SystemAudioPlayer.java)

## 5. Keep listening with the screen locked

The first native player was tied to the app screen and stopped when the Activity went into the background. We moved the stream into an Android foreground media service. The service owns playback while the UI is closed, exposes a **Stop** action in the playback notification, and retries temporary connection failures for about a minute.

[Android playback service](android/src/main/java/app/synctube/lan/AudioPlaybackService.java)

## 6. Make discovery, pairing, and playback easy to read

We mocked up the app before changing the code. The final SyncTube 1.4 design uses a dark green palette, the waveform icon, compact laptop cards, and one prominent action per playback state.

- **Nearby laptops** shows discovered devices, refresh, and help when none are found. Updated relays advertise the laptop name. Older relays still appear with their IP address.
- **Pair with your laptop** shows the terminal command, a field for the full code, and an inline error when pairing fails.
- **Laptop audio** shows the current device and connection state. The main action changes between **Stop audio**, **Retry now**, and **Play laptop audio**. The stream is live, so the screen has no seek bar.

[Android screens](android/src/main/java/app/synctube/lan/MainActivity.java) · [UI components](android/src/main/java/app/synctube/lan/SyncTubeViews.java)

## What we verified

- The SyncTube 1.4 APK built successfully with JDK 17, Gradle 8.13, and Android SDK 35. Its signature was verified.
- The WebSocket relay and LAN discovery tests passed. The Java discovery client also found the updated named relay and a legacy IP-only relay.
- An authenticated test client received encrypted audio from the laptop’s actual PipeWire output monitor. Unpaired requests and duplicate concurrent listeners were rejected.
- The updated layout, automatic playback, and screen-lock behavior still need end-to-end verification on the Android phone. Network and Bluetooth buffering can add audio delay.

## Run it today

1. Run `npm run audio` on the laptop and connect both devices to the same Wi-Fi or hotspot.
2. Open SyncTube. The first time, select the laptop, run `npm run audio:pair` in a second laptop terminal, paste the code into the app, and tap **Pair and play**.
3. After pairing, open the app while the relay is running to reconnect automatically.

Build instructions and the optional YouTube mode are in the [README](README.md).
