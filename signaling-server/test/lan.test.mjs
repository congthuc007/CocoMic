import test from 'node:test';
import assert from 'node:assert/strict';
import { X509Certificate } from 'node:crypto';
import { once } from 'node:events';
import { mkdtemp, readFile, rm } from 'node:fs/promises';
import { get } from 'node:https';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { WebSocket } from 'ws';
import { isLocalAddress, lanCertificate } from '../lan.mjs';
import { createSignalingServer } from '../server.mjs';

test('LAN mode accepts private IPv4 addresses and loopback', () => {
  for (const value of ['127.0.0.1', '192.168.1.54', '10.1.2.3', '172.31.5.1']) assert.ok(isLocalAddress(value));
  for (const value of ['8.8.8.8', '172.32.1.1', '0.0.0.0', 'localhost', '192.168.1.1/24']) assert.equal(isLocalAddress(value), false);
});

test('HTTPS and WSS verify the issued LAN IP against the local CA', { timeout: 15_000 }, async (t) => {
  const folder = await mkdtemp(join(tmpdir(), 'cocomic-lan-test-'));
  t.after(() => rm(folder, { recursive: true, force: true }));
  const { tls, ca, caFile } = await lanCertificate(folder, '127.0.0.1');
  assert.equal(new X509Certificate(await readFile(caFile)).fingerprint256, new X509Certificate(ca).fingerprint256);
  assert.equal(new X509Certificate(tls.cert).checkIP('127.0.0.1'), '127.0.0.1');
  const again = await lanCertificate(folder, '127.0.0.1');
  assert.deepEqual(again.tls.cert, tls.cert);
  const app = createSignalingServer({ tls });
  t.after(() => app.close());
  const ready = once(app.server, 'listening');
  app.server.listen(0, '127.0.0.1');
  await ready;
  const host = `127.0.0.1:${app.server.address().port}`;
  const health = (options) => new Promise((resolve, reject) => {
    get(`https://${host}/health`, options, async (response) => {
      const chunks = [];
      for await (const chunk of response) chunks.push(chunk);
      resolve({ code: response.statusCode, text: Buffer.concat(chunks).toString() });
    }).on('error', reject);
  });
  await assert.rejects(health({}), /certificate/i);
  assert.deepEqual(await health({ ca }), { code: 200, text: 'ok' });
  const ws = new WebSocket(`wss://${host}/ws`, { ca, origin: `https://${host}` });
  await once(ws, 'open');
  const reply = once(ws, 'message');
  ws.send(JSON.stringify({ type: 'create' }));
  assert.equal(JSON.parse((await reply)[0]).type, 'room.created');
  ws.close();
});
