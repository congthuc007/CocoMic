import test from 'node:test';
import assert from 'node:assert/strict';
import { spawn, execFileSync } from 'node:child_process';
import { createInterface } from 'node:readline';
import { chromium } from 'playwright';
import { fixture } from './helpers.mjs';

const BUILD = 'com.kaius.cocomic';
const RUNNER = `${BUILD}.test/androidx.test.runner.AndroidJUnitRunner`;
const HOLD_SECONDS = Number(process.env.COCOMIC_HOLD_SECONDS ?? 0);
assert.ok(Number.isInteger(HOLD_SECONDS) && HOLD_SECONDS >= 0 && HOLD_SECONDS <= 300, 'Use COCOMIC_HOLD_SECONDS from 0 to 300');
const INCLUDE_HOST = process.env.COCOMIC_INCLUDE_HOST === '1';

test(`two Chromium mics reach the Android mixer ${INCLUDE_HOST ? 'with' : 'without'} the host mic`,
  { timeout: 95_000 + HOLD_SECONDS * 1_000 }, async (t) => {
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
  for (const page of pages) page.setDefaultTimeout(15_000);
  const processArgs = ['-s', serial, 'shell', 'am', 'instrument', '-w', '-r', '-e', 'class',
    `${BUILD}.CocoMicSmokeTest#wirelessFromBrowser`, '-e', 'cocomicLoopback', origin,
    '-e', 'cocomicIncludeHost', String(INCLUDE_HOST), '-e', 'cocomicHoldSeconds', String(HOLD_SECONDS), RUNNER];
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
    })).then(() => null, (error) => error);
  }
  const androidResult = output.join('\n');
  assert.match(androidResult, /OK \(1 test\)/);
  assert.ok(browserFlow, androidResult);
  const error = await browserFlow;
  if (error) throw error;
});
