const { execFileSync, spawn } = require('node:child_process');
const { randomBytes, timingSafeEqual, X509Certificate } = require('node:crypto');
const fs = require('node:fs');
const https = require('node:https');
const os = require('node:os');
const path = require('node:path');

const AUDIO_PORT = 3443;
const FORMAT = 'application/x-synctube-pcm';
const MAX_QUEUED_BYTES = 64 * 1024;

function loadIdentity() {
  const configHome = process.env.XDG_CONFIG_HOME || path.join(os.homedir(), '.config');
  const directory = path.join(configHome, 'synctube');
  fs.mkdirSync(directory, { recursive: true, mode: 0o700 });
  const location = path.join(directory, 'audio-identity.json');
  try {
    return JSON.parse(fs.readFileSync(location, 'utf8'));
  } catch (error) {
    if (error.code !== 'ENOENT') throw error;
  }

  const temporary = fs.mkdtempSync(path.join(directory, 'identity-'));
  try {
    const keyFile = path.join(temporary, 'key.pem');
    const certFile = path.join(temporary, 'cert.pem');
    execFileSync('openssl', [
      'req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:P-256',
      '-nodes', '-days', '3650', '-subj', '/CN=SyncTube Local Audio',
      '-keyout', keyFile, '-out', certFile
    ], { stdio: 'ignore' });
    const identity = {
      key: fs.readFileSync(keyFile, 'utf8'),
      cert: fs.readFileSync(certFile, 'utf8'),
      token: randomBytes(16).toString('base64url')
    };
    const pending = path.join(temporary, 'identity.json');
    fs.writeFileSync(pending, JSON.stringify(identity), { mode: 0o600 });
    try {
      fs.linkSync(pending, location);
      return identity;
    } catch (error) {
      if (error.code !== 'EEXIST') throw error;
      return JSON.parse(fs.readFileSync(location, 'utf8'));
    }
  } finally {
    fs.rmSync(temporary, { recursive: true, force: true });
  }
}

function outputTarget() {
  const sink = execFileSync('wpctl', ['inspect', '@DEFAULT_AUDIO_SINK@'], {
    encoding: 'utf8', timeout: 2000, stdio: ['ignore', 'pipe', 'ignore']
  });
  const serial = /^\s*\*?\s*object\.serial = "(\d+)"$/m.exec(sink)?.[1];
  if (!serial || !/media\.class = "Audio\/Sink"/.test(sink)) {
    throw new Error('The default PipeWire playback device could not be identified');
  }
  return serial;
}

function showPairingCode() {
  const terminal = fs.openSync('/dev/tty', 'w');
  try {
    const { cert, token } = loadIdentity();
    const fingerprint = new X509Certificate(cert).fingerprint256.replaceAll(':', '');
    fs.writeSync(terminal, `${token}.${fingerprint}\n`);
  } finally {
    fs.closeSync(terminal);
  }
}

function startSystemAudio() {
  outputTarget();
  const identity = loadIdentity();
  const expected = Buffer.from(`Bearer ${identity.token}`);
  let listener = null;

  const server = https.createServer({
    key: identity.key, cert: identity.cert, minVersion: 'TLSv1.2'
  }, (request, response) => {
    if (request.method !== 'GET' || request.url !== '/system-audio') {
      response.writeHead(404).end();
      return;
    }
    const authorization = Buffer.from(request.headers.authorization || '');
    if (authorization.length !== expected.length || !timingSafeEqual(authorization, expected)) {
      response.writeHead(401).end();
      return;
    }
    if (listener) {
      response.writeHead(409).end();
      return;
    }

    let target;
    try {
      target = outputTarget();
    } catch (error) {
      console.warn('SyncTube could not find the current PipeWire playback device.');
      response.writeHead(503).end();
      return;
    }
    // Explicitly request the chosen sink's monitor ports so microphone input
    // never becomes the default fallback.
    const capture = spawn('pw-record', [
      '--target', target, '--properties',
      '{"stream.capture.sink":true,"node.dont-fallback":true,"node.dont-reconnect":true,"node.dont-move":true}',
      '--rate', '48000', '--channels', '2', '--format', 's16', '--latency', '20ms', '-'
    ], { stdio: ['ignore', 'pipe', 'ignore'] });
    listener = response;
    response.on('close', () => {
      listener = null;
      capture.kill();
    });
    capture.on('error', () => {
      if (!response.headersSent) response.writeHead(503).end();
      else response.destroy();
    });
    capture.on('exit', () => response.destroy());
    capture.once('spawn', () => {
      if (response.destroyed) return;
      response.writeHead(200, {
        'Content-Type': FORMAT, 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff'
      });
      response.flushHeaders();
    });
    capture.stdout.on('data', chunk => {
      if (response.writableLength > MAX_QUEUED_BYTES) response.destroy();
      else if (!response.destroyed) response.write(chunk);
    });
  });

  server.listen(AUDIO_PORT, '0.0.0.0', () => {
    console.log('System audio is ready. Run npm run audio:pair in a second terminal to show the pairing code.');
  });
  return server;
}

module.exports = { showPairingCode, startSystemAudio };
