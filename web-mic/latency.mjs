import { manualPair, measureLatency, minimumTrials, summarize } from './latency-analysis.mjs';
import { makeReport, outputs, parseReport, reportKey, reportsCsv } from './latency-report.mjs';

const byId = (id) => document.getElementById(id);
const form = byId('measure');
const status = byId('status');
const run = byId('run');
const recording = byId('recording');
const canvas = byId('waveform');
const manual = byId('manual');
const directMarker = byId('direct-marker');
const playbackMarker = byId('playback-marker');
const viewStart = byId('view-start');
const viewSize = byId('view-size');
const manualStatus = byId('manual-status');
const formatter = new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 1 });
const ms = (number) => `${formatter.format(number)} ms`;
const seconds = (number) => `${formatter.format(number / 1_000)} s`;

let result;
let selected = new Set();
let zoom;
let editing;
let view;
const reports = {};
try {
  for (const kind of Object.keys(outputs)) {
    const report = parseReport(localStorage.getItem(reportKey(kind)));
    if (report) reports[kind] = report;
  }
} catch { /* Some browsers block local storage. */ }

const output = byId('output');
const save = byId('save-report');
const saveStatus = byId('save-status');
output.addEventListener('change', () => {
  saveStatus.textContent = '';
  updateSave();
});
save.addEventListener('click', () => {
  const kind = output.value;
  if (!Object.hasOwn(outputs, kind)) return;
  const report = makeReport(selectedPairs());
  if (!report) return;
  reports[kind] = report;
  try {
    localStorage.setItem(reportKey(kind), JSON.stringify(report));
    saveStatus.textContent = `Đã lưu kết quả cho ${outputs[kind].toLowerCase()} trên trình duyệt này.`;
  } catch {
    saveStatus.textContent = 'Kết quả đã được giữ trong tab này. Tải CSV để lưu lại.';
  }
  updateSave();
  renderComparison();
});

window.addEventListener('storage', (event) => {
  for (const kind of Object.keys(outputs)) {
    if (event.key !== null && event.key !== reportKey(kind)) continue;
    const report = parseReport(event.newValue);
    if (report) reports[kind] = report;
    else delete reports[kind];
  }
  updateSave();
  renderComparison();
});

byId('export').addEventListener('click', () => {
  const file = new Blob([reportsCsv(reports)], { type: 'text/csv;charset=utf-8' });
  const url = URL.createObjectURL(file);
  const link = document.createElement('a');
  link.href = url;
  link.download = 'CocoMic-do-tre.csv';
  link.hidden = true;
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1_000);
});
renderComparison();

