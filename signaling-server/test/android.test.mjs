import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn, execFile, execFileSync } from 'node:child_process';
import { mkdtemp, rm } from 'node:fs/promises';
import { createServer, request as forwardHttp } from 'node:http';
import { connect } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createInterface } from 'node:readline';
import { setTimeout as delay } from 'node:timers/promises';
import { promisify } from 'node:util';
import { chromium } from 'playwright';
import { fixture } from './helpers.mjs';
import { lanCertificate } from '../lan.mjs';

const BUILD = 'com.kaius.cocomic';
const RUNNER = `${BUILD}.test/androidx.test.runner.AndroidJUnitRunner`;
const HOLD_SECONDS = Number(process.env.COCOMIC_HOLD_SECONDS ?? 0);
assert.ok(Number.isInteger(HOLD_SECONDS) && HOLD_SECONDS >= 0 && HOLD_SECONDS <= 300, 'Use COCOMIC_HOLD_SECONDS from 0 to 300');
const INCLUDE_HOST = process.env.COCOMIC_INCLUDE_HOST === '1';
const MIC_COUNT = Number(process.env.COCOMIC_WEB_MICS ?? 2);
assert.ok(Number.isInteger(MIC_COUNT) && MIC_COUNT >= 1 && MIC_COUNT <= 4, 'Use COCOMIC_WEB_MICS from 1 to 4');
const exec = promisify(execFile);
const serial = process.env.COCOMIC_ADB_SERIAL;
assert.match(serial ?? '', /^emulator-\d+$/, 'Set COCOMIC_ADB_SERIAL to the dedicated test emulator');
const adb = (...args) => execFileSync('adb', ['-s', serial, ...args], { encoding: 'utf8', timeout: 12_000 });

function forwardPort(t, origin) {
  const port = `tcp:${new URL(origin).port}`;
  adb('reverse', port, port);
  t.after(() => adb('reverse', '--remove', port));
}

test('Android rejects an HTTPS room server signed by an unknown CA', { timeout: 30_000 }, async (t) => {
  const folder = await mkdtemp(join(tmpdir(), 'cocomic-android-tls-'));
  t.after(() => rm(folder, { recursive: true, force: true }));
  const { tls } = await lanCertificate(folder, '127.0.0.1');
  const { origin } = await fixture(t, { tls });
  forwardPort(t, origin);
  const result = await exec('adb', ['-s', serial, 'shell', 'am', 'instrument', '-w', '-r', '-e', 'class',
    `${BUILD}.CocoMicSmokeTest#rejectsUntrustedServer`, '-e', 'cocomicUntrusted', origin, RUNNER], { timeout: 25_000 });
  assert.match(result.stdout, /OK \(1 test\)/);
});

test(`${MIC_COUNT} Chromium mics reach Android ${INCLUDE_HOST ? 'with' : 'without'} the host mic and survive signaling loss`,
  { timeout: 95_000 + HOLD_SECONDS * 1_000 }, async (t) => {
  const { origin, server } = await fixture(t);
  forwardPort(t, origin);
  const active = new Map();
  const handshakes = { host: 0, mic: 0 };
  server.on('upgrade', (request, socket) => {
    const role = request.headers.origin ? 'mic' : 'host';
    active.set(socket, role);
    handshakes[role]++;
    socket.on('close', () => active.delete(socket));
  });

  // The desktop and Android emulator communicate over virtual NAT; mDNS names do not resolve across it.
  const browser = await chromium.launch({ args: ['--use-fake-ui-for-media-stream', '--use-fake-device-for-media-stream',
    '--disable-features=WebRtcHideLocalIpsWithMdns'] });
  t.after(() => browser.close());
  const pages = await Promise.all(Array.from({ length: MIC_COUNT }, () => browser.newPage()));
  for (const page of pages) page.setDefaultTimeout(15_000);
  const processArgs = ['-s', serial, 'shell', 'am', 'instrument', '-w', '-r', '-e', 'class',
    `${BUILD}.CocoMicSmokeTest#wirelessFromBrowser`, '-e', 'cocomicLoopback', origin,
    '-e', 'cocomicIncludeHost', String(INCLUDE_HOST), '-e', 'cocomicHoldSeconds', String(HOLD_SECONDS),
    '-e', 'cocomicMicCount', String(MIC_COUNT), RUNNER];
  const instrument = spawn('adb', processArgs, { stdio: ['ignore', 'pipe', 'pipe'] });
  t.after(() => { if (instrument.exitCode == null) instrument.kill(); });
  const lines = createInterface({ input: instrument.stdout });
  const output = [];
  instrument.stderr.on('data', (line) => output.push(line.toString()));
  let browserFlow;
  let interrupted = false;
  for await (const line of lines) {
    output.push(line);
    if (line === 'INSTRUMENTATION_STATUS: cocomicDropSignaling=1') {
      const host = [...active].find(([, role]) => role === 'host')?.[0];
      const mic = [...active].find(([, role]) => role === 'mic')?.[0];
      assert.ok(host && mic, 'Expected the host and a connected browser before disconnect');
      host.destroy();
      mic.destroy();
      interrupted = true;
    }
    const match = line.match(/^INSTRUMENTATION_STATUS: cocomicRoomUrl=(.+)$/);
    if (!match || browserFlow) continue;
    browserFlow = Promise.all(pages.map(async (page, index) => {
      await page.goto(match[1]);
      await page.getByRole('textbox', { name: 'Tên mic' }).fill(`Mic ${index + 1}`);
      await page.getByRole('button', { name: 'Tham gia phòng' }).click();
      await page.getByRole('button', { name: 'Bật mic' }).click();
    })).then(() => null, (error) => error);
  }
  const androidResult = output.join('\n');
  assert.match(androidResult, /OK \(1 test\)/);
  assert.ok(browserFlow, androidResult);
  const error = await browserFlow;
  if (error) throw error;
  assert.ok(interrupted && handshakes.host >= 2 && handshakes.mic >= MIC_COUNT + 1, 'Host and browser reopened signaling');
});

