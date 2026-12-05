const addressSelect = document.getElementById('address');
const newAddress = document.getElementById('newAddress');
const savedSelect = document.getElementById('saved');
const toggle = document.getElementById('toggle');
const add = document.getElementById('add');
const remove = document.getElementById('remove');
const status = document.getElementById('status');
const dot = document.getElementById('dot');
const hint = document.getElementById('hint');
const error = document.getElementById('error');
let discovered = [];
let state = { address: '', wanted: false, connected: false, savedAddresses: [] };

function render(next = state) {
  state = { ...state, ...next };
  const addresses = [...new Set([...discovered, ...(state.savedAddresses || []), state.address].filter(Boolean))];
  addressSelect.innerHTML = addresses.length ? addresses.map(item => `<option value="${item}">${item}${discovered.includes(item) ? ' · detected' : ''}</option>`).join('') : '<option value="">No address found</option>';
  addressSelect.value = state.address || addresses[0] || '';
  savedSelect.innerHTML = (state.savedAddresses || []).length ? state.savedAddresses.map(item => `<option value="${item}">${item}</option>`).join('') : '<option value="">No saved addresses</option>';
  if (state.address) savedSelect.value = state.address;
  toggle.textContent = state.wanted ? 'Disconnect' : 'Connect';
  status.textContent = state.connected ? 'Connected to SyncTube server' : 'Disconnected';
  dot.className = `dot ${state.connected ? 'good' : 'bad'}`;
  hint.textContent = discovered.length ? 'Detected on this laptop. Choose another saved address if needed.' : 'Server not found locally. You can add an address manually.';
}

function send(message, callback) {
  chrome.runtime.sendMessage(message, response => {
    if (chrome.runtime.lastError) { error.textContent = chrome.runtime.lastError.message; return; }
    error.textContent = '';
    if (response) { state = { ...state, ...response }; render(); }
    if (callback) callback(response);
  });
}

addressSelect.addEventListener('change', () => send({ type: 'configure', address: addressSelect.value, wanted: state.wanted }));
savedSelect.addEventListener('change', () => { addressSelect.value = savedSelect.value; send({ type: 'configure', address: savedSelect.value, wanted: state.wanted }); });
toggle.addEventListener('click', () => send({ type: 'configure', address: addressSelect.value.trim(), wanted: !state.wanted }));
add.addEventListener('click', () => { const value = newAddress.value.trim(); send({ type: 'saveAddress', address: value }, () => { newAddress.value = ''; }); });
remove.addEventListener('click', () => { if (savedSelect.value) send({ type: 'removeAddress', address: savedSelect.value }); });
chrome.runtime.onMessage.addListener(message => { if (message.type === 'status') render(message); });
send({ type: 'getStatus' }, () => send({ type: 'discover' }, result => { discovered = result.addresses || []; render(result); }));
