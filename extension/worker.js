importScripts('protocol.js');

let socket = null;
let address = '';
let connected = false;
let reconnectDelay = 500;
let wanted = false;
let savedAddresses = [];

function notifyStatus() {
  chrome.runtime.sendMessage({ type: 'status', connected, address, wanted, savedAddresses }).catch(() => {});
}

function forwardToYouTubeTabs(message) {
  chrome.tabs.query({}, tabs => tabs.forEach(tab => {
    if (tab.id !== undefined) chrome.tabs.sendMessage(tab.id, message).catch(() => {});
  }));
}

function validAddress(value) {
  try {
    const url = new URL(value);
    return url.protocol === 'ws:' && url.port === '3000' && Boolean(url.hostname);
  } catch (_) { return false; }
}

function persist() {
  chrome.storage.local.set({ address, wanted, savedAddresses });
}

function connect() {
  if (!wanted || !address || (socket && socket.readyState < 2)) return;
  try { socket = new WebSocket(address); } catch (_) { scheduleReconnect(); return; }
  socket.onopen = () => { connected = true; reconnectDelay = 500; socket.send(JSON.stringify({ type: 'hello', role: 'laptop' })); notifyStatus(); };
  socket.onmessage = event => { try { forwardToYouTubeTabs(JSON.parse(event.data)); } catch (_) {} };
  socket.onclose = () => { connected = false; notifyStatus(); scheduleReconnect(); };
  socket.onerror = () => socket.close();
}

function scheduleReconnect() {
  if (!wanted) return;
  setTimeout(connect, reconnectDelay);
  reconnectDelay = Math.min(10000, reconnectDelay * 2);
}

function send(message) {
  if (socket && socket.readyState === WebSocket.OPEN) socket.send(JSON.stringify(message));
}

async function discover() {
  try {
    const response = await fetch('http://127.0.0.1:3000/discovery', { cache: 'no-store' });
    if (!response.ok) throw new Error('discovery failed');
    const data = await response.json();
    return { addresses: data.websocket || [], phone: data.phone || [] };
  } catch (_) { return { addresses: [], phone: [] }; }
}

chrome.runtime.onMessage.addListener((message, _sender, reply) => {
  if (message.type === 'configure') {
    address = message.address;
    wanted = message.wanted;
    if (address && !savedAddresses.includes(address)) savedAddresses = [address, ...savedAddresses].slice(0, 8);
    persist();
    if (wanted) connect(); else if (socket) socket.close();
    reply({ connected, address, wanted, savedAddresses });
  } else if (message.type === 'saveAddress') {
    if (validAddress(message.address) && !savedAddresses.includes(message.address)) savedAddresses = [message.address, ...savedAddresses].slice(0, 8);
    persist(); reply({ address, wanted, connected, savedAddresses });
  } else if (message.type === 'removeAddress') {
    savedAddresses = savedAddresses.filter(item => item !== message.address); persist(); reply({ address, wanted, connected, savedAddresses });
  } else if (message.type === 'discover') {
    discover().then(result => reply({ ...result, address, wanted, connected, savedAddresses }));
  } else if (message.type === 'content') send(message.message);
  else if (message.type === 'getStatus') reply({ connected, address, wanted, savedAddresses });
  return true;
});

chrome.storage.local.get(['address', 'wanted', 'savedAddresses'], saved => {
  address = saved.address || '';
  wanted = Boolean(saved.wanted);
  savedAddresses = Array.isArray(saved.savedAddresses) ? saved.savedAddresses.filter(validAddress).slice(0, 8) : [];
  if (address && !savedAddresses.includes(address)) savedAddresses.unshift(address);
  if (wanted) connect();
});

chrome.alarms.create('keepalive', { periodInMinutes: 1 / 3 });
chrome.alarms.onAlarm.addListener(() => { send({ type: 'ping' }); if (wanted && !connected) connect(); });