test('Chromium joins the HTTPS room served by the Android app and sends live audio',
  { timeout: 105_000 }, async (t) => {
  const instrument = spawn('adb', ['-s', serial, 'shell', 'am', 'instrument', '-w', '-r', '-e', 'class',
    `${BUILD}.CocoMicSmokeTest#lanFromBrowser`, '-e', 'cocomicTestLan', 'true', RUNNER],
  { stdio: ['ignore', 'pipe', 'pipe'] });
  t.after(() => { if (instrument.exitCode == null) instrument.kill(); });
  const lines = createInterface({ input: instrument.stdout });
  const output = [];
  instrument.stderr.on('data', (chunk) => output.push(chunk.toString()));
  let link;
  let spki;
  let setup;
  let browserFlow;
  for await (const line of lines) {
    output.push(line);
    link ||= line.match(/^INSTRUMENTATION_STATUS: cocomicLanLink=(https:\/\/.+)$/)?.[1];
    spki ||= line.match(/^INSTRUMENTATION_STATUS: cocomicLanSpki=([A-Za-z0-9+/=]+)$/)?.[1];
    setup ||= line.match(/^INSTRUMENTATION_STATUS: cocomicIphoneSetup=(http:\/\/.+)$/)?.[1];
    if (!link || !spki || !setup || browserFlow) continue;
    browserFlow = joinLanMic(t, new URL(link), new URL(setup), spki).then(() => null, (error) => error);
  }
  const result = output.join('\n');
  assert.ok(browserFlow, result);
  const error = await browserFlow;
  if (error) throw new Error(result, { cause: error });
  assert.match(result, /OK \(1 test\)/, result);
});

async function relayLanPort(t, url) {
  assert.match(url.hostname, /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/);
  // The emulator's LAN address is private to its virtual network. Tunnel only the test
  // signaling and setup sockets through ADB. DTLS/SRTP audio still goes directly between peers.
  const relay = spawn('adb', ['-s', serial, 'shell', '-T', 'toybox', 'nc', '-s', '127.0.0.1',
    '-p', url.port, '-L', 'toybox', 'nc', '-w', '5', url.hostname, url.port],
  { stdio: ['ignore', 'ignore', 'inherit'] });
  const target = `tcp:${url.port}`;
  const forward = adb('forward', 'tcp:0', target).trim();
  t.after(() => {
    relay.kill();
    adb('forward', '--remove', `tcp:${forward}`);
  });
  assert.match(forward, /^\d+$/);
  await delay(250);
  assert.equal(relay.exitCode, null, 'Emulator TCP relay exited');
  return Number(forward);
}

