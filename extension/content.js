let video = null;
let lastId = '';
let suppressUntil = 0;
let originalMuted = null;
let connected = false;

const send = message => chrome.runtime.sendMessage({ type: 'content', message }).catch(() => {});
const current = () => document.pictureInPictureElement || document.querySelector('video');
const isAd = () => !!document.querySelector('.ad-showing');
const videoId = () => new URL(location.href).searchParams.get('v') || '';

function snapshot() {
  if (!video || isAd() || !lastId || Date.now() < suppressUntil) return;
  send({ type: 'state', state: {
    videoId: lastId,
    time: video.currentTime,
    playing: !video.paused,
    muted: video.muted,
    sentAt: Date.now()
  }});
}

function report(type) {
  if (Date.now() < suppressUntil || !video || isAd()) return;
  if (type === 'play' || type === 'pause') send({ type });
  if (type === 'seek') send({ type: 'seek', time: video.currentTime, videoId: lastId });
  snapshot();
}

function attach() {
  const next = current();
  if (!next || next === video) return;
  video = next;
  lastId = videoId();
  originalMuted = video.muted;
  video.muted = true;
  suppressUntil = Date.now() + 1500;
  send({ type: 'video', videoId: lastId });
  video.addEventListener('play', () => report('play'));
  video.addEventListener('pause', () => report('pause'));
  video.addEventListener('seeking', () => report('seek'));
}

function checkVideo() {
  attach();
  if (video && lastId !== videoId()) {
    lastId = videoId();
    suppressUntil = Date.now() + 1500;
    send({ type: 'video', videoId: lastId });
  }
}

chrome.runtime.onMessage.addListener(message => {
  if (!['play', 'pause', 'seek', 'state'].includes(message.type)) return;
  attach();
  if (!video) return;
  suppressUntil = Date.now() + 700;
  if (message.type === 'play') video.play().catch(() => {});
  if (message.type === 'pause') video.pause();
  if (message.type === 'seek') video.currentTime = message.time;
  if (message.type === 'state' && message.state) video.currentTime = message.state.time;
});

window.addEventListener('beforeunload', () => {
  if (video && originalMuted !== null) video.muted = originalMuted;
});
document.addEventListener('yt-navigate-finish', () => setTimeout(attach, 300));
document.addEventListener('enterpictureinpicture', () => setTimeout(attach, 100));
document.addEventListener('leavepictureinpicture', () => setTimeout(attach, 100));
setInterval(() => { checkVideo(); snapshot(); }, 1000);
checkVideo();
