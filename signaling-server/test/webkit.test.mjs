import test from 'node:test';
import assert from 'node:assert/strict';
import { webkit } from 'playwright';
import { fixture } from './helpers.mjs';

test('WebKit renders the mic page and distinguishes unavailable WebRTC from HTTP', { timeout: 15_000 }, async (t) => {
  const { origin } = await fixture(t);
  const browser = await webkit.launch();
  t.after(() => browser.close());
  const page = await browser.newPage();
  await page.goto(origin);
  await page.getByText('Quét mã QR trên máy chính để vào phòng.').waitFor();
  await page.getByText('Tác giả · Nguyễn Công Thức').waitFor();
  await page.addInitScript(() => { Object.defineProperty(window, 'RTCPeerConnection', { value: undefined }); });
  await page.goto(`${origin}/?compatibility-check=1#room=webkit-test`);
  assert.equal(await page.evaluate(() => isSecureContext), true);
  await page.getByText('Trình duyệt này chưa hỗ trợ mic WebRTC.', { exact: false }).waitFor();
  assert.equal(await page.getByRole('button', { name: 'Tham gia phòng' }).isEnabled(), false);
  await page.addInitScript(() => { Object.defineProperty(window, 'isSecureContext', { value: false }); });
  await page.goto(`${origin}/?compatibility-check=2#room=webkit-test`);
  await page.getByText('Mở liên kết HTTPS để dùng mic.').waitFor();
  assert.equal(await page.getByRole('button', { name: 'Tham gia phòng' }).isEnabled(), false);
});
