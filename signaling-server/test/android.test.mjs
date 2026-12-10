import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn, execFile, execFileSync } from 'node:child_process';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createInterface } from 'node:readline';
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
