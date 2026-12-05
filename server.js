const express = require('express');
const dgram = require('node:dgram');
const http = require('http');
const os = require('os');
const path = require('path');
const { WebSocketServer } = require('ws');
const { TYPES } = require('./extension/protocol');
const app = express();
app.use('/extension', express.static(path.join(__dirname, 'extension')));
app.use(express.static(path.join(__dirname, 'phone'), {
  setHeaders: response => response.setHeader('Referrer-Policy', 'strict-origin-when-cross-origin')
}));
const server = http.createServer(app);
const wss = new WebSocketServer({ server });
const clients = new Set();
let port = Number(process.env.SYNCTUBE_PORT ?? 3000);
let lastState = null;

function lanAddresses() {
  const nets = os.networkInterfaces();
  const addresses = [];
  for (const name of Object.keys(nets)) {
    for (const net of nets[name] || []) {
      if (net.family === 'IPv4' && !net.internal && !addresses.includes(net.address)) addresses.push(net.address);
    }
  }
  return addresses;
}

app.get('/discovery', (_req, res) => {
  const addresses = lanAddresses();
  res.json({ name: 'SyncTube', port, addresses, websocket: addresses.map(ip => `ws://${ip}:${port}`), phone: addresses.map(ip => `http://${ip}:${port}`) });
});

function startLanDiscovery() {
  const discovery = dgram.createSocket('udp4');
  const laptopName = os.hostname().replace(/[^a-zA-Z0-9._ -]/g, '').trim().slice(0, 64) || 'SyncTube laptop';
  discovery.on('message', (packet, peer) => {
    const match = /^(?:SYNCTUBE_DISCOVER_V1 ([0-9a-f]{32})|SYNCTUBE_DISCOVER_V2 ([0-9a-f]{32}) 0{64})$/
      .exec(packet.toString('latin1'));
    if (!match || match[0].length !== packet.length) return;
    const reply = match[2]
      ? `SYNCTUBE_SERVER_V2 ${match[2]} ${laptopName}`
      : `SYNCTUBE_SERVER_V1 ${match[1]}`;
    discovery.send(reply, peer.port, peer.address, error => {
      if (error) console.warn(`SyncTube discovery reply failed: ${error.code}`);
    });
  });
  discovery.on('error', error => console.warn(`SyncTube discovery unavailable: ${error.code}`));
  discovery.once('listening', () => server.once('close', () => discovery.close()));
  discovery.bind(port);
  discovery.unref();
}

function broadcast(message, except) { const text = JSON.stringify(message); for (const c of clients) if (c !== except && c.readyState === 1) c.send(text); }
wss.on('connection', ws => {
  clients.add(ws); ws.role = 'unknown';
  if (lastState) ws.send(JSON.stringify({ type: TYPES.STATE, state: lastState, age: Date.now() - lastState.sentAt }));
  ws.on('message', raw => { let msg; try { msg = JSON.parse(raw); } catch { return; }
    if (msg.type === TYPES.HELLO) { ws.role = msg.role; return; }
    if (msg.type === TYPES.PING) { ws.send(JSON.stringify({ type: TYPES.PONG })); return; }
    if ([TYPES.STATE,TYPES.VIDEO,TYPES.PLAY,TYPES.PAUSE,TYPES.SEEK,TYPES.DRIFT].includes(msg.type)) {
      // A video change is also the newest known playback state. Otherwise a
      // phone reconnecting before the next snapshot can be sent the old video.
      if (msg.type === TYPES.VIDEO && msg.videoId) {
        lastState = { ...(lastState || {}), videoId: msg.videoId, time: 0, playing: false, sentAt: Date.now() };
      }
      if (msg.type === TYPES.STATE) lastState = { ...msg.state, sentAt: Date.now() };
      broadcast(msg, ws);
    }
  });
  ws.on('close', () => clients.delete(ws));
});
server.listen(port, () => {
  port = server.address().port;
  startLanDiscovery();
  if (process.argv.includes('--system-audio')) {
    try {
      const audioServer = require('./system-audio').startSystemAudio();
      audioServer.on('error', error => {
        console.error(`System audio failed: ${error.message}`);
        process.exit(1);
      });
    } catch (error) {
      console.error(`System audio failed: ${error.message}`);
      process.exit(1);
    }
  }
  const addresses = lanAddresses();
  console.log(`SyncTube listening on http://localhost:${port}`);
  console.log(`Phone: http://${addresses[0] || 'YOUR_LAN_IP'}:${port}`);
});
