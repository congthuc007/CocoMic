const byId = (id) => document.getElementById(id);
const form = byId('join');
const join = byId('join-button');
const microphone = byId('microphone');
const leave = byId('leave');
const status = byId('status');
const hint = byId('hint');
const metrics = byId('metrics');
const quality = byId('quality');
const level = byId('level');
const params = new URLSearchParams(location.hash.slice(1));
const laptopRoom = params.get('laptop');
const room = laptopRoom || params.get('room');
let session;

const message = (text) => { status.textContent = text; };
function showPin(pin) {
  byId('pin').textContent = pin ?? '';
  byId('confirm-code').hidden = !pin;
}
const send = (current, data) => {
  if (current.socket?.readyState !== WebSocket.OPEN) return false;
  current.socket.send(JSON.stringify(data));
  return true;
};

function closeMedia(current) {
  current.peer?.close();
  clearTimeout(current.iceRestart);
  clearInterval(current.statsTimer);
  current.peer = null;
  current.stream?.getTracks().forEach((track) => track.stop());
  current.stream = null;
  current.ice = [];
  void current.wake?.release().catch(() => {});
  current.wake = null;
  microphone.textContent = 'Bật mic';
  hint.hidden = true;
  metrics.hidden = true;
  level.hidden = true;
}

function end(current, text) {
  if (session !== current) return;
  session = null;
  clearTimeout(current.reconnect);
  closeMedia(current);
  showPin();
  form.hidden = false;
  current.socket?.close();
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

async function refreshStats(current) {
  if (session !== current || !current.stream || current.peer?.connectionState !== 'connected') return;
  const report = await current.peer.getStats().catch(() => null);
  if (!report || session !== current || !current.stream) return;
  const values = [...report.values()];
  const transport = values.find(({ type }) => type === 'transport');
  const pair = report.get(transport?.selectedCandidatePairId) ?? values.find((entry) =>
    entry.type === 'candidate-pair' && entry.nominated && entry.state === 'succeeded');
  const inbound = values.find((entry) => entry.type === 'remote-inbound-rtp' && entry.kind === 'audio');
  const source = values.find((entry) => entry.type === 'media-source' && entry.kind === 'audio');
  const roundTrip = inbound?.roundTripTime ?? pair?.currentRoundTripTime;
  const rtt = Number.isFinite(roundTrip) ? `${Math.round(roundTrip * 1_000)} ms` : '—';
  const loss = Number.isFinite(inbound?.fractionLost) ? `${(inbound.fractionLost * 100).toFixed(1)}%` : '—';
  quality.textContent = `RTT ${rtt} · Mất gói ${loss}`;
  level.hidden = !Number.isFinite(source?.audioLevel);
  if (!level.hidden) level.value = source.audioLevel;
  metrics.hidden = false;
}

async function onSignal(current, event) {
  if (session !== current) return;
  const data = JSON.parse(event.data);
  switch (data.type) {
    case 'room.waiting':
      current.peerId = data.peer;
      current.resume = data.resume;
      showPin(data.pin);
      message(data.pin ? 'Chờ nhập mã trên laptop.' : 'Chờ máy chính chấp nhận.');
      break;
    case 'mic.resumed':
      current.retries = 0;
      current.admitted = data.admitted;
      showPin(data.pin);
      microphone.disabled = !current.admitted;
      if (current.admitted) {
        send(current, { type: 'mic.status', active: Boolean(current.stream) });
        if (current.peer && current.stream && current.peer.connectionState !== 'connected') await offer(current, true);
      }
      message(current.stream ? 'Mic đang phát.' : current.admitted ? 'Đã kết nối lại. Nhấn Bật mic để hát.' : 'Chờ máy chính chấp nhận.');
      break;
    case 'mic.admitted':
      showPin();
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
      if (current.peer.remoteDescription && current.peer.signalingState === 'stable') await current.peer.addIceCandidate(candidate);
      else current.ice.push(candidate);
      break;
    }
    case 'room.closed': end(current, 'Máy chính đã đóng phòng.'); break;
    case 'mic.removed': end(current, 'Máy chính đã ngắt mic này.'); break;
    case 'error':
      if (data.code === 'peer_offline' && current.resume) {
        scheduleIceRestart(current);
        message('Chờ máy chính kết nối lại…');
        break;
      }
      end(current, {
      room_missing: 'Không tìm thấy phòng. Quét lại mã QR của máy chính.',
      room_full: 'Phòng đã đủ mic.', capacity: 'Máy chủ đang bận.', host_offline: 'Máy chính đang kết nối lại.',
      }[data.code] ?? 'Không kết nối được phòng.'); break;
  }
}

