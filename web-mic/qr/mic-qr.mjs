import qrcode from './qrcode.mjs';

const start = document.getElementById('start');
const stop = document.getElementById('stop');
const status = document.getElementById('status');
const reply = document.getElementById('reply');
const canvas = document.getElementById('code');
const textCode = document.getElementById('text-code');
const MAX_CODE = 1800;
const MAX_SDP = 16384;
const token = new URLSearchParams(location.hash.slice(1)).get('o');
let offer;
let active;

async function decodeOffer(raw) {
  if (!raw || raw.length > MAX_CODE) return null;
  const match = /^1\.([A-Za-z0-9_-]{16})\.([A-Za-z0-9_-]+)$/.exec(raw);
  if (!match) return null;
  const bytes = Uint8Array.from(atob(match[2].replaceAll('-', '+').replaceAll('_', '/')), (c) => c.charCodeAt(0));
  const stream = new Blob([bytes]).stream().pipeThrough(new DecompressionStream('gzip'));
  const reader = stream.getReader();
  const chunks = [];
  let total = 0;
  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      total += value.length;
      if (total > MAX_SDP) { await reader.cancel(); return null; }
      chunks.push(value);
    }
  } finally {
    reader.releaseLock();
  }
  const sdp = await new Blob(chunks).text();
  return sdp.startsWith('v=0\r\n') && sdp.includes('\nm=audio ') ? { id: match[1], sdp } : null;
}

async function encodeAnswer(id, sdp) {
  if (!sdp.includes('\na=candidate:') || new TextEncoder().encode(sdp).length > MAX_SDP) return null;
  const compressed = new Blob([sdp]).stream().pipeThrough(new CompressionStream('gzip'));
  const bytes = new Uint8Array(await new Response(compressed).arrayBuffer());
  const code = `CMA1.${id}.${btoa(String.fromCharCode(...bytes)).replaceAll('+', '-').replaceAll('/', '_').replace(/=+$/, '')}`;
  return code.length <= MAX_CODE ? code : null;
}

function iceGathered(peer) {
  if (peer.iceGatheringState === 'complete') return Promise.resolve();
  return new Promise((resolve) => {
    const timer = setTimeout(finish, 9000);
    function finish() {
      clearTimeout(timer);
      peer.removeEventListener('icegatheringstatechange', check);
      resolve();
    }
    function check() { if (peer.iceGatheringState === 'complete') finish(); }
    peer.addEventListener('icegatheringstatechange', check);
  });
}

function renderCode(code) {
  const qr = qrcode(0, 'L');
  qr.addData(code);
  qr.make();
  const count = qr.getModuleCount();
  const cell = 6;
  canvas.width = canvas.height = (count + 8) * cell;
  const ctx = canvas.getContext('2d');
  ctx.fillStyle = '#ffffff';
  ctx.fillRect(0, 0, canvas.width, canvas.height);
  ctx.fillStyle = '#000000';
  for (let y = 0; y < count; y++) {
    for (let x = 0; x < count; x++) {
      if (qr.isDark(y, x)) ctx.fillRect((x + 4) * cell, (y + 4) * cell, cell, cell);
    }
  }
  textCode.value = code;
  reply.hidden = false;
}

function end(message, retry = false) {
  const current = active;
  active = null;
  current?.peer.close();
  current?.stream?.getTracks().forEach((track) => track.stop());
  stop.hidden = true;
  reply.hidden = true;
  textCode.value = '';
  start.disabled = !retry;
  status.textContent = message;
}

start.addEventListener('click', async () => {
  if (!offer || active) return;
  start.disabled = true;
  const current = { peer: new RTCPeerConnection({ iceServers: [] }) };
  active = current;
  stop.hidden = false;
  status.textContent = 'Đang mở mic và tạo mã trả lời…';
  const { peer } = current;
  peer.addEventListener('connectionstatechange', () => {
    if (active !== current) return;
    if (peer.connectionState === 'connected') {
      reply.hidden = true;
      status.textContent = 'Mic đang phát. Giữ trang này mở khi hát.';
    } else if (peer.connectionState === 'failed') {
      end('Mất kết nối. Kiểm tra Wi-Fi rồi tạo QR mới trên máy chính.');
    } else if (peer.connectionState === 'disconnected') {
      status.textContent = 'Mất đường âm thanh. Đang chờ kết nối lại…';
    }
  });
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: { channelCount: { ideal: 1 } } });
    if (active !== current) { stream.getTracks().forEach((track) => track.stop()); return; }
    current.stream = stream;
    await peer.setRemoteDescription({ type: 'offer', sdp: offer.sdp });
    for (const track of stream.getAudioTracks()) peer.addTrack(track, stream);
    await peer.setLocalDescription(await peer.createAnswer());
    await iceGathered(peer);
    if (active !== current) return;
    const code = await encodeAnswer(offer.id, peer.localDescription.sdp);
    if (active !== current) return;
    if (!code) return end('Không tạo được mã trả lời. Kiểm tra hai máy ở cùng Wi-Fi rồi quét QR mới.');
    renderCode(code);
    status.textContent = 'Chờ máy chính quét QR trả lời.';
  } catch (error) {
    if (active !== current) return;
    if (error?.name === 'NotAllowedError' || error?.name === 'NotFoundError') {
      end('Trình duyệt chưa mở được mic. Kiểm tra quyền micro rồi thử lại.', true);
    } else {
      end('Không ghép được mic. Tạo QR mới trên máy chính.');
    }
  }
});

stop.addEventListener('click', () => end('Đã dừng mic. Tạo QR mới trên máy chính để ghép lại.'));
window.addEventListener('pagehide', () => { if (active) end('Mic đã dừng.'); });

if (!token) status.textContent = 'Quét mã QR hai chiều từ ứng dụng CocoMic trên máy chính.';
else if (!isSecureContext || !navigator.mediaDevices?.getUserMedia || !window.RTCPeerConnection ||
    !window.CompressionStream || !window.DecompressionStream) {
  status.textContent = 'Mở bằng Safari trên iOS 16.4 trở lên hoặc Chrome hiện hành.';
} else {
  try { offer = await decodeOffer(token); } catch { /* Invalid or incomplete QR. */ }
  start.disabled = !offer;
  status.textContent = offer ? 'Bật mic để tạo QR trả lời.' : 'Mã không hợp lệ. Tạo QR mới trên máy chính.';
}
