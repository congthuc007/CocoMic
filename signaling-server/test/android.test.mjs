import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn, execFileSync } from 'node:child_process';
import { createInterface } from 'node:readline';
import { chromium } from 'playwright';
import { fixture } from './helpers.mjs';

const BUILD = 'com.kaius.cocomic';
const RUNNER = `${BUILD}.test/androidx.test.runner.AndroidJUnitRunner`;

test('two Chromium mics connect to the Android media mixer over native WebRTC', { timeout: 95_000 }, async (t) => {
  const serial = process.env.COCOMIC_ADB_SERIAL;
  assert.match(serial ?? '', /^emulator-\d+$/, 'Set COCOMIC_ADB_SERIAL to the dedicated test emulator');
  const adb = (...args) => execFileSync('adb', ['-s', serial, ...args], { encoding: 'utf8' });
  const { origin } = await fixture(t);
  const port = `tcp:${new URL(origin).port}`;
  adb('reverse', port, port);
  t.after(() => adb('reverse', '--remove', port));

  const browser = await chromium.launch({ args: ['--use-fake-ui-for-media-stream', '--use-fake-device-for-media-stream',
    '--disable-features=WebRtcHideLocalIpsWithMdns'] });
  t.after(() => browser.close());
  const pages = await Promise.all([browser.newPage(), browser.newPage()]);
  const processArgs = ['-s', serial, 'shell', 'am', 'instrument', '-w', '-r', '-e', 'class',
    `${BUILD}.CocoMicSmokeTest#wirelessFromBrowser`, '-e', 'cocomicLoopback', origin, RUNNER];
  const instrument = spawn('adb', processArgs, { stdio: ['ignore', 'pipe', 'pipe'] });
  t.after(() => { if (instrument.exitCode == null) instrument.kill(); });
  const lines = createInterface({ input: instrument.stdout });
  const output = [];
  instrument.stderr.on('data', (line) => output.push(line.toString()));
  let browserFlow;
  for await (const line of lines) {
    output.push(line);
    const match = line.match(/^INSTRUMENTATION_STATUS: cocomicRoomUrl=(.+)$/);
    if (!match || browserFlow) continue;
    browserFlow = Promise.all(pages.map(async (page, index) => {
      await page.goto(match[1]);
      await page.getByRole('textbox', { name: 'Tên mic' }).fill(`Mic ${index + 1}`);
      await page.getByRole('button', { name: 'Tham gia phòng' }).click();
      await page.getByRole('button', { name: 'Bật mic' }).click();
      await page.getByText('Mic đang phát.').waitFor({ timeout: 25_000 });
    })).then(() => null, (error) => error);
  }
  const androidResult = output.join('\n');
  assert.match(androidResult, /OK \(1 test\)/);
  assert.ok(browserFlow, androidResult);
  const error = await browserFlow;
  if (error) throw error;
});