function connect(current) {
  const endpoint = new URL('/ws', location.href);
  endpoint.protocol = location.protocol === 'https:' ? 'wss:' : 'ws:';
  const socket = new WebSocket(endpoint);
  current.socket = socket;
  socket.addEventListener('open', () => {
    if (current.resume) send(current, { type: 'mic.resume', room, peer: current.peerId, resume: current.resume });
    else send(current, { type: laptopRoom ? 'join.pin' : 'join', room, name: byId('name').value });
  });
  let signals = Promise.resolve();
  socket.addEventListener('message', (event) => {
    signals = signals.then(() => onSignal(current, event)).catch(() => end(current, 'Không thương lượng được đường truyền.'));
  });
  socket.addEventListener('close', () => {
    if (session !== current || current.socket !== socket) return;
    if (!current.resume || current.retries >= 4) return end(current, 'Mất kết nối. Tham gia lại để tiếp tục.');
    microphone.disabled = true;
    message('Mất kết nối máy chủ. Đang thử lại…');
    const delay = 1_000 * 2 ** current.retries++;
    current.reconnect = setTimeout(() => { if (session === current) connect(current); }, delay);
  });
}

async function offer(current, restart = false) {
  if (current.offering || current.socket?.readyState !== WebSocket.OPEN || !current.peer) return;
  current.offering = true;
  current.outgoing = [];
  try {
    const peer = current.peer;
    if (peer.signalingState === 'have-local-offer') await peer.setLocalDescription({ type: 'rollback' });
    const description = await peer.createOffer(restart ? { iceRestart: true } : undefined);
    await peer.setLocalDescription(description);
    send(current, { type: 'rtc.offer', sdp: peer.localDescription.sdp });
    for (const candidate of current.outgoing) send(current, candidate);
  } finally {
    current.outgoing = null;
    current.offering = false;
  }
}

function scheduleIceRestart(current) {
  if (current.iceRestart || !current.stream) return;
  if (current.iceRetries >= 3) return end(current, 'Không khôi phục được mic. Kiểm tra Wi-Fi rồi tham gia lại.');
  current.iceRestart = setTimeout(async () => {
    current.iceRestart = null;
    if (session !== current || !current.stream || current.peer?.connectionState === 'connected') return;
    if (current.socket?.readyState !== WebSocket.OPEN) return;
    current.iceRetries++;
    try { await offer(current, true); } catch { /* Retry if the route is still unavailable. */ }
    scheduleIceRestart(current);
  }, 2_000 * 2 ** current.iceRetries);
}

function joinRoom() {
  if (session || !room) return;
  const current = { admitted: false, ice: [], retries: 0, iceRetries: 0 };
  session = current;
  join.disabled = true;
  leave.hidden = false;
  if (laptopRoom) form.hidden = true;
  message('Đang kết nối…');
  connect(current);
}

form.addEventListener('submit', (event) => {
  event.preventDefault();
  joinRoom();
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
    metrics.hidden = true;
    clearInterval(current.statsTimer);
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
        if (!candidate) return;
        const signal = { type: 'rtc.ice', candidate: candidate.candidate, mid: candidate.sdpMid, index: candidate.sdpMLineIndex };
        if (current.outgoing) current.outgoing.push(signal);
        else send(current, signal);
      };
      peer.onconnectionstatechange = () => {
        if (session !== current || current.peer !== peer) return;
        if (peer.connectionState === 'connected') {
          current.iceRetries = 0;
          clearTimeout(current.iceRestart);
          current.iceRestart = null;
          if (current.stream) message('Mic đang phát.');
        }
        if (['failed', 'disconnected'].includes(peer.connectionState)) {
          message('Đang khôi phục đường truyền mic…');
          scheduleIceRestart(current);
        }
      };
      await offer(current);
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
      metrics.hidden = true;
      clearInterval(current.statsTimer);
      send(current, { type: 'mic.status', active: false });
      message('Mic đã dừng. Nhấn Bật mic để thử lại.');
    });
    send(current, { type: 'mic.status', active: true });
    microphone.textContent = 'Tắt mic';
    hint.hidden = false;
    message(resuming ? 'Mic đang phát.' : 'Đang mở đường truyền mic…');
    current.statsTimer = setInterval(() => void refreshStats(current), 2_000);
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

function leaveRoom() {
  if (!session) return;
  send(session, { type: 'mic.leave' });
  end(session, 'Đã rời phòng.');
}
leave.addEventListener('click', leaveRoom);
window.addEventListener('pagehide', leaveRoom);
document.addEventListener('visibilitychange', () => { if (session) void wake(session); });
if (!room || !isSecureContext || !navigator.mediaDevices?.getUserMedia || !window.RTCPeerConnection) {
  if (!room) message('Quét mã QR trên máy chính để vào phòng.');
  else if (!isSecureContext) message('Mở liên kết HTTPS để dùng mic.');
  else message('Trình duyệt này chưa hỗ trợ mic WebRTC. Hãy mở liên kết bằng Safari hoặc Chrome trên điện thoại.');
} else {
  join.disabled = false;
  if (laptopRoom) joinRoom();
}
