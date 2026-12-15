import qrcode from '/qrcode.mjs';

const byId = (id) => document.getElementById(id);
const status = byId('status');
const start = byId('start');
const pairing = byId('pairing');
const request = byId('request');
const pin = byId('pin');
const accept = byId('accept');
const stop = byId('stop');
const voice = byId('voice');
const mute = byId('mute');
const volume = byId('volume');
const play = byId('play');
const endpoint = new URL('/ws', location.href);
endpoint.protocol = location.protocol === 'https:' ? 'wss:' : 'ws:';
let room;

function renderQr(roomId) {
  const url = new URL('/', location.href);
  url.hash = new URLSearchParams({ laptop: roomId });
  const qr = qrcode(0, 'L');
  qr.addData(url.href);
  qr.make();
  const canvas = byId('qr');
  const size = qr.getModuleCount();
  const cell = 7;
  canvas.width = canvas.height = (size + 8) * cell;
  const context = canvas.getContext('2d');
  context.fillStyle = '#fff';
  context.fillRect(0, 0, canvas.width, canvas.height);
  context.fillStyle = '#000';
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      if (qr.isDark(y, x)) context.fillRect((x + 4) * cell, (y + 4) * cell, cell, cell);
    }
  }
}

function send(current, signal) {
  if (current.socket.readyState === WebSocket.OPEN) current.socket.send(JSON.stringify(signal));
}

function clearMic(current) {
  current.peer?.close();
  current.peer = null;
  current.mic = null;
  voice.srcObject = null;
  voice.muted = false;
  mute.textContent = 'Tắt tiếng';
  mute.disabled = true;
  play.hidden = true;
  request.hidden = true;
  pin.value = '';
  accept.disabled = false;
}

function end(current, message) {
  if (room !== current) return;
  room = null;
  clearTimeout(current.expiry);
  send(current, { type: 'room.close' });
  current.socket.close();
  clearMic(current);
  start.disabled = false;
  stop.disabled = true;
  pairing.hidden = true;
  status.textContent = message;
}

async function playVoice(current) {
  try {
    await voice.play();
    if (room === current) play.hidden = true;
  } catch {
    if (room === current && voice.srcObject) play.hidden = false;
  }
}

function receiveMic(current, id) {
  const peer = new RTCPeerConnection({ iceServers: [] });
  peer.onicecandidate = ({ candidate }) => {
    if (!candidate || room !== current || current.peer !== peer) return;
    send(current, { type: 'rtc.ice', peer: id, candidate: candidate.candidate,
      mid: candidate.sdpMid, index: candidate.sdpMLineIndex });
  };
  peer.ontrack = ({ track }) => {
    if (room !== current || current.peer !== peer) return;
    voice.srcObject = new MediaStream([track]);
    mute.disabled = false;
    void playVoice(current);
  };
  peer.onconnectionstatechange = () => {
    if (room !== current || current.peer !== peer) return;
    if (peer.connectionState === 'connected') status.textContent = 'Mic đã kết nối.';
    if (['disconnected', 'failed'].includes(peer.connectionState)) {
      status.textContent = 'Đang chờ mic kết nối lại. Kiểm tra Wi-Fi trên hai máy.';
    }
  };
  return peer;
}

async function onSignal(current, data) {
  if (room !== current) return;
  switch (data.type) {
    case 'room.created':
      if (!data.confirmPin) return end(current, 'Máy chủ cần cập nhật để hỗ trợ mã 4 số.');
      renderQr(data.room);
      pairing.hidden = false;
      status.textContent = 'Chờ điện thoại quét QR.';
      current.expiry = setTimeout(() => {
        if (!current.admitted) end(current, 'Mã đã hết hạn. Tạo mã mới để ghép mic.');
      }, 180_000);
      break;
    case 'mic.pending':
      current.mic = data.peer;
      request.hidden = false;
      pin.focus();
      status.textContent = 'Nhập mã đang hiện trên điện thoại.';
      break;
    case 'mic.confirmed':
      if (data.peer !== current.mic) break;
      current.admitted = true;
      clearTimeout(current.expiry);
      request.hidden = pairing.hidden = true;
      pin.value = '';
      status.textContent = 'Trên điện thoại, nhấn Bật mic.';
      break;
    case 'rtc.offer': {
      if (data.peer !== current.mic) break;
      current.peer ??= receiveMic(current, data.peer);
      const peer = current.peer;
      await peer.setRemoteDescription({ type: 'offer', sdp: data.sdp });
      await peer.setLocalDescription(await peer.createAnswer());
      send(current, { type: 'rtc.answer', peer: data.peer, sdp: peer.localDescription.sdp });
      break;
    }
    case 'rtc.ice':
      if (data.peer === current.mic && current.peer) {
        await current.peer.addIceCandidate({ candidate: data.candidate, sdpMid: data.mid, sdpMLineIndex: data.index });
      }
      break;
    case 'mic.status':
      status.textContent = data.active ? 'Điện thoại đã bật mic.' : 'Điện thoại đã tắt mic.';
      break;
    case 'mic.left':
      if (data.peer !== current.mic) break;
      if (current.admitted) end(current, 'Điện thoại đã rời phòng. Tạo mã mới để ghép lại.');
      else {
        clearMic(current);
        status.textContent = 'Chờ điện thoại quét QR.';
      }
      break;
    case 'room.closed': end(current, 'Phòng đã đóng.'); break;
    case 'error':
      if (data.code === 'pin_wrong') {
        status.textContent = 'Sai mã. Kiểm tra 4 số trên điện thoại rồi nhập lại.';
        accept.disabled = false;
        pin.select();
      } else end(current, 'Không tạo hoặc duy trì được phòng. Thử tạo QR mới.');
      break;
  }
}

function startRoom() {
  if (room) return;
  const socket = new WebSocket(endpoint);
  const current = { socket };
  room = current;
  start.disabled = true;
  stop.disabled = false;
  status.textContent = 'Đang tạo mã…';
  socket.addEventListener('open', () => send(current, { type: 'create.pin' }));
  socket.addEventListener('close', () => end(current, 'Đã mất kết nối với máy chủ. Tạo mã mới để ghép lại.'));
  let signals = Promise.resolve();
  socket.addEventListener('message', ({ data }) => {
    signals = signals.then(() => onSignal(current, JSON.parse(data)))
      .catch(() => end(current, 'Không thiết lập được đường truyền mic. Tạo mã mới để thử lại.'));
  });
}

start.addEventListener('click', startRoom);
if (new URLSearchParams(location.search).get('pair') === '1') startRoom();

request.addEventListener('submit', (event) => {
  event.preventDefault();
  if (!room?.mic || request.hidden) return;
  accept.disabled = true;
  send(room, { type: 'mic.admit', peer: room.mic, pin: pin.value });
});
stop.addEventListener('click', () => { if (room) end(room, 'Đã đóng phòng.'); });
window.addEventListener('pagehide', () => { if (room) end(room, 'Đã đóng phòng.'); });

function updateVolume() { voice.volume = Number(volume.value) / 100; }
updateVolume();
volume.addEventListener('input', updateVolume);
mute.addEventListener('click', () => {
  voice.muted = !voice.muted;
  mute.textContent = voice.muted ? 'Bỏ tắt tiếng' : 'Tắt tiếng';
});
play.addEventListener('click', () => { if (room) void playVoice(room); });
