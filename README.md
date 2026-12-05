# SyncTube

A temporary local bridge that plays YouTube picture on a laptop while the phone supplies audio through Bluetooth buds.

## Diagram

```text
YouTube tab + MV3 extension  <--WebSocket-->  Node server  <--WebSocket-->  Phone page + YouTube IFrame API
       laptop picture, muted                                      phone audio, controls, offset
```

## How it works

The content script observes the YouTube video but never opens a network socket. The service worker owns the WebSocket, sends playback events through the server, and reconnects with backoff. The server remembers the last snapshot. On reconnect, the phone advances a playing snapshot by its age. Every two seconds the laptop sends a drift time, and the phone corrects differences above 0.4 seconds after applying the offset.

## Run

```bash
npm start
```

Open the printed phone URL on the phone. In Brave open `brave://extensions`, or in Chrome open `chrome://extensions`. Enable Developer mode, choose Load unpacked, and select `/home/gourav/Documents/sync/extension`. Refresh the YouTube page after loading or reloading the extension. Open the extension popup. It will detect the laptop address automatically when the server is running. Select the detected address and connect. You can add alternate addresses such as `ws://10.174.100.122:3000` when the hotspot assigns a different IP. Discovery uses `http://127.0.0.1:3000/discovery`; manual addresses remain available when discovery is unavailable.

Tap **Tap to start audio** on the phone. Use the offset slider to compensate for Bluetooth delay. Positive values make phone playback slightly ahead.

### Android app

Install the SyncTube APK on Android 8.0 or later. Connect the phone and laptop to the same Wi-Fi or hotspot.

#### Whole-laptop audio

1. On a Linux laptop with PipeWire, WirePlumber and OpenSSL, stop the existing SyncTube relay and run `npm run audio` from your desktop user session.
2. The first time, select your laptop under **Nearby laptops**. Open a second terminal and run `npm run audio:pair`. Paste the full code into **SyncTube** and tap **Pair and play**. Keep the code private.
3. After pairing, open the app while the laptop relay is running. It discovers the laptop and starts audio automatically. Android plays the stream through its selected media output, including connected Bluetooth earbuds.

Laptop audio can keep playing when you switch apps or lock the screen. Use **Stop audio** in SyncTube or **Stop** in the playback notification to end the stream. SyncTube retries for about one minute if the laptop connection drops.

Use **Audio output** to select **Automatic**, **Phone speaker**, or a connected Bluetooth media device. Automatic routing prefers Bluetooth and falls back to the phone speaker when Bluetooth disconnects. SyncTube keeps the stream open while changing outputs and mutes it if Android reports an unconfirmed or conflicting route. Android 16 and later can report every active route for the track. Older Android versions expose less routing information.

This mode streams the laptop's default PipeWire playback output over encrypted TCP port `3443`. Use it for websites, music players, desktop apps, and system sounds that play through that output. If the SyncTube browser extension has muted the YouTube tab, disable the extension and reload the tab for whole-laptop audio. The laptop's own output stays active. Network and Bluetooth buffering can introduce a delay.

#### YouTube sync

Start `npm start`, connect the browser extension, and choose **YouTube player** in the app. This mode uses the YouTube embed and follows the laptop's play state. If YouTube asks for a tap, use the phone's play button.

The app uses IPv4 broadcast on UDP port `3000` for discovery and TCP port `3000` for the existing player and relay. The network must allow devices to communicate with each other. YouTube playback still requires internet access. The browser URL printed by the server also works on networks that allow TCP but block broadcast discovery.

To build the APK from source, use JDK 17, Gradle 8.13, and Android SDK Platform 36 with Build Tools 35.0.0. Set `ANDROID_HOME` to the SDK directory, then run:

```bash
gradle -p android assembleDebug
```

The signed debug APK is generated at `android/build/outputs/apk/debug/SyncTube-debug.apk`. The build uses one Gradle worker.

## Tests

```bash
npm test
curl http://localhost:3000
```

## Troubleshooting

- **Hotspot client isolation:** If the phone cannot reach the laptop, enable local-device communication in the hotspot or use another network.
- **Changing hotspot IP:** The extension discovers the current address from the local server. If discovery cannot find it, add the printed phone-network address manually in the popup and select it.
- **Multiple network adapters:** Discovery lists all non-loopback IPv4 addresses. Choose the address belonging to the hotspot or Wi-Fi network shared with the phone.
- **Embedding blocked:** YouTube errors 100, 101, and 150 mean the video disallows embedding. Try another video.
- **Screen locks:** Keep the phone awake and use a long screen timeout. Wake Lock is requested when available.
- **Extension reload:** Refresh the YouTube tab after loading or reloading the unpacked extension.
- **Bluetooth delay:** Adjust the audio delay offset slider, usually with a small positive value.
