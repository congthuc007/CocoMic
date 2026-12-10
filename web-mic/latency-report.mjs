import { minimumTrials, summarize } from './latency-analysis.mjs';

export const outputs = Object.freeze({ speaker: 'Loa máy', bluetooth: 'Loa Bluetooth' });
export const reportKey = (output) => `cocomic.acoustic-latency.v1.${output}`;

export function makeReport(pairs, savedAt = new Date().toISOString()) {
  if (!Array.isArray(pairs) || pairs.length < minimumTrials || typeof savedAt !== 'string' || !Number.isFinite(Date.parse(savedAt))) return null;
  if (!pairs.every((pair) => pair && Number.isFinite(pair.directMs) && Number.isFinite(pair.playbackMs) &&
    pair.directMs >= 0 && pair.playbackMs <= 90_000 && pair.playbackMs - pair.directMs >= 5 && pair.playbackMs - pair.directMs <= 1_500)) return null;
  return {
    savedAt,
    pairs: pairs.map(({ directMs, playbackMs, source }) => ({ directMs, playbackMs, source: source === 'manual' ? 'manual' : 'auto' })),
    summary: summarize(pairs.map(({ directMs, playbackMs }) => playbackMs - directMs)),
  };
}

export function parseReport(raw) {
  let value;
  try { value = JSON.parse(raw); } catch { return null; }
  return typeof value?.savedAt === 'string' ? makeReport(value.pairs, value.savedAt) : null;
}

export function reportsCsv(reports) {
  const rows = ['Đầu ra,Ngày lưu UTC,Lần,Tiếng gõ (ms),Tiếng phát lại (ms),Độ trễ (ms),Trung vị (ms),Cách chọn mốc'];
  for (const [output, label] of Object.entries(outputs)) {
    const report = reports[output];
    if (!report) continue;
    report.pairs.forEach((pair, index) => rows.push([
      label, new Date(report.savedAt).toISOString(), index + 1,
      pair.directMs.toFixed(2), pair.playbackMs.toFixed(2), (pair.playbackMs - pair.directMs).toFixed(2),
      report.summary.median.toFixed(2), pair.source === 'manual' ? 'Thủ công' : 'Tự động',
    ].join(',')));
  }
  return `\uFEFF${rows.join('\r\n')}\r\n`;
}
