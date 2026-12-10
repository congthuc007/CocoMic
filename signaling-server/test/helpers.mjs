import { once } from 'node:events';
import { WebSocket } from 'ws';
import { createSignalingServer } from '../server.mjs';

export async function fixture(t, options) {
  const app = createSignalingServer(options);
  const listening = once(app.server, 'listening');
  app.server.listen(0, '127.0.0.1');
  await listening;
  const origin = `${options?.tls ? 'https' : 'http'}://127.0.0.1:${app.server.address().port}`;
  t.after(() => app.close());
  async function connect() {
    const socket = new WebSocket(origin.replace('http', 'ws') + '/ws');
    const buffered = [];
    const waiting = [];
    socket.on('message', (bytes) => {
      const data = JSON.parse(bytes.toString());
      const index = waiting.findIndex((item) => item.type === data.type);
      if (index >= 0) waiting.splice(index, 1)[0].resolve(data);
      else buffered.push(data);
    });
    await once(socket, 'open');
    return { socket, send: (msg) => socket.send(JSON.stringify(msg)), next(type) {
      const index = buffered.findIndex((item) => item.type === type);
      if (index >= 0) return Promise.resolve(buffered.splice(index, 1)[0]);
      return new Promise((resolve) => waiting.push({ type, resolve }));
    } };
  }
  return { origin, connect, server: app.server };
}
