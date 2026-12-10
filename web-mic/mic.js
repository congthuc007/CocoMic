const byId = (id) => document.getElementById(id);
const form = byId('join');
const join = byId('join-button');
const microphone = byId('microphone');
const leave = byId('leave');
const status = byId('status');
const hint = byId('hint');
const room = new URLSearchParams(location.hash.slice(1)).get('room');
let session;

const message = (text) => { status.textContent = text; };
const send = (current, data) => {
  if (current.socket.readyState === WebSocket.OPEN) current.socket.send(JSON.stringify(data));
};

function closeMedia(current) {
  current.peer?.close();
  current.peer = null;
  current.stream?.getTracks().forEach((track) => track.stop());
  current.stream = null;
  current.ice = [];
  void current.wake?.release().catch(() => {});
  current.wake = null;
  microphone.textContent = 'Bật mic';
  hint.hidden = true;
}

function end(current, text) {
  if (session !== current) return;
  session = null;
  closeMedia(current);
  current.socket.close();
  microphone.disabled = true;
  leave.hidden = true;
  join.disabled = false;
  message(text);
}

async function wake(current) {
  if (!navigator.wakeLock || document.hidden || current.wake || !current.stream) return;
  try {
    const lock = await navigator.wakeLock.request('screen');
    if (session !== current || !current.stream) return void lock.release();
    current.wake = lock;
    lock.addEventListener('release', () => { if (current.wake === lock) current.wake = null; });
  } catch { /* The browser can deny a screen wake lock. */ }
}

async function onSignal(current, event) {
  if (session !== current) return;
  const data = JSON.parse(event.data);
  switch (data.type) {
    case 'room.waiting': message('Chờ máy chính chấp nhận.'); break;
    case 'mic.admitted':
      current.admitted = true;
      microphone.disabled = false;
      message('Đã vào phòng. Nhấn Bật mic để hát.');
      break;
    case 'rtc.answer':
      if (!current.peer) break;
      await current.peer.setRemoteDescription({ type: 'answer', sdp: data.sdp });
      for (const candidate of current.ice.splice(0)) await current.peer?.addIceCandidate(candidate);
      break;
    case 'rtc.ice': {
      if (!current.peer) break;
      const candidate = { candidate: data.candidate, sdpMid: data.mid ?? null, sdpMLineIndex: data.index };
      if (current.peer.remoteDescription) await current.peer.addIceCandidate(candidate);
      else current.ice.push(candidate);
      break;
    }
    case 'room.closed': end(current, 'Máy chính đã đóng phòng.'); break;
    case 'mic.removed': end(current, 'Máy chính đã ngắt mic này.'); break;
    case 'error': end(current, {
      room_missing: 'Không tìm thấy phòng. Quét lại mã QR của máy chính.',
      room_full: 'Phòng đã đủ mic.', capacity: 'Máy chủ đang bận.',
    }[data.code] ?? 'Không kết nối được phòng.'); break;
  }
}

form.addEventListener('submit', (event) => {
  event.preventDefault();
  if (session || !room) return;
  const endpoint = new URL('/ws', location.href);
  endpoint.protocol = location.protocol === 'https:' ? 'wss:' : 'ws:';
  const socket = new WebSocket(endpoint);
  const current = { socket, admitted: false, ice: [] };
  session = current;
  join.disabled = true;
  leave.hidden = false;
  message('Đang kết nối…');
  socket.addEventListener('open', () => send(current, { type: 'join', room, name: byId('name').value }));
  let signals = Promise.resolve();
  socket.addEventListener('message', (event) => {
    signals = signals.then(() => onSignal(current, event)).catch(() => end(current, 'Không thương lượng được đường truyền.'));
  });
  socket.addEventListener('close', () => end(current, 'Mất kết nối. Tham gia lại để tiếp tục.'));
});

microphone.addEventListener('click', async () => {
  const current = session;
  if (!current?.admitted) return;
  if (current.stream) {
    const track = current.stream.getAudioTracks()[0];
    // Stop capture when the singer mutes. A fresh gesture and track are needed to start again.
    track.stop();
    current.stream = null;
    void current.wake?.release().catch(() => {});
    current.wake = null;
    microphone.textContent = 'Bật mic';
    hint.hidden = true;
    send(current, { type: 'mic.status', active: false });
    message('Mic đang tắt.');
    return;
  }
  microphone.disabled = true;
  let stream;
  try {
    stream = await navigator.mediaDevices.getUserMedia({ video: false, audio: {
      channelCount: { ideal: 1 }, echoCancellation: false, noiseSuppression: false, autoGainControl: false,
    } });
    if (session !== current) return;
    const track = stream.getAudioTracks()[0];
    const resuming = Boolean(current.peer);
    if (resuming) await current.sender.replaceTrack(track);
    else {
      const peer = new RTCPeerConnection({ iceServers: [] });
      current.peer = peer;
      current.sender = peer.addTransceiver(track, { direction: 'sendonly', streams: [stream] }).sender;
      peer.onicecandidate = ({ candidate }) => {
        if (candidate) send(current, { type: 'rtc.ice', candidate: candidate.candidate, mid: candidate.sdpMid, index: candidate.sdpMLineIndex });
      };
      peer.onconnectionstatechange = () => {
        if (session !== current || current.peer !== peer) return;
        if (peer.connectionState === 'connected' && current.stream) message('Mic đang phát.');
        if (peer.connectionState === 'failed') end(current, 'Không kết nối được mic. Kiểm tra Wi-Fi rồi tham gia lại.');
        if (peer.connectionState === 'disconnected') message('Đường truyền mic bị gián đoạn.');
      };
      const offer = await peer.createOffer();
      await peer.setLocalDescription(offer);
      send(current, { type: 'rtc.offer', sdp: peer.localDescription.sdp });
    }
    if (session !== current) return;
    current.stream = stream;
    stream = null;
    track.addEventListener('ended', () => {
      if (session !== current || current.stream?.getAudioTracks()[0] !== track) return;
      current.stream = null;
      void current.wake?.release().catch(() => {});
      current.wake = null;
      microphone.textContent = 'Bật mic';
      hint.hidden = true;
      send(current, { type: 'mic.status', active: false });
      message('Mic đã dừng. Nhấn Bật mic để thử lại.');
    });
    send(current, { type: 'mic.status', active: true });
    microphone.textContent = 'Tắt mic';
    hint.hidden = false;
    message(resuming ? 'Mic đang phát.' : 'Đang mở đường truyền mic…');
    void wake(current);
  } catch {
    if (session === current) {
      if (current.peer && !current.peer.localDescription) end(current, 'Không khởi tạo được WebRTC.');
      else message('Không mở được mic. Kiểm tra quyền mic trong trình duyệt.');
    }
  } finally {
    stream?.getTracks().forEach((track) => track.stop());
    if (session === current) microphone.disabled = false;
  }
});

leave.addEventListener('click', () => { if (session) end(session, 'Đã rời phòng.'); });
window.addEventListener('pagehide', () => { if (session) end(session, 'Đã rời phòng.'); });
document.addEventListener('visibilitychange', () => { if (session) void wake(session); });
if (!room || !isSecureContext || !navigator.mediaDevices?.getUserMedia || !window.RTCPeerConnection) {
  join.disabled = true;
  message(!room ? 'Quét mã QR trên máy chính để vào phòng.' : 'Mở liên kết HTTPS bằng Safari hoặc Chrome để dùng mic.');
}
