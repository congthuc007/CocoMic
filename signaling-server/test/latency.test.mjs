import test from 'node:test';
import assert from 'node:assert/strict';
import { manualPair, measureLatency, summarize } from '../../web-mic/latency-analysis.mjs';
import { makeReport, parseReport, reportsCsv } from '../../web-mic/latency-report.mjs';
import { delays, recording, sampleRate } from './latency-fixtures.mjs';

test('recovers injected acoustic delays despite quiet noise and close reflections', () => {
  const { pairs, rejected } = measureLatency([recording(delays)], sampleRate);
  assert.equal(rejected, 0);
  assert.deepEqual(pairs.map((pair) => pair.delayMs), delays);
  assert.deepEqual(summarize(pairs.map((pair) => pair.delayMs)), { median: 84, min: 82, max: 87, count: 5 });
});

test('reloads only valid full reports and recomputes a saved median from the trials', () => {
  const { pairs } = measureLatency([recording(delays)], sampleRate);
  const report = makeReport(pairs, '2026-12-11T00:00:00Z');
  const restored = parseReport(JSON.stringify({ ...report, summary: { median: 12 } }));
  assert.equal(restored.summary.median, 84);
  assert.equal(parseReport('{bad'), null);
  assert.equal(parseReport(JSON.stringify({ ...report, pairs: pairs.slice(0, 4) })), null);
  assert.equal(parseReport(JSON.stringify({ ...report, savedAt: 'invalid time' })), null);
  assert.match(reportsCsv({ speaker: restored }), /Loa máy,2026-12-11T00:00:00.000Z,1,1000.00,1082.00,82.00,84.00/);
});

test('rejects unmatched taps and competing playback pulses', () => {
  const missing = measureLatency([recording([null, null])], sampleRate);
  assert.equal(missing.pairs.length, 0);
  assert.equal(missing.rejected, 2);
  const ambiguous = measureLatency([recording([84, 84], { extraEcho: true })], sampleRate);
  assert.equal(ambiguous.pairs.length, 0);
  assert.equal(ambiguous.rejected, 2);
});

test('supports stereo without cancelling out audio in opposite phases', () => {
  const mono = recording([220]);
  const phaseSwapped = mono.map((value) => -value);
  const { pairs } = measureLatency([mono, phaseSwapped], sampleRate, { minMs: 100, maxMs: 300 });
  assert.equal(pairs[0]?.delayMs, 220);
});

test('rejects invalid windows and does not invent a result from silence', () => {
  const pcm = new Float32Array(sampleRate);
  assert.throws(() => measureLatency([pcm], sampleRate, { maxMs: 25, minMs: 20 }), RangeError);
  assert.equal(summarize(measureLatency([pcm], sampleRate).pairs.map((pair) => pair.delayMs)), null);
});

test('manual timing validates markers, prevents counting one tap twice and permits edits', () => {
  const pair = manualPair(1_000, 1_084, 4_000, []);
  assert.deepEqual(pair, { directMs: 1_000, playbackMs: 1_084, delayMs: 84, source: 'manual' });
  assert.throws(() => manualPair(1_012, 1_086, 4_000, [pair]), /chồng lên/);
  assert.throws(() => manualPair(1_000, 960, 4_000, []), /thứ tự/);
  assert.throws(() => manualPair(3_970, 4_001, 4_000, []), /trong bản ghi/);
  assert.throws(() => manualPair(1_000, Number.NaN, 4_000, []), /Chọn đủ/);
  assert.equal(manualPair(1_000, 1_091, 4_000, [pair], 0).delayMs, 91);
});