async function joinLanMic(t, url, setup, spki) {
  assert.equal(setup.hostname, url.hostname);
  const [securePort, setupPort] = await Promise.all([relayLanPort(t, url), relayLanPort(t, setup)]);
  const proxy = createServer((incoming, response) => {
    const target = new URL(incoming.url, setup);
    if (incoming.method !== 'GET' || target.origin !== setup.origin) return response.writeHead(502).end();
    const bridge = forwardHttp({
      host: '127.0.0.1', port: setupPort, path: target.pathname,
      headers: { host: setup.host, connection: 'close' },
    }, (upstream) => {
      response.writeHead(upstream.statusCode, upstream.headers);
      upstream.pipe(response);
    });
    bridge.on('error', () => response.destroy());
    bridge.end();
  });
  const tunnels = new Set();
  proxy.on('connect', (request, socket, head) => {
    if (request.url !== url.host) return socket.destroy();
    const bridge = connect(securePort, '127.0.0.1');
    tunnels.add(bridge);
    bridge.on('error', () => socket.destroy());
    bridge.on('close', () => { tunnels.delete(bridge); socket.destroy(); });
    socket.on('error', () => bridge.destroy());
    socket.on('close', () => bridge.destroy());
    bridge.on('connect', () => {
      socket.write('HTTP/1.1 200 Connection Established\r\n\r\n');
      if (head.length) bridge.write(head);
      socket.pipe(bridge).pipe(socket);
    });
  });
  await new Promise((resolve) => proxy.listen(0, '127.0.0.1', resolve));
  t.after(() => { for (const bridge of tunnels) bridge.destroy(); proxy.close(); });
  // The test already validates the normal certificate chain and IP SAN in Android.
  // Let desktop Chromium trust only the verified leaf key for this run.
  const browser = await chromium.launch({
    proxy: { server: `http://127.0.0.1:${proxy.address().port}` },
    args: [`--ignore-certificate-errors-spki-list=${spki}`, '--use-fake-ui-for-media-stream',
      '--use-fake-device-for-media-stream', '--disable-features=WebRtcHideLocalIpsWithMdns'],
  });
  t.after(() => browser.close());
  const page = await browser.newPage();
  page.setDefaultTimeout(15_000);
  await page.goto(setup.href);
  const profile = page.getByRole('link', { name: 'Tải hồ sơ HTTPS' });
  assert.match(await profile.getAttribute('href'), /\/CocoMic-LAN\.mobileconfig$/);
  const openRoom = page.getByRole('link', { name: 'Mở phòng mic' });
  assert.equal(await openRoom.getAttribute('href'), url.href);
  await Promise.all([page.waitForURL(url.href, { waitUntil: 'load' }), openRoom.click()]);
  assert.equal(await page.evaluate(() => isSecureContext && !!navigator.mediaDevices), true);
  await page.getByRole('textbox', { name: 'Tên mic' }).fill('Mic Wi-Fi');
  await page.getByRole('button', { name: 'Tham gia phòng' }).click();
  await page.getByRole('button', { name: 'Bật mic' }).click();
}

test('two-way QR pairs the static Pages mic with Android without a signaling server',
  { timeout: 95_000 }, async (t) => {
  const instrument = spawn('adb', ['-s', serial, 'shell', 'am', 'instrument', '-w', '-r', '-e', 'class',
    `${BUILD}.CocoMicSmokeTest#twoWayQrFromBrowser`, '-e', 'cocomicTestQr', 'true', RUNNER],
  { stdio: ['ignore', 'pipe', 'pipe'] });
  t.after(() => { if (instrument.exitCode == null) instrument.kill(); });
  const lines = createInterface({ input: instrument.stdout });
  const output = [];
  instrument.stderr.on('data', (chunk) => output.push(chunk.toString()));
  let flow;
  for await (const line of lines) {
    output.push(line);
    const url = line.match(/^INSTRUMENTATION_STATUS: cocomicQrOffer=(https:\/\/.+)$/)?.[1];
    if (!url || flow) continue;
    flow = pairQrInBrowser(t, new URL(url)).then(() => null, (error) => error);
  }
  const result = output.join('\n');
  assert.ok(flow, result);
  const error = await flow;
  if (error) throw new Error(result, { cause: error });
  assert.match(result, /OK \(1 test\)/, result);
});

async function pairQrInBrowser(t, offer) {
  assert.equal(offer.origin + offer.pathname, 'https://congthuc007.github.io/CocoMic/');
  const pageUrl = new URL(process.env.COCOMIC_QR_PAGE ?? offer.href);
  pageUrl.hash = offer.hash;
  const browser = await chromium.launch({ args: ['--use-fake-ui-for-media-stream', '--use-fake-device-for-media-stream',
    '--disable-features=WebRtcHideLocalIpsWithMdns'] });
  t.after(() => browser.close());
  const page = await browser.newPage();
  page.setDefaultTimeout(18_000);
  const sockets = [];
  page.on('websocket', (socket) => sockets.push(socket.url()));
  const response = await page.goto(pageUrl.href);
  assert.equal(response?.status(), 200);
  await page.getByRole('button', { name: 'Bật mic' }).click();
  const canvas = page.getByRole('img', { name: 'Mã QR trả lời để máy chính quét' });
  await canvas.waitFor({ state: 'visible' });
  const { size, bits } = await canvas.evaluate((node) => {
    const cell = 6; // Sample the rendered image, including its quiet zone.
    const size = node.width / cell;
    const rgba = node.getContext('2d').getImageData(0, 0, node.width, node.height).data;
    const bytes = new Uint8Array(Math.ceil(size * size / 8));
    for (let i = 0; i < size * size; i++) {
      const x = i % size * cell + cell / 2;
      const y = Math.floor(i / size) * cell + cell / 2;
      if (rgba[(y * node.width + x) * 4] < 128) bytes[i >> 3] |= 1 << (i % 8);
    }
    return { size, bits: btoa(String.fromCharCode(...bytes)) };
  });
  adb('shell', 'am', 'broadcast', '-a', 'com.kaius.cocomic.test.QR_REPLY',
    '--ei', 'size', String(size), '--es', 'canvas', bits);
  await page.getByText('Mic đang phát. Giữ trang này mở khi hát.').waitFor();
  assert.deepEqual(sockets, []);
}
