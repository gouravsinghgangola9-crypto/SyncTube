# SyncTube

**Watch on your laptop. Listen through your phone.**

Send sound to your phone speaker or Bluetooth earbuds while keeping the picture on your laptop. Connect both devices to the same Wi-Fi or hotspot.

| What do you want to hear? | Use this mode | What you need |
| --- | --- | --- |
| Websites, music players, and other laptop apps | [Laptop audio](#laptop-audio) | Linux with PipeWire, WirePlumber, and OpenSSL, plus the SyncTube app on Android 8.0 or later |
| A YouTube video playing on your laptop | [YouTube sync](#youtube-sync) | Chrome or Brave on the laptop, a browser or the SyncTube app on the phone, and internet access |

## Set up the laptop

Install Node.js and npm, then open a terminal and run these commands. If you already have the project, open a terminal in its folder and run `npm ci`.

```bash
git clone https://github.com/gouravsinghgangola9-crypto/SyncTube.git
cd SyncTube
npm ci
```

## Laptop audio

Use this mode to stream whatever plays through your Linux laptop’s default audio output. Playback can continue when you lock your phone or switch apps.

1. [Build and install the Android app](#build-the-android-app) if you don’t have it yet. If you’re using Bluetooth earbuds, connect them to your phone.
2. On the laptop, run `npm run audio` from your regular desktop session. Leave that terminal open. If you already started `npm start`, stop it with **Ctrl+C** first.
3. Open SyncTube on your phone and select your laptop under **Nearby laptops**.
4. In a second terminal in the same project folder, run `npm run audio:pair`. Paste the full code into the Android app and tap **Pair and play**. Keep the pairing code private.

After the first pairing, open the app while the laptop relay is running to reconnect. Use **Audio output** to choose **Automatic**, **Phone speaker**, or a connected Bluetooth device. Tap **Stop audio** in the app or **Stop** in the playback notification to end the stream.

The laptop’s audio output stays active. If the SyncTube browser extension previously muted the YouTube tab, disable the extension and reload the tab before using this mode.

## YouTube sync

Your phone plays the same YouTube video in sync with the laptop. The extension mutes the laptop tab while connected.

1. On the laptop, run `npm start` and leave the terminal open.
2. In Chrome, open `chrome://extensions`. In Brave, open `brave://extensions`. Turn on **Developer mode**, choose **Load unpacked**, and select the [`extension`](extension/) folder inside SyncTube.
3. Open or refresh a YouTube video on the laptop. Open the SyncTube extension, select the detected **Server address**, and click **Connect**.
4. On your phone, open the **Phone** URL printed in the laptop terminal. If you installed the Android app, you can open it and tap **YouTube player** instead.
5. If the phone player shows **Audio Off**, tap it to enable sound. Tap **Play** on the phone if YouTube asks you to start playback. If sound trails the picture, move **Audio delay offset** slightly to the right.

## Build the Android app

You’ll need JDK 17, Gradle 8.13, and an Android SDK with Platform 36 and Build Tools 35.0.0. Set `ANDROID_HOME` to your SDK directory, then run this command from the SyncTube folder.

```bash
gradle -p android assembleDebug
```

Copy `android/build/outputs/apk/debug/SyncTube-debug.apk` to your phone and open it to install. Android may ask you to allow app installs from the app you used to open the file.

## Troubleshooting

| Problem | What to try |
| --- | --- |
| The phone can’t find the laptop | Confirm both devices are on the same network and the relay is running. Some guest networks and hotspots block communication between devices. Try another network. |
| The extension can’t find the server | Use the laptop IP from the printed **Phone** URL to add a WebSocket address such as `ws://192.168.1.20:3000` in the extension popup. |
| The phone can reach the relay, but Android discovery fails | For **YouTube sync**, open the printed **Phone** URL in the phone browser. It works without automatic discovery. |
| A YouTube video won’t play on the phone | Try a different video. Some videos are unavailable in embedded players. |
| Laptop audio won’t start | Run `npm run audio` as your regular desktop user. Check that PipeWire and WirePlumber are running and that the laptop’s default output plays sound. |

## Project details

Run `npm test` to check the WebSocket relay and local network discovery. See the [architecture](ARCHITECTURE.md) and [build notes](PROJECT_BUILD.md) for implementation details.
