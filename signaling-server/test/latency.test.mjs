import test from 'node:test';
import assert from 'node:assert/strict';
import { measureLatency, summarize } from '../../web-mic/latency-analysis.mjs';
import { delays, recording, sampleRate } from './latency-fixtures.mjs';

test('recovers injected acoustic delays despite quiet noise and close reflections', () => {
  const { pairs, rejected } = measureLatency([recording(delays)], sampleRate);
  assert.equal(rejected, 0);
  assert.deepEqual(pairs.map((pair) => pair.delayMs), delays);
  assert.deepEqual(summarize(pairs.map((pair) => pair.delayMs)), { median: 84, min: 82, max: 87, count: 5 });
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
