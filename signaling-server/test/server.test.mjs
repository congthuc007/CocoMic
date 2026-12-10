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
  mic.send({ type: 'mic.leave' });
  assert.equal((await host.next('mic.left')).peer, peer);
  const replacement = await connect();
  replacement.send({ type: 'join', room, name: 'Two' });
  assert.equal((await host.next('mic.pending')).name, 'Two');
});

test('host and mic can resume the same admitted session with separate credentials', { timeout: 5_000 }, async (t) => {
  const { connect } = await fixture(t);
  const host = await connect();
  host.send({ type: 'create' });
  const first = await host.next('room.created');
  const mic = await connect();
  mic.send({ type: 'join', room: first.room, name: 'One' });
  const identity = await mic.next('room.waiting');
  await host.next('mic.pending');
  host.send({ type: 'mic.admit', peer: identity.peer });
  await mic.next('mic.admitted');
  mic.send({ type: 'mic.status', active: true });
  await host.next('mic.status');
  host.socket.close();
  mic.socket.close();
  const newHost = await connect();
  newHost.send({ type: 'room.resume', room: first.room, resume: first.resume });
  assert.deepEqual((await newHost.next('room.resumed')).mics,
    [{ peer: identity.peer, name: 'One', admitted: true, active: true }]);
  const newMic = await connect();
  newMic.send({ type: 'mic.resume', room: first.room, peer: identity.peer, resume: identity.resume });
  assert.equal((await newMic.next('mic.resumed')).admitted, true);
  newMic.send({ type: 'mic.status', active: false });
  assert.equal((await newHost.next('mic.status')).active, false);
});

test('keeps each microphone addressable while the other ones stay connected', { timeout: 5_000 }, async (t) => {
  const { connect } = await fixture(t);
  const host = await connect();
  host.send({ type: 'create' });
  const { room } = await host.next('room.created');
  const members = [];
  for (let index = 0; index < 4; index++) {
    const mic = await connect();
    mic.send({ type: 'join', room, name: `Mic ${index}` });
    const { peer } = await host.next('mic.pending');
    host.send({ type: 'mic.admit', peer });
    await mic.next('mic.admitted');
    members.push({ mic, peer });
  }
  host.send({ type: 'mic.kick', peer: members[1].peer });
  await members[1].mic.next('mic.removed');
  await host.next('mic.left');
  for (const { mic, peer } of members.filter((_, index) => index !== 1)) {
    mic.send({ type: 'mic.status', active: true });
    assert.equal((await host.next('mic.status')).peer, peer);
  }
});
