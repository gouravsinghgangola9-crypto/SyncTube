# SyncTube Architecture

SyncTube keeps a YouTube video synchronized between a laptop and a phone.

- The **laptop** displays the video with its audio muted.
- The **phone** plays the audio through Bluetooth earbuds.
- The **Node.js server** relays playback messages and remembers the latest state.
- The **Chrome or Brave extension** observes YouTube and controls the laptop video.
- The **phone page** uses the official YouTube IFrame Player API.

## System diagram

```text
┌──────────────────────────────┐
│ Laptop browser                │
│                              │
│ YouTube tab                  │
│   └─ content.js              │
│      observes <video>        │
│      mutes laptop audio      │
│      reports playback state  │
│                              │
│ worker.js                    │
│   owns the WebSocket         │
│   reconnects and pings       │
└──────────────┬───────────────┘
               │ ws://LAPTOP_IP:3000
               │ JSON playback messages
               ▼
┌──────────────────────────────┐
│ Node.js server               │
│ server.js                    │
│                              │
│ Express                      │
│   serves phone/index.html    │
│   serves extension files     │
│   serves /discovery          │
│                              │
│ ws relay                     │
│   tracks laptop and phone    │
│   broadcasts messages        │
│   stores last state          │
└──────────────┬───────────────┘
               │ ws://LAPTOP_IP:3000
               │ state, play, pause, seek
               ▼
┌──────────────────────────────┐
│ Phone browser                │
│ phone/index.html             │
│                              │
│ YouTube IFrame Player API    │
│ Bluetooth earbuds            │
│ offset correction             │
│ drift correction              │
│ wake lock when available      │
└──────────────────────────────┘
```

## Project structure

```text
sync/
├── server.js                 Express server and WebSocket relay
├── package.json              Start and test commands
├── extension/
│   ├── manifest.json         Manifest V3 configuration
│   ├── protocol.js           Shared message names and documentation
│   ├── worker.js             WebSocket client and reconnect manager
│   ├── content.js            YouTube video observer and controller
│   ├── popup.html             Extension connection interface
│   └── popup.js               Popup state and address management
├── phone/
│   └── index.html            Phone player and synchronization interface
├── test/
│   └── relay-test.js         Fake laptop and phone relay test
├── README.md                 Setup and troubleshooting guide
└── ARCHITECTURE.md           This architecture document
```

## Component responsibilities

### `server.js`

The server listens on port `3000`.

It serves the phone page and the unpacked extension files. It accepts WebSocket connections from the laptop extension and phone page. Each connection identifies itself with a `hello` message containing either `laptop` or `phone`.

The server broadcasts supported playback messages to the other clients. It stores the latest complete `state` snapshot. When a client reconnects, the server sends that snapshot and its age.

The `/discovery` route reports the server's non-loopback IPv4 addresses. The extension uses this route through `http://127.0.0.1:3000/discovery` to suggest the correct WebSocket address.

### `extension/content.js`

The content script runs inside YouTube pages.

It finds the current `<video>` element and attaches listeners for:

- `play`
- `pause`
- `seeking`
- YouTube in-page navigation
- Picture-in-Picture changes

It sends full snapshots containing the video ID, current time, play state, mute state, and timestamp. It ignores advertisements by checking `.ad-showing`.

It keeps the laptop video muted while SyncTube is active. Incoming commands are applied with a short suppression window so the resulting local events do not create an echo loop.

### `extension/worker.js`

The Manifest V3 service worker owns the WebSocket. This is required because YouTube pages use HTTPS and a content script should not open a local `ws://` connection from a secure page.

The worker:

- Connects to the selected server address.
- Reconnects with exponential backoff from `0.5` to `10` seconds.
- Sends a keep-alive ping every `20` seconds through `chrome.alarms`.
- Forwards server messages to YouTube tabs.
- Sends content-script messages to the server.
- Stores selected and alternate server addresses in extension storage.
- Discovers local addresses through the server's `/discovery` route.

### `extension/popup.html` and `extension/popup.js`

The popup lets the user:

- Select a detected server address.
- Add an alternate address manually.
- Remove a saved address.
- Connect or disconnect.
- View the current server connection state.

The detected address is only available while the SyncTube server is running on the laptop. Manually saved addresses remain available when the network or hotspot address changes.

### `phone/index.html`

