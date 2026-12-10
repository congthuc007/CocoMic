import { measureLatency, minimumTrials, summarize } from './latency-analysis.mjs';

const byId = (id) => document.getElementById(id);
const form = byId('measure');
const status = byId('status');
const run = byId('run');
const recording = byId('recording');
const canvas = byId('waveform');
const formatter = new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 1 });
const ms = (number) => `${formatter.format(number)} ms`;
const seconds = (number) => `${formatter.format(number / 1_000)} s`;

let result;
let selected = new Set();
let zoom;

form.addEventListener('submit', async (event) => {
  event.preventDefault();
  const file = recording.files[0];
  if (!file || run.disabled) return;
  byId('results').hidden = true;
  if (!window.OfflineAudioContext) {
    status.textContent = 'Trình duyệt này chưa giải mã được bản ghi. Hãy thử mở trang bằng Chrome hoặc Safari.';
    return;
  }
  if (file.size > 24 * 1024 * 1024) {
    status.textContent = 'Tệp vượt quá 24 MiB. Chọn một đoạn ghi ngắn hơn.';
    return;
  }
  run.disabled = true;
  recording.disabled = true;
  const range = { minMs: byId('min').valueAsNumber, maxMs: byId('max').valueAsNumber };
  status.textContent = 'Đang phân tích bản ghi…';
  let decoded;
  try {
    decoded = await new OfflineAudioContext(1, 1, 48_000).decodeAudioData(await file.arrayBuffer());
  } catch {
    status.textContent = 'Không giải mã được tệp này. Hãy thử xuất bản ghi sang WAV.';
  }
  try {
    if (!decoded) return;
    const channels = Array.from({ length: Math.min(2, decoded.numberOfChannels) }, (_, i) => decoded.getChannelData(i));
    result = measureLatency(channels, decoded.sampleRate, range);
    selected = new Set(result.pairs.keys());
    zoom = undefined;
    renderRows();
    byId('results').hidden = false;
    status.textContent = result.rejected ? `Đã bỏ qua ${result.rejected} lần gõ thiếu xung thứ hai hoặc có nhiều xung tương đương.` : '';
    updateSummary();
    draw();
  } catch (error) {
    status.textContent = error instanceof RangeError ? error.message : 'Không phân tích được bản ghi.';
  } finally {
    run.disabled = false;
    recording.disabled = false;
  }
});

recording.addEventListener('change', () => {
  byId('results').hidden = true;
  status.textContent = '';
});

byId('overview').addEventListener('click', () => {
  zoom = undefined;
  draw();
  canvas.scrollIntoView({ block: 'nearest' });
});

function renderRows() {
  const table = byId('trials');
  table.replaceChildren();
  result.pairs.forEach((pair, index) => {
    const row = table.insertRow();
    const inspect = document.createElement('button');
    inspect.type = 'button';
    inspect.textContent = String(index + 1);
    inspect.setAttribute('aria-label', `Xem lần ${index + 1}`);
    inspect.addEventListener('click', () => {
      zoom = index;
      draw();
      canvas.scrollIntoView({ block: 'nearest' });
    });
    row.insertCell().append(inspect);
    for (const value of [seconds(pair.directMs), seconds(pair.playbackMs), ms(pair.delayMs)]) row.insertCell().textContent = value;

    const include = document.createElement('input');
    include.type = 'checkbox';
    include.checked = true;
    include.setAttribute('aria-label', `Tính lần ${index + 1}`);
    include.addEventListener('change', () => {
      if (include.checked) selected.add(index);
      else selected.delete(index);
      updateSummary();
      draw();
    });
    row.insertCell().append(include);
  });
}

function updateSummary() {
  const summary = summarize([...selected].map((index) => result.pairs[index].delayMs));
  const count = summary?.count ?? 0;
  byId('summary').textContent = count < minimumTrials
    ? `Có ${count} cặp được chọn. Cần ít nhất ${minimumTrials} cặp để báo trung vị.`
    : `Trung vị ${ms(summary.median)} · Khoảng ${ms(summary.min)} đến ${ms(summary.max)} · ${count} lần gõ`;
}

function draw() {
  const context = canvas.getContext('2d');
  if (!context) return;
  const chosen = result.pairs[zoom];
  const start = chosen ? Math.max(0, chosen.directMs - 40) : 0;
  const end = chosen ? Math.min(result.durationMs, chosen.playbackMs + 65) : result.durationMs;
  const width = canvas.width;
  const mid = canvas.height / 2;
  const xAt = (time) => (time - start) * width / (end - start);
  const first = Math.floor(start / result.binMs);
  const stop = Math.min(result.envelope.length, Math.ceil(end / result.binMs));
  let highest = 0;
  for (let index = first; index < stop; index++) highest = Math.max(highest, result.envelope[index]);

  context.clearRect(0, 0, width, canvas.height);
  context.fillStyle = '#ad87a8';
  context.fillRect(0, mid, width, 1);
  if (highest) {
    for (let x = 0; x < width; x++) {
      const left = Math.floor(first + x * (stop - first) / width);
      const right = Math.ceil(first + (x + 1) * (stop - first) / width);
      let peak = 0;
      for (let index = left; index < right; index++) peak = Math.max(peak, result.envelope[index]);
      const height = peak / highest * (mid - 10);
      context.fillRect(x, mid - height, 1, 2 * height);
    }
  }
  result.pairs.forEach((pair, index) => {
    if (chosen && index !== zoom) return;
    context.globalAlpha = selected.has(index) ? 1 : 0.3;
    context.fillStyle = '#bcff00';
    context.fillRect(xAt(pair.directMs), 6, 3, canvas.height - 12);
    context.fillStyle = '#7edafa';
    context.fillRect(xAt(pair.playbackMs), 6, 3, canvas.height - 12);
  });
  context.globalAlpha = 1;
  byId('overview').hidden = !chosen;
  byId('chart-label').textContent = chosen
    ? `Lần ${zoom + 1} · ${ms(chosen.delayMs)} · Xanh chanh là tiếng gõ, xanh lam là tiếng phát lại.`
    : `Toàn bản ghi · ${seconds(result.durationMs)} · Xanh chanh là tiếng gõ, xanh lam là tiếng phát lại.`;
}