form.addEventListener('submit', async (event) => {
  event.preventDefault();
  const file = recording.files[0];
  if (!file || run.disabled) return;
  byId('results').hidden = true;
  saveStatus.textContent = '';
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
    manual.open = false;
    clearMarkers();
    for (const marker of [directMarker, playbackMarker]) marker.max = String(result.durationMs);
    viewSize.value = '800';
    setViewStart(0);
    output.value = '';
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

byId('edit-current').addEventListener('click', () => {
  const pair = result?.pairs[zoom];
  if (!pair) return;
  editing = zoom;
  directMarker.value = String(pair.directMs);
  playbackMarker.value = String(pair.playbackMs);
  const width = [300, 800, 1_700].find((size) => size >= pair.delayMs + 100) ?? 1_700;
  viewSize.value = String(width);
  setViewStart(pair.directMs - 40);
  manual.open = true;
  byId('add-pair').textContent = `Lưu mốc sửa lần ${editing + 1}`;
  byId('cancel-edit').hidden = false;
  manualStatus.textContent = `Đang sửa lần ${editing + 1}.`;
  draw();
});

manual.addEventListener('toggle', () => { if (result) draw(); });
viewStart.addEventListener('input', draw);
viewSize.addEventListener('change', () => {
  setViewStart(viewStart.valueAsNumber);
  draw();
});
for (const field of [directMarker, playbackMarker]) field.addEventListener('input', draw);

canvas.addEventListener('click', (event) => {
  if (!manual.open || !view) return;
  const bounds = canvas.getBoundingClientRect();
  if (!bounds.width) return;
  const fraction = Math.max(0, Math.min(1, (event.clientX - bounds.left) / bounds.width));
  const time = Math.min(result.durationMs, Math.round(view.start + (view.end - view.start) * fraction));
  if (!directMarker.value || playbackMarker.value) {
    directMarker.value = String(time);
    playbackMarker.value = '';
    manualStatus.textContent = 'Đã chọn tiếng gõ. Chạm thêm lần nữa để chọn tiếng phát lại.';
  } else {
    playbackMarker.value = String(time);
    manualStatus.textContent = 'Đã chọn hai mốc. Kiểm tra rồi lưu cặp mốc.';
  }
  draw();
});

byId('reset-markers').addEventListener('click', () => {
  directMarker.value = '';
  playbackMarker.value = '';
  manualStatus.textContent = '';
  draw();
});
byId('cancel-edit').addEventListener('click', () => {
  clearMarkers();
  manual.open = false;
  draw();
});
byId('add-pair').addEventListener('click', () => {
  try {
    const pair = manualPair(directMarker.valueAsNumber, playbackMarker.valueAsNumber,
      result.durationMs, result.pairs, editing);
    const index = editing ?? result.pairs.length;
    result.pairs[index] = pair;
    selected.add(index);
    zoom = index;
    clearMarkers();
    manualStatus.textContent = `Đã lưu mốc thủ công cho lần ${index + 1} · ${ms(pair.delayMs)}.`;
    renderRows();
    updateSummary();
    draw();
  } catch (error) {
    manualStatus.textContent = error.message;
  }
});

function clearMarkers() {
  editing = undefined;
  directMarker.value = '';
  playbackMarker.value = '';
  byId('add-pair').textContent = 'Thêm cặp mốc';
  byId('cancel-edit').hidden = true;
  manualStatus.textContent = '';
}

function setViewStart(start) {
  viewStart.max = String(Math.max(0, Math.floor(result.durationMs - Number(viewSize.value))));
  viewStart.value = String(Math.max(0, Math.min(start, Number(viewStart.max))));
}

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
      if (manual.open) {
        manual.open = false;
        clearMarkers();
      }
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
  const summary = summarize(selectedPairs().map((pair) => pair.delayMs));
  const count = summary?.count ?? 0;
  byId('summary').textContent = count < minimumTrials
    ? `Có ${count} cặp được chọn. Cần ít nhất ${minimumTrials} cặp để báo trung vị.`
    : `Trung vị ${ms(summary.median)} · Khoảng ${ms(summary.min)} đến ${ms(summary.max)} · ${count} lần gõ`;
  updateSave();
}

function selectedPairs() {
  return [...selected].map((index) => result.pairs[index]).sort((a, b) => a.directMs - b.directMs);
}

function updateSave() {
  const kind = output.value;
  save.disabled = !Object.hasOwn(outputs, kind) || selected.size < minimumTrials;
  save.textContent = reports[kind] ? 'Thay kết quả đã lưu' : 'Lưu kết quả';
}

function renderComparison() {
  byId('comparison').hidden = Object.keys(reports).length === 0;
  const rows = byId('comparison-rows');
  rows.replaceChildren();
  for (const [kind, label] of Object.entries(outputs)) {
    const result = reports[kind]?.summary;
    const row = rows.insertRow();
    row.insertCell().textContent = label;
    row.insertCell().textContent = result ? ms(result.median) : 'Chưa lưu';
    row.insertCell().textContent = result ? `${ms(result.min)} đến ${ms(result.max)}` : '—';
    row.insertCell().textContent = result ? String(result.count) : '—';
  }
  const speaker = reports.speaker?.summary;
  const bluetooth = reports.bluetooth?.summary;
  const difference = speaker && bluetooth ? bluetooth.median - speaker.median : null;
  byId('comparison-summary').textContent = difference === null ? 'Lưu một lần đo cho mỗi đầu ra để so sánh.'
    : difference === 0 ? 'Hai đầu ra có cùng trung vị.'
    : `Trung vị Bluetooth ${difference > 0 ? 'cao' : 'thấp'} hơn loa máy ${ms(Math.abs(difference))}.`;
}

function draw() {
  if (!result) return;
  const context = canvas.getContext('2d');
  if (!context) return;
  const chosen = result.pairs[zoom];
  const marking = manual.open;
  const start = marking ? viewStart.valueAsNumber : chosen ? Math.max(0, chosen.directMs - 40) : 0;
  const end = marking ? Math.min(result.durationMs, start + Number(viewSize.value))
    : chosen ? Math.min(result.durationMs, chosen.playbackMs + 65) : result.durationMs;
  view = { start, end };
  canvas.classList.toggle('is-marking', marking);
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
  const markers = (direct, playback, alpha) => {
    context.globalAlpha = alpha;
    context.fillStyle = '#bcff00';
    if (Number.isFinite(direct)) context.fillRect(xAt(direct), 6, 3, canvas.height - 12);
    context.fillStyle = '#7edafa';
    if (Number.isFinite(playback)) context.fillRect(xAt(playback), 6, 3, canvas.height - 12);
  };
  result.pairs.forEach((pair, index) => {
    if ((!marking && chosen && index !== zoom) || (marking && index === editing)) return;
    markers(pair.directMs, pair.playbackMs, marking ? 0.25 : selected.has(index) ? 1 : 0.3);
  });
  if (marking) markers(directMarker.valueAsNumber, playbackMarker.valueAsNumber, 1);
  context.globalAlpha = 1;
  byId('overview').hidden = !chosen || marking;
  byId('edit-current').hidden = !chosen || marking;
  const title = marking ? `Đang xem ${seconds(start)} đến ${seconds(end)}`
    : chosen ? `Lần ${zoom + 1} · ${ms(chosen.delayMs)}${chosen.source === 'manual' ? ' · Thủ công' : ''}`
    : `Toàn bản ghi · ${seconds(result.durationMs)}`;
  byId('chart-label').textContent = `${title} · Xanh chanh là tiếng gõ, xanh lam là tiếng phát lại.`;
}
