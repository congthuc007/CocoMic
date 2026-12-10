import test from 'node:test';
import assert from 'node:assert/strict';
import { chromium } from 'playwright';
import { fixture } from './helpers.mjs';

test('browser mic signals a real audio sender and stops capture on mute', { timeout: 30_000 }, async (t) => {
  const { origin, connect } = await fixture(t);
  const browser = await chromium.launch({ args: ['--use-fake-ui-for-media-stream', '--use-fake-device-for-media-stream'] });
  t.after(() => browser.close());
  const mic = await browser.newPage();
  await mic.addInitScript(() => {
    const Socket = window.WebSocket;
    window.WebSocket = class extends Socket {
      constructor(url) { super(url); window.testSocket = this; }
    };
    const getMedia = navigator.mediaDevices.getUserMedia.bind(navigator.mediaDevices);
    navigator.mediaDevices.getUserMedia = async (...args) => {
      const stream = await getMedia(...args);
      window.testTrack = stream.getAudioTracks()[0];
      return stream;
    };
  });
  const receiver = await browser.newPage();
  await receiver.goto(origin);
  const host = await connect();
  host.send({ type: 'create' });
  const { room } = await host.next('room.created');
  await mic.goto(`${origin}/#room=${room}`);
  await mic.getByRole('button', { name: 'Tham gia phòng' }).click();
  const { peer } = await host.next('mic.pending');
  host.send({ type: 'mic.admit', peer });
  await mic.getByRole('button', { name: 'Bật mic' }).click();
  const { sdp } = await host.next('rtc.offer');
  const answer = await receiver.evaluate(async (offer) => {
    const connection = new RTCPeerConnection({ iceServers: [] });
    window.receiver = connection;
    await connection.setRemoteDescription({ type: 'offer', sdp: offer });
    await connection.setLocalDescription(await connection.createAnswer());
    if (connection.iceGatheringState !== 'complete') await new Promise((resolve) => {
      connection.addEventListener('icegatheringstatechange', () => {
        if (connection.iceGatheringState === 'complete') resolve();
      });
    });
    return connection.localDescription.sdp;
  }, sdp);
  host.send({ type: 'rtc.answer', peer, sdp: answer });
  const candidate = await host.next('rtc.ice');
  await receiver.evaluate(({ candidate, mid, index }) => window.receiver.addIceCandidate({
    candidate, sdpMid: mid, sdpMLineIndex: index,
  }), candidate);
  await receiver.waitForFunction(async () => {
    const reports = await window.receiver.getStats();
    return [...reports.values()].some((r) => r.type === 'inbound-rtp' && r.kind === 'audio' && r.bytesReceived > 0);
  });
  assert.equal((await host.next('mic.status')).active, true);
  await mic.evaluate(() => window.testSocket.close(4001, 'test reconnect'));
  assert.equal((await host.next('mic.status')).active, true);
  await mic.getByText('Mic đang phát.').waitFor();
  assert.equal(await mic.evaluate(() => window.testTrack.readyState), 'live');
  await mic.getByRole('button', { name: 'Tắt mic' }).click();
  assert.equal(await mic.evaluate(() => window.testTrack.readyState), 'ended');
  assert.equal((await host.next('mic.status')).active, false);
  host.send({ type: 'room.close' });
  await mic.getByText('Máy chính đã đóng phòng.').waitFor();
});
