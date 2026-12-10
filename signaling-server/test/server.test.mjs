import test from 'node:test';
import assert from 'node:assert/strict';
import { fixture } from './helpers.mjs';

test('serves the mic page, credit, and a local health check', { timeout: 5_000 }, async (t) => {
  const { origin } = await fixture(t);
  const page = await fetch(origin);
  assert.equal(page.status, 200);
  assert.match(await page.text(), /Tác giả · Nguyễn Công Thức/);
  assert.equal(await (await fetch(`${origin}/health`)).text(), 'ok');
});

test('host admission gates signaling and the server assigns the sender ID', { timeout: 5_000 }, async (t) => {
  const { connect } = await fixture(t, { maxMics: 1 });
  const host = await connect();
  host.send({ type: 'create' });
  const { room } = await host.next('room.created');
  const mic = await connect();
  mic.send({ type: 'join', room, name: 'Thức' });
  await mic.next('room.waiting');
  const pending = await host.next('mic.pending');
  assert.equal(pending.name, 'Thức');
  mic.send({ type: 'rtc.offer', sdp: 'first' });
  assert.equal((await mic.next('error')).code, 'awaiting_admission');
  host.send({ type: 'mic.admit', peer: pending.peer });
  await mic.next('mic.admitted');
  mic.send({ type: 'rtc.offer', sdp: 'offer for host', peer: 'untrusted' });
  assert.deepEqual(await host.next('rtc.offer'), { type: 'rtc.offer', peer: pending.peer, sdp: 'offer for host' });
  host.send({ type: 'rtc.answer', peer: pending.peer, sdp: 'answer for mic' });
  assert.equal((await mic.next('rtc.answer')).sdp, 'answer for mic');
  const extra = await connect();
  extra.send({ type: 'join', room, name: 'Another' });
  assert.equal((await extra.next('error')).code, 'room_full');
  host.send({ type: 'room.close' });
  await mic.next('room.closed');
});

test('mic departure releases a room slot', { timeout: 5_000 }, async (t) => {
  const { connect } = await fixture(t, { maxMics: 1 });
  const host = await connect();
  host.send({ type: 'create' });
  const { room } = await host.next('room.created');
  const mic = await connect();
  mic.send({ type: 'join', room, name: 'One' });
  const { peer } = await host.next('mic.pending');
  mic.socket.close();
  assert.equal((await host.next('mic.left')).peer, peer);
  const replacement = await connect();
  replacement.send({ type: 'join', room, name: 'Two' });
  assert.equal((await host.next('mic.pending')).name, 'Two');
});
