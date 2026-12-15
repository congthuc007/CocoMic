(() => {
  const element = (id) => document.getElementById(id);
  const start = element('start');
  const stop = element('stop');
  const status = element('status');
  const pairing = element('pairing');
  const canvas = element('offer');
  const offerLink = element('offer-link');
  const answer = element('answer');
  const connect = element('connect');
  const scan = element('scan');
  const cancelScan = element('cancel-scan');
  const camera = element('camera');
  const voice = element('voice');
  const volume = element('volume');
  const volumeValue = element('volume-value');
  const mute = element('mute');
  const play = element('play');
  const maxCode = 1800;
  const maxSdp = 16384;
  const phonePage = 'https://congthuc007.github.io/CocoMic/';
  let session;
  let scanner;

  const server = element('server');
  try { server.value = localStorage.getItem('cocomic-server') ?? ''; } catch { /* File storage may be unavailable. */ }
  element('pin-room').addEventListener('submit', (event) => {
    event.preventDefault();
    const url = new URL(server.value);
    const loopback = ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname);
    if ((url.protocol !== 'https:' && !(loopback && url.protocol === 'http:')) || url.username || url.password) {
      element('server-status').textContent = 'Nhập địa chỉ HTTPS của máy chủ CocoMic.';
      return;
    }
    try { localStorage.setItem('cocomic-server', url.origin); } catch { /* Optional preference. */ }
    location.assign(new URL('/laptop', url));
  });

  function base64Url(bytes) {
    return btoa(String.fromCharCode(...bytes)).replaceAll('+', '-').replaceAll('/', '_').replace(/=+$/, '');
  }

  function waitForIce(peer) {
    if (peer.iceGatheringState === 'complete') return Promise.resolve();
    return new Promise((resolve) => {
      const timer = setTimeout(finish, 9000);
      function finish() {
        clearTimeout(timer);
        peer.removeEventListener('icegatheringstatechange', check);
        resolve();
      }
      function check() {
        if (peer.iceGatheringState === 'complete') finish();
      }
      peer.addEventListener('icegatheringstatechange', check);
    });
  }

  async function encodeOffer(id, sdp) {
    if (!sdp.includes('\na=candidate:') || new TextEncoder().encode(sdp).length > maxSdp) {
      throw new Error('Laptop chưa tìm được đường truyền mic. Kiểm tra Wi-Fi rồi thử lại.');
    }
    const gzip = new Blob([sdp]).stream().pipeThrough(new CompressionStream('gzip'));
    const data = base64Url(new Uint8Array(await new Response(gzip).arrayBuffer()));
    const link = `${phonePage}#o=1.${id}.${data}`;
    if (link.length > maxCode) throw new Error('Mã ghép mic quá dài. Thử ngắt VPN hoặc mạng phụ rồi tạo lại.');
    return link;
  }

  async function decodeAnswer(code, id) {
    const match = /^CMA1\.([A-Za-z0-9_-]{16})\.([A-Za-z0-9_-]+)$/.exec(code);
    if (code.length > maxCode || !match || match[1] !== id) throw new Error('Mã trả lời không khớp');
    const bytes = Uint8Array.from(atob(match[2].replaceAll('-', '+').replaceAll('_', '/')), (c) => c.charCodeAt(0));
    const reader = new Blob([bytes]).stream().pipeThrough(new DecompressionStream('gzip')).getReader();
    const chunks = [];
    let length = 0;
    try {
      while (true) {
        const { value, done } = await reader.read();
        if (done) break;
        length += value.byteLength;
        if (length > maxSdp) {
          await reader.cancel();
          throw new Error('Mã trả lời quá dài');
        }
        chunks.push(value);
      }
    } finally {
      reader.releaseLock();
    }
    const sdp = await new Blob(chunks).text();
    if (!sdp.startsWith('v=0\r\n') || !sdp.includes('\nm=audio ') || !sdp.includes('\na=candidate:')) {
      throw new Error('Mã trả lời thiếu thông tin kết nối');
    }
    return sdp;
  }

  function renderOffer(link) {
    const qr = qrcode(0, 'L');
    qr.addData(link);
    qr.make();
    const size = qr.getModuleCount();
    const cell = 5;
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

  function end(message) {
    const current = session;
    session = undefined;
    current?.peer.close();
    stopScanner();
    voice.srcObject = null;
    voice.muted = false;
    updateMute();
    mute.disabled = true;
    play.hidden = true;
    pairing.hidden = true;
    offerLink.value = answer.value = '';
    connect.disabled = false;
    start.disabled = false;
    stop.disabled = true;
    status.textContent = message;
  }

  async function playVoice() {
    const current = session;
    try {
      await voice.play();
      if (session === current) play.hidden = true;
    } catch {
      if (session === current && voice.srcObject) play.hidden = false;
    }
  }

  start.addEventListener('click', async () => {
    start.disabled = true;
    stop.disabled = false;
    status.textContent = 'Đang tạo QR ghép mic…';
    let current;
    try {
      const peer = new RTCPeerConnection({ iceServers: [] });
      current = { peer, id: base64Url(crypto.getRandomValues(new Uint8Array(12))) };
      session = current;
      peer.addTransceiver('audio', { direction: 'recvonly' });
      peer.addEventListener('track', ({ track }) => {
        if (session !== current) return;
        voice.srcObject = new MediaStream([track]);
        mute.disabled = false;
        void playVoice();
      });
      peer.addEventListener('connectionstatechange', () => {
        if (session !== current) return;
        if (peer.connectionState === 'connected') {
          status.textContent = 'Mic đã kết nối. Giữ trang mic mở trên điện thoại.';
        } else if (peer.connectionState === 'disconnected') {
          status.textContent = 'Mic bị gián đoạn. Đang chờ kết nối lại…';
        } else if (peer.connectionState === 'failed') {
          end('Không kết nối được mic. Kiểm tra hai máy ở cùng Wi-Fi rồi tạo QR mới.');
        }
      });
      await peer.setLocalDescription(await peer.createOffer());
      await waitForIce(peer);
      if (session !== current) return;
      const link = await encodeOffer(current.id, peer.localDescription.sdp);
      if (session !== current) return;
      renderOffer(link);
      offerLink.value = link;
      pairing.hidden = false;
      status.textContent = 'Chờ ghép mic từ điện thoại.';
    } catch (error) {
      if (session === current) end(error.message || 'Không tạo được QR ghép mic.');
    }
  });

  async function applyAnswer(code) {
    const current = session;
    if (!current || connect.disabled || pairing.hidden) return;
    connect.disabled = true;
    stopScanner();
    try {
      const sdp = await decodeAnswer(code.trim(), current.id);
      if (session !== current) return;
      status.textContent = 'Đang kết nối âm thanh…';
      await current.peer.setRemoteDescription({ type: 'answer', sdp });
      if (session !== current) return;
      pairing.hidden = true;
      answer.value = offerLink.value = '';
    } catch {
      if (session !== current) return;
      connect.disabled = false;
      status.textContent = 'Mã trả lời không hợp lệ. Dùng mã từ điện thoại đã quét QR của phiên này.';
    }
  }

  function stopScanner() {
    const current = scanner;
    scanner = undefined;
    clearTimeout(current?.timer);
    current?.stream?.getTracks().forEach((track) => track.stop());
    camera.srcObject = null;
    camera.hidden = true;
    scan.disabled = false;
    cancelScan.hidden = true;
  }

  scan.addEventListener('click', async () => {
    if (!session || scanner || connect.disabled) return;
    const current = {};
    scanner = current;
    scan.disabled = true;
    cancelScan.hidden = false;
    status.textContent = 'Đang mở webcam…';
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ video: { width: { ideal: 1280 }, height: { ideal: 720 } } });
      if (scanner !== current) {
        stream.getTracks().forEach((track) => track.stop());
        return;
      }
      current.stream = stream;
      camera.srcObject = stream;
      camera.hidden = false;
      await camera.play();
      if (scanner !== current) return;
      status.textContent = 'Đưa QR trả lời trên điện thoại vào khung webcam.';
      const frame = document.createElement('canvas');
      frame.width = camera.videoWidth;
      frame.height = camera.videoHeight;
      const context = frame.getContext('2d', { willReadFrequently: true });
      function readFrame() {
        if (camera.readyState >= HTMLMediaElement.HAVE_CURRENT_DATA) {
          context.drawImage(camera, 0, 0, frame.width, frame.height);
          const image = context.getImageData(0, 0, frame.width, frame.height);
          const result = jsQR(image.data, frame.width, frame.height, { inversionAttempts: 'dontInvert' });
          if (result?.data.startsWith(`CMA1.${session.id}.`)) {
            void applyAnswer(result.data);
            return;
          }
        }
        current.timer = setTimeout(readFrame, 180);
      }
      readFrame();
    } catch {
      if (scanner !== current) return;
      stopScanner();
      element('manual').open = true;
      status.textContent = 'Không mở được webcam. Kiểm tra quyền camera hoặc dán mã trả lời.';
    }
  });

  function updateVolume() {
    voice.volume = Number(volume.value) / 100;
    volumeValue.value = `${volume.value}%`;
  }

  function updateMute() {
    mute.textContent = voice.muted ? 'Bỏ tắt tiếng mic' : 'Tắt tiếng mic';
  }

  updateVolume();
  volume.addEventListener('input', updateVolume);
  mute.addEventListener('click', () => {
    voice.muted = !voice.muted;
    updateMute();
  });
  play.addEventListener('click', playVoice);
  connect.addEventListener('click', () => applyAnswer(answer.value));
  cancelScan.addEventListener('click', () => {
    stopScanner();
    status.textContent = 'Chờ ghép mic từ điện thoại.';
  });
  stop.addEventListener('click', () => end('Đã ngắt mic. Tạo QR mới để hát tiếp.'));
  window.addEventListener('pagehide', () => end('Đã ngắt mic.'));
})();