The phone page creates a YouTube IFrame Player using the official API. The page starts muted until the user taps the audio toggle because mobile browsers block autoplay with sound.

It supports:

- Laptop-driven play and pause.
- Laptop-driven video changes.
- Laptop-driven seeks.
- Manual play, pause, seek, and resync controls.
- A `-1` to `+1` second audio offset.
- A best-effort 360p hint (`vq=medium`). YouTube chooses the actual playback quality.
- Buffer-aware resynchronization: time corrections wait until YouTube playback resumes after a buffer stall.
- Wake Lock when the browser supports it.
- The current server playback state on reload and reconnect.

## Playback message flow

### Starting a video

```text
1. User opens a YouTube video on the laptop.
2. content.js finds the video element.
3. content.js reads the YouTube video ID from the URL.
4. content.js sends a video message and full state snapshot.
5. worker.js sends the message over WebSocket.
6. server.js broadcasts it to the phone.
7. phone/index.html loads the matching YouTube video.
8. The phone seeks to the snapshot time plus its age and offset.
```

### Play and pause

```text
Laptop video event
  → content.js sends play or pause
  → worker.js relays the JSON message
  → server.js broadcasts it
  → phone page calls playVideo() or pauseVideo()
```

The phone does not automatically start sound after a hard refresh. The user must tap the audio toggle once because this is enforced by mobile browser autoplay policy.

### Seeking

```text
Laptop seek event
  → content.js sends the absolute currentTime
  → server broadcasts the seek message
  → phone adds the configured offset
  → phone calls seekTo(targetTime)
```

Manual phone seeks are also sent to the server so the laptop can follow the phone control when that behavior is enabled by the session.

## State snapshots and reconnects

A state snapshot has this logical shape:

```json
{
  "type": "state",
  "state": {
    "videoId": "VIDEO_ID",
    "time": 123.45,
    "playing": true,
    "muted": true,
    "sentAt": 1730000000000
  }
}
```

When the server receives a snapshot, it refreshes `sentAt` to the server's current time and stores the snapshot.
When it receives a video change, it stores that video at time zero until the next snapshot arrives. The phone waits for server state instead of restoring a locally cached video, which could belong to an earlier session.

When the phone receives a playing snapshot, it calculates:

```text
phone target = snapshot time + elapsed snapshot age + audio offset
```

This prevents a reconnecting phone from starting at the old timestamp.

## Drift correction

The laptop sends periodic time snapshots. The phone compares its current player time with the laptop target after applying the configured offset.

- Differences below about `0.4` seconds are tolerated.
- Larger differences trigger a phone seek.
- A positive offset makes the phone play ahead to compensate for Bluetooth latency.

For the current setup, a value around `+0.4 s` may work well, but the correct value depends on the earbuds and phone.

## Address discovery flow

```text
Extension popup opens
        │
        ▼
worker.js requests http://127.0.0.1:3000/discovery
        │
        ├── server running: returns ws:// candidates
        │
        └── server unavailable: returns no candidates

Popup shows detected candidates first
        │
        ├── user selects detected address
        └── user adds and saves an alternate address

worker.js stores the selected address in chrome.storage.local
```

The extension cannot directly enumerate Linux network interfaces. The server performs that operation because it runs in Node.js. The server reports non-loopback IPv4 addresses such as the laptop's hotspot address.

## Security and scope

SyncTube is designed for a trusted local network.

- It uses the local app port `3000`.
- It does not download, proxy, or store YouTube video data.
- It does not access Google cookies or login information.
- The extension is loaded unpacked and is not published.
- The server has no authentication, so do not expose it to an untrusted network.

## Operational flow

```text
Start server:
  npm start

Load extension:
  chrome://extensions or brave://extensions
  Developer mode → Load unpacked → extension/

Connect extension:
  Open popup → select detected address → Connect

Open phone:
  http://LAPTOP_IP:3000

Enable sound:
  Tap the Audio Off toggle once

Watch:
  Laptop shows muted picture
  Phone sends sound to Bluetooth earbuds
```

## Verification flow

```text
npm test
  └─ fake laptop and phone WebSocket clients verify relay behavior

curl http://localhost:3000
  └─ confirms the phone page is served

curl http://localhost:3000/discovery
  └─ confirms local address discovery metadata

Browser test
  └─ load extension, connect, switch tabs, test PiP, reload phone,
     use resync, and adjust Bluetooth offset
```
