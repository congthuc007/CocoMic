import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { chromium } from 'playwright';
import { fixture } from './helpers.mjs';
import { delays, recording, wav } from './latency-fixtures.mjs';

test('browser analyzes a real WAV locally and updates the median when trials are excluded', { timeout: 15_000 }, async (t) => {
  const { origin } = await fixture(t);
  const browser = await chromium.launch();
  t.after(() => browser.close());
  const page = await browser.newPage();
  const uploads = [];
  page.on('request', (request) => { if (request.method() !== 'GET' || request.postData()) uploads.push(request.url()); });
  const response = await page.goto(`${origin}/latency`);
  assert.equal(response.headers()['permissions-policy'], 'microphone=(), camera=()');
  assert.match(response.headers()['content-security-policy'], /connect-src 'none'; form-action 'none'/);
  for (const [name, buffer] of [['invalid.wav', Buffer.from('invalid')], ['trials.wav', wav(recording(delays))]]) {
    await page.getByLabel('Bản ghi âm thanh').setInputFiles({ name, mimeType: 'audio/wav', buffer });
    await page.getByRole('button', { name: 'Phân tích bản ghi' }).click();
    if (name === 'invalid.wav') await page.getByRole('status').getByText('Không giải mã được tệp này.', { exact: false }).waitFor();
  }
  await page.getByText('Trung vị 84 ms · Khoảng 82 ms đến 87 ms · 5 lần gõ').waitFor();
  await page.getByRole('button', { name: 'Xem lần 2' }).click();
  await page.getByText('Lần 2 · 84 ms', { exact: false }).waitFor();
  await page.getByRole('checkbox', { name: 'Tính lần 2' }).uncheck();
  await page.getByText('Có 4 cặp được chọn. Cần ít nhất 5 cặp để báo trung vị.').waitFor();
  await page.getByRole('checkbox', { name: 'Tính lần 2' }).check();
  await page.getByText('Trung vị 84 ms', { exact: false }).waitFor();
  assert.deepEqual(uploads, []);
});

test('saves separate speaker and Bluetooth results, reloads them and downloads each trial', { timeout: 15_000 }, async (t) => {
  const { origin } = await fixture(t);
  const browser = await chromium.launch();
  t.after(() => browser.close());
  const context = await browser.newContext();
  const page = await context.newPage();
  const comparison = await context.newPage();
  await Promise.all([page.goto(`${origin}/latency`), comparison.goto(`${origin}/latency`)]);

  async function saveMeasurement(output, trials) {
    await page.getByLabel('Bản ghi âm thanh').setInputFiles({ name: `${output}.wav`, mimeType: 'audio/wav', buffer: wav(recording(trials)) });
    await page.getByRole('button', { name: 'Phân tích bản ghi' }).click();
    const picker = page.getByLabel('Đầu ra đã thử');
    await picker.selectOption(output);
    await page.getByRole('button', { name: 'Lưu kết quả', exact: true }).click();
  }

  await saveMeasurement('speaker', delays);
  await comparison.getByRole('row', { name: 'Loa máy 84 ms 82 ms đến 87 ms 5' }).waitFor();
  await saveMeasurement('bluetooth', [206, 212, 214, 213, 218]);
  await page.getByText('Trung vị Bluetooth cao hơn loa máy 129 ms.').waitFor();
  await page.reload();
  await page.getByRole('row', { name: 'Loa Bluetooth 213 ms 206 ms đến 218 ms 5' }).waitFor();

  const downloadEvent = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Tải CSV' }).click();
  const csv = await downloadEvent;
  assert.equal(csv.suggestedFilename(), 'CocoMic-do-tre.csv');
  const text = await readFile(await csv.path(), 'utf-8');
  assert.ok(text.startsWith('\uFEFFĐầu ra,Ngày lưu UTC,'));
  assert.equal(text.split('\r\n').filter((line) => line.startsWith('Loa máy,')).length, 5);
  assert.equal(text.split('\r\n').filter((line) => line.startsWith('Loa Bluetooth,')).length, 5);
});

test('can manually mark an ambiguous tap from the waveform', { timeout: 15_000 }, async (t) => {
  const { origin } = await fixture(t);
  const browser = await chromium.launch();
  t.after(() => browser.close());
  const page = await browser.newPage({ viewport: { width: 360, height: 780 }, isMobile: true, hasTouch: true });
  await page.goto(`${origin}/latency`);
  await page.getByLabel('Bản ghi âm thanh').setInputFiles({
    name: 'echoes.wav', mimeType: 'audio/wav', buffer: wav(recording([84], { extraEcho: true })),
  });
  await page.getByRole('button', { name: 'Phân tích bản ghi' }).click();
  await page.getByText('Có 0 cặp được chọn.', { exact: false }).waitFor();
  await page.getByText('Đánh dấu hai xung bằng tay', { exact: true }).click();
  await page.getByLabel('Độ rộng cửa sổ').selectOption('300');
  await page.getByLabel('Vị trí trong bản ghi').fill('950');
  const chart = page.getByRole('img', { name: 'Biên độ âm thanh theo thời gian' });
  const { width, height } = await chart.boundingBox();
  await chart.tap({ position: { x: width * 50 / 300, y: height / 2 } });
  await chart.tap({ position: { x: width * 134 / 300, y: height / 2 } });
  await page.getByRole('button', { name: 'Thêm cặp mốc' }).click();
  await page.getByText('Có 1 cặp được chọn.', { exact: false }).waitFor();
  assert.match(await page.locator('#manual-status').textContent(), /Đã lưu mốc thủ công cho lần 1/);
});

test('edits an automatic trial, recomputes its median and exports manual provenance', { timeout: 15_000 }, async (t) => {
  const { origin } = await fixture(t);
  const browser = await chromium.launch();
  t.after(() => browser.close());
  const page = await browser.newPage();
  await page.goto(`${origin}/latency`);
  await page.getByLabel('Bản ghi âm thanh').setInputFiles({ name: 'test.wav', mimeType: 'audio/wav', buffer: wav(recording(delays)) });
  await page.getByRole('button', { name: 'Phân tích bản ghi' }).click();
  await page.getByRole('button', { name: 'Xem lần 1' }).click();
  await page.getByRole('button', { name: 'Sửa cặp đang xem' }).click();
  await page.getByLabel('Tiếng phát lại (ms)').fill('1092');
  await page.getByRole('button', { name: 'Lưu mốc sửa lần 1' }).click();
  await page.getByText('Trung vị 85 ms · Khoảng 84 ms đến 92 ms · 5 lần gõ').waitFor();
  await page.getByLabel('Đầu ra đã thử').selectOption('speaker');
  await page.getByRole('button', { name: 'Lưu kết quả', exact: true }).click();
  const downloadEvent = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Tải CSV' }).click();
  const file = await downloadEvent;
  const csv = await readFile(await file.path(), 'utf-8');
  assert.match(csv, /,1,1000\.00,1092\.00,92\.00,85\.00,Thủ công/);
  assert.match(csv, /,2,3000\.00,3084\.00,84\.00,85\.00,Tự động/);
});
