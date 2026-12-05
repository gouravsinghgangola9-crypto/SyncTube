const assert = require('node:assert/strict');
const { spawn } = require('node:child_process');
const { randomBytes } = require('node:crypto');
const { createSocket } = require('node:dgram');
const { once } = require('node:events');
const WebSocket = require('ws');

async function checkDiscovery(port) {
  const socket = createSocket('udp4');
  try {
    const nonce = randomBytes(16).toString('hex');
    const query = `SYNCTUBE_DISCOVER_V1 ${nonce}`;
    const invalid = once(socket, 'message', { signal: AbortSignal.timeout(150) });
    socket.send(query + '\n', port, '127.0.0.1');
    await assert.rejects(invalid, { name: 'AbortError' });

    const reply = once(socket, 'message', { signal: AbortSignal.timeout(3000) });
    socket.send(query, port, '127.0.0.1');
    const [packet, peer] = await reply;
    assert.equal(packet.toString(), `SYNCTUBE_SERVER_V1 ${nonce}`);
    assert.equal(peer.port, port);

    const namedQuery = `SYNCTUBE_DISCOVER_V2 ${nonce} ${'0'.repeat(64)}`;
    const namedReply = once(socket, 'message', { signal: AbortSignal.timeout(3000) });
    socket.send(namedQuery, port, '127.0.0.1');
    const [namedPacket, namedPeer] = await namedReply;
    assert.match(namedPacket.toString(), new RegExp(`^SYNCTUBE_SERVER_V2 ${nonce} [a-zA-Z0-9._ -]{1,64}$`));
    assert.ok(namedPacket.length <= Buffer.byteLength(namedQuery));
    assert.equal(namedPeer.port, port);

    const { name, port: reportedPort } = await (await fetch(`http://127.0.0.1:${port}/discovery`)).json();
    assert.equal(name, 'SyncTube');
    assert.equal(reportedPort, port);

    const page = await fetch(`http://127.0.0.1:${port}/`);
    assert.equal(page.status, 200);
    assert.equal(page.headers.get('referrer-policy'), 'strict-origin-when-cross-origin');
    assert.match(await page.text(), /youtube\.com\/iframe_api/);
  } finally {
    socket.close();
  }
}

async function checkRelay(port) {
  const laptop = new WebSocket(`ws://127.0.0.1:${port}`);
  const phone = new WebSocket(`ws://127.0.0.1:${port}`);
  // A peer may still be connecting when the other one fails and cleanup runs.
  laptop.on('error', () => {});
  phone.on('error', () => {});
  try {
    const signal = AbortSignal.timeout(3000);
    await Promise.all([once(laptop, 'open', { signal }), once(phone, 'open', { signal })]);
    laptop.send(JSON.stringify({ type: 'hello', role: 'laptop' }));
    phone.send(JSON.stringify({ type: 'hello', role: 'phone' }));
    const incoming = once(phone, 'message', { signal });
    const state = { videoId: 'abc', time: 12, playing: true, sentAt: Date.now() };
    laptop.send(JSON.stringify({ type: 'state', state }));
    const [packet] = await incoming;
    assert.deepEqual(JSON.parse(packet), { type: 'state', state });
  } finally {
    laptop.terminate();
    phone.terminate();
  }
}

async function run() {
  const child = spawn(process.execPath, ['server.js'], {
    env: { ...process.env, SYNCTUBE_PORT: '0' },
    stdio: ['ignore', 'pipe', 'inherit']
  });
  try {
    const signal = AbortSignal.timeout(5000);
    const port = await Promise.race([
      once(child.stdout, 'data', { signal }).then(([data]) => {
        const match = /SyncTube listening on http:\/\/localhost:(\d+)/.exec(data.toString());
        assert.ok(match, 'Server output must include the listening port');
        return Number(match[1]);
      }),
      once(child, 'exit', { signal }).then(([code]) => {
        throw new Error(`SyncTube server exited before startup (code ${code})`);
      })
    ]);
    await checkRelay(port);
    await checkDiscovery(port);
    console.log('WebSocket relay and LAN discovery tests passed');
  } finally {
    child.kill();
  }
}

run().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
