import { randomBytes, randomInt } from 'node:crypto';
import { createServer } from 'node:http';
import { createServer as createHttpsServer } from 'node:https';
import { readFile } from 'node:fs/promises';
import { pathToFileURL } from 'node:url';
import { WebSocket, WebSocketServer } from 'ws';

const assets = new Map([
  ['/', ['index.html', 'text/html; charset=utf-8']],
  ['/mic.js', ['mic.js', 'text/javascript; charset=utf-8']],
  ['/mic.css', ['mic.css', 'text/css; charset=utf-8']],
  ['/laptop', ['laptop.html', 'text/html; charset=utf-8']],
  ['/laptop.js', ['laptop.js', 'text/javascript; charset=utf-8']],
  ['/voice-output.js', ['voice-output.js', 'text/javascript; charset=utf-8']],
  ['/qrcode.mjs', ['../signaling-server/node_modules/qrcode-generator/dist/qrcode.mjs', 'text/javascript; charset=utf-8']],
  ['/latency', ['latency.html', 'text/html; charset=utf-8']],
  ['/latency.css', ['latency.css', 'text/css; charset=utf-8']],
  ['/latency.mjs', ['latency.mjs', 'text/javascript; charset=utf-8']],
  ['/latency-analysis.mjs', ['latency-analysis.mjs', 'text/javascript; charset=utf-8']],
  ['/latency-report.mjs', ['latency-report.mjs', 'text/javascript; charset=utf-8']],
]);
const token = () => randomBytes(12).toString('base64url');

export function createSignalingServer({ publicOrigin, tls, laptopPort, maxMics = 4, roomLifetimeMs = 4 * 60 * 60_000, reconnectMs = 25_000 } = {}) {
  const rooms = new Map();
  const handle = async (request, response) => {
    const path = request.url.split('?')[0];
    const localAnalysis = path === '/latency';
    const connections = localAnalysis ? "connect-src 'none'; form-action 'none'" : "connect-src 'self' wss: ws:";
    response.setHeader('Content-Security-Policy', `default-src 'none'; script-src 'self'; style-src 'self'; ${connections}; base-uri 'none'; frame-ancestors 'none'`);
    response.setHeader('Permissions-Policy', localAnalysis ? 'microphone=(), camera=()' : 'microphone=(self), camera=()');
    response.setHeader('Referrer-Policy', 'no-referrer');
    response.setHeader('X-Content-Type-Options', 'nosniff');
    response.setHeader('Cache-Control', 'no-store');
    if (request.method !== 'GET') return response.writeHead(405).end();
    if (path === '/health') return response.writeHead(200).end('ok');
    const asset = assets.get(path);
    if (!asset) return response.writeHead(404).end();
    try {
      const bytes = await readFile(new URL(`../web-mic/${asset[0]}`, import.meta.url));
      response.writeHead(200, { 'Content-Type': asset[1] }).end(bytes);
    } catch {
      response.writeHead(500).end();
    }
  };
  const server = tls ? createHttpsServer(tls, handle) : createServer(handle);
  const laptopServer = laptopPort ? createServer(handle) : null;
  const sockets = new WebSocketServer({ noServer: true, maxPayload: 32 * 1024 });
  const send = (ws, message) => {
    if (ws?.readyState !== WebSocket.OPEN) return;
    if (ws.bufferedAmount > 128 * 1024) return ws.terminate();
    ws.send(JSON.stringify(message));
  };
  const fail = (ws, code) => send(ws, { type: 'error', code });
  const describe = (mic) => ({ peer: mic.id, name: mic.name, admitted: mic.admitted, active: mic.active });
  const removeMic = (room, mic) => {
    room.mics.delete(mic.id);
    send(room.host, { type: 'mic.left', peer: mic.id });
  };
  const closeRoom = (room) => {
    rooms.delete(room.id);
    send(room.host, { type: 'room.closed' });
    room.host?.close(1000, 'room ended');
    for (const mic of room.mics.values()) {
      send(mic.ws, { type: 'room.closed' });
      mic.ws?.close(1000, 'room ended');
    }
    room.mics.clear();
  };

  function upgrade(request, socket, head, laptop = false) {
    const origin = request.headers.origin;
    const expected = laptop ? `http://127.0.0.1:${laptopPort}` : publicOrigin ?? `${tls ? 'https' : 'http'}://${request.headers.host}`;
    if (request.url !== '/ws' || (origin && origin !== expected) || sockets.clients.size >= 128) {
      socket.end('HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n');
      return;
    }
    sockets.handleUpgrade(request, socket, head, (ws) => sockets.emit('connection', ws, laptop));
  }
  server.on('upgrade', (request, socket, head) => upgrade(request, socket, head));
  laptopServer?.on('upgrade', (request, socket, head) => upgrade(request, socket, head, true));

  sockets.on('connection', (ws, laptop) => {
    let room;
    let member;
    let budget = 120;
    let windowEnds = Date.now() + 10_000;
    let alive = true;
    ws.on('error', () => ws.terminate());
    ws.on('pong', () => { alive = true; });
    const handshake = setTimeout(() => { if (!room) ws.close(1008, 'handshake expired'); }, 12_000);
    const ping = setInterval(() => {
      if (!alive) return ws.terminate();
      alive = false;
      ws.ping();
    }, 20_000);
    ws.on('close', () => {
      clearTimeout(handshake);
      clearInterval(ping);
      if (!room || !rooms.has(room.id)) return;
      if (!member && room.host === ws) {
        room.host = null;
        room.reconnectUntil = Date.now() + reconnectMs;
      } else if (member?.ws === ws && room.mics.has(member.id)) {
        member.ws = null;
        member.reconnectUntil = Date.now() + reconnectMs;
      }
    });
    ws.on('message', (bytes, binary) => {
      const now = Date.now();
      if (now >= windowEnds) { budget = 120; windowEnds = now + 10_000; }
      if (binary || --budget < 0) return ws.close(1008, 'invalid message rate or format');
      let msg;
      try { msg = JSON.parse(bytes.toString()); } catch { return fail(ws, 'bad_message'); }
      if (!msg || typeof msg.type !== 'string') return fail(ws, 'bad_message');

      if (!room) {
        if (msg.type === 'create' || msg.type === 'create.pin') {
          if (rooms.size >= 24) return fail(ws, 'capacity');
          room = { id: token(), resume: token(), host: ws, mics: new Map(), expires: now + roomLifetimeMs };
          if (msg.type === 'create.pin') {
            room.pinExpires = now + 3 * 60_000;
            room.pinRoom = true;
            room.pinFailures = 0;
          }
          rooms.set(room.id, room);
          return send(ws, { type: 'room.created', room: room.id, resume: room.resume, confirmPin: room.pinRoom,
            phoneOrigin: laptop && room.pinRoom ? publicOrigin : undefined });
        }
        if (msg.type === 'room.resume' || msg.type === 'mic.resume') {
          const target = rooms.get(msg.room);
          if (!target || target.expires <= now || (!target.host && target.reconnectUntil <= now)) return fail(ws, 'room_missing');
          if (msg.type === 'room.resume') {
            if (msg.resume !== target.resume) return fail(ws, 'room_missing');
            const previous = target.host;
            room = target;
            room.host = ws;
            previous?.close(1000, 'replaced');
            return send(ws, { type: 'room.resumed', room: room.id, mics: [...room.mics.values()].map(describe) });
          }
          const mic = target.mics.get(msg.peer);
          if (!mic || mic.resume !== msg.resume || (!mic.ws && mic.reconnectUntil <= now)) return fail(ws, 'room_missing');
          const previous = mic.ws;
          member = mic;
          room = target;
          member.ws = ws;
          previous?.close(1000, 'replaced');
          return send(ws, { type: 'mic.resumed', admitted: member.admitted, pin: member.pin });
        }
        const usePin = msg.type === 'join.pin';
        if ((!usePin && msg.type !== 'join') || typeof msg.room !== 'string' || typeof msg.name !== 'string') {
          return fail(ws, 'bad_message');
        }
        const target = rooms.get(msg.room);
        if (!target || target.expires <= now || (!target.host && target.reconnectUntil <= now)) return fail(ws, 'room_missing');
        if (usePin !== Boolean(target.pinRoom) || (usePin && target.pinExpires <= now)) return fail(ws, 'room_missing');
        if (!target.host) return fail(ws, 'host_offline');
        if (target.mics.size >= (target.pinRoom ? 1 : maxMics)) return fail(ws, 'room_full');
        member = { id: token(), resume: token(), ws, name: msg.name.trim().slice(0, 24) || 'Mic', admitted: false, active: false };
        if (usePin) member.pin = String(randomInt(10_000)).padStart(4, '0');
        room = target;
        room.mics.set(member.id, member);
        send(ws, { type: 'room.waiting', peer: member.id, resume: member.resume, pin: member.pin });
        return send(room.host, { type: 'mic.pending', peer: member.id, name: member.name });
      }

      if (rooms.get(room.id) !== room || (member ? member.ws !== ws || room.mics.get(member.id) !== member : room.host !== ws)) return;
      if (room.expires <= now) return closeRoom(room);
      if (!member && msg.type === 'room.close') return closeRoom(room);
      if (member && msg.type === 'mic.leave') {
        removeMic(room, member);
        return ws.close(1000, 'left');
      }
      const peer = member ?? room.mics.get(msg.peer);
      if (!peer) return fail(ws, 'peer_missing');
      if (!member && msg.type === 'mic.admit') {
        if (peer.admitted) return;
        if (room.pinRoom) {
          if (room.pinExpires <= now) return closeRoom(room);
          if (typeof msg.pin !== 'string' || msg.pin !== peer.pin) {
            if (++room.pinFailures >= 5) return closeRoom(room);
            return fail(ws, 'pin_wrong');
          }
          peer.pin = undefined;
          room.pinExpires = 0;
        }
        peer.admitted = true;
        send(peer.ws, { type: 'mic.admitted' });
        if (room.pinRoom) send(ws, { type: 'mic.confirmed', peer: peer.id });
        return;
      }
      if (!member && msg.type === 'mic.kick') {
        send(peer.ws, { type: 'mic.removed' });
        peer.ws?.close(1000, 'removed');
        return removeMic(room, peer);
      }
      if (!peer.admitted) return fail(ws, 'awaiting_admission');
      const allowed = member ? ['rtc.offer', 'rtc.ice', 'mic.status'] : ['rtc.answer', 'rtc.ice'];
      if (!allowed.includes(msg.type)) return fail(ws, 'bad_message');
      if (msg.type === 'rtc.ice' && (typeof msg.candidate !== 'string' || msg.candidate.length > 2048 ||
        (msg.mid != null && (typeof msg.mid !== 'string' || msg.mid.length > 64)) ||
        !Number.isInteger(msg.index) || msg.index < 0 || msg.index > 16)) return fail(ws, 'bad_message');
      if (['rtc.offer', 'rtc.answer'].includes(msg.type) &&
        (typeof msg.sdp !== 'string' || msg.sdp.length > 24 * 1024)) return fail(ws, 'bad_message');
      if (msg.type === 'mic.status') {
        if (typeof msg.active !== 'boolean') return fail(ws, 'bad_message');
        peer.active = msg.active;
      }
      const recipient = member ? room.host : peer.ws;
      if (!recipient && msg.type === 'rtc.offer') return fail(ws, 'peer_offline');
      send(recipient, { type: msg.type, peer: peer.id, sdp: msg.sdp,
        candidate: msg.candidate, mid: msg.mid, index: msg.index, active: msg.active });
    });
  });
  const expiry = setInterval(() => {
    const now = Date.now();
    for (const room of rooms.values()) {
      if (room.expires <= now || (!room.host && room.reconnectUntil <= now)) {
        closeRoom(room);
        continue;
      }
      for (const mic of room.mics.values()) if (!mic.ws && mic.reconnectUntil <= now) removeMic(room, mic);
    }
  }, Math.max(25, Math.min(1_000, reconnectMs)));
  server.on('close', () => clearInterval(expiry));
  return { server, laptopServer, async close() {
    for (const room of rooms.values()) closeRoom(room);
    for (const ws of sockets.clients) ws.terminate();
    sockets.close();
    await Promise.all([server, laptopServer].filter(Boolean).map((instance) => new Promise((resolve) => {
      instance.close(resolve);
      instance.closeAllConnections();
    })));
  } };
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const publicOrigin = process.env.PUBLIC_ORIGIN;
  if (publicOrigin && new URL(publicOrigin).origin !== publicOrigin) throw new Error('PUBLIC_ORIGIN must be an origin');
  const { server, close } = createSignalingServer({ publicOrigin });
  const host = process.env.HOST || '127.0.0.1';
  const port = Number(process.env.PORT || 8080);
  server.listen(port, host, () => console.log(`CocoMic signaling listening on ${host}:${port}`));
  for (const signal of ['SIGINT', 'SIGTERM']) process.once(signal, () => void close());
}
