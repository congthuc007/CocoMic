export const minimumTrials = 5;

export function manualPair(directMs, playbackMs, durationMs, pairs, editing) {
  if (!Number.isFinite(directMs) || !Number.isFinite(playbackMs)) {
    throw new RangeError('Chọn đủ mốc tiếng gõ và tiếng phát lại.');
  }
  const delayMs = playbackMs - directMs;
  if (directMs < 0 || playbackMs > durationMs || delayMs < 5 || delayMs > 1_500) {
    throw new RangeError('Hai mốc phải nằm trong bản ghi, theo đúng thứ tự và cách nhau 5–1.500 ms.');
  }
  if (pairs.some((pair, index) => index !== editing && pair.directMs <= playbackMs && directMs <= pair.playbackMs)) {
    throw new RangeError('Hai mốc chồng lên một cặp đã có. Hãy xem và sửa cặp đó.');
  }
  return { directMs, playbackMs, delayMs, source: 'manual' };
}

export function summarize(delays) {
  if (!delays.length) return null;
  const ordered = [...delays].sort((a, b) => a - b);
  const middle = Math.floor(ordered.length / 2);
  const median = ordered.length % 2 ? ordered[middle] : (ordered[middle - 1] + ordered[middle]) / 2;
  return { median, min: ordered[0], max: ordered.at(-1), count: ordered.length };
}

export function measureLatency(channels, sampleRate, { minMs = 20, maxMs = 650 } = {}) {
  if (!Number.isInteger(minMs) || !Number.isInteger(maxMs) || minMs < 5 || maxMs > 1_500 || maxMs - minMs < 10) {
    throw new RangeError('Khoảng tìm độ trễ phải rộng ít nhất 10 ms và nằm trong 5–1.500 ms.');
  }
  const frames = channels[0]?.length ?? 0;
  if (!Number.isFinite(sampleRate) || sampleRate < 8_000 || sampleRate > 192_000 ||
    channels.length < 1 || channels.length > 2 || channels.some((channel) => channel.length !== frames) || frames === 0) {
    throw new RangeError('Bản ghi phải có một hoặc hai kênh âm thanh hợp lệ.');
  }
  if (frames / sampleRate > 90) throw new RangeError('Chọn bản ghi dài tối đa 90 giây.');

  const binSize = Math.max(1, Math.round(sampleRate / 1_000));
  const binMs = 1_000 * binSize / sampleRate;
  const envelope = new Float32Array(Math.ceil(frames / binSize));
  const highPass = Math.exp(-2 * Math.PI * 180 / sampleRate);
  for (const channel of channels) {
    let low = 0;
    for (let bin = 0; bin < envelope.length; bin++) {
      const begin = bin * binSize;
      const end = Math.min(begin + binSize, frames);
      let energy = 0;
      for (let i = begin; i < end; i++) {
        const sample = channel[i];
        low = highPass * low + (1 - highPass) * sample;
        energy += (sample - low) ** 2;
      }
      envelope[bin] = Math.max(envelope[bin], Math.sqrt(energy / (end - begin)));
    }
  }

  const levels = envelope.slice().sort();
  const loudest = levels.at(-1);
  const noise = levels[Math.floor(levels.length * 0.75)];
  const threshold = Math.max(0.0005, noise * 5, loudest * 0.018);
  const anchors = Math.max(threshold * 2, loudest * 0.12);
  const pulses = findPulses(envelope, threshold, binMs);
  const pairs = [];
  let rejected = 0;
  let nextStart = 0;
  for (let index = 0; index < pulses.length; index++) {
    const direct = pulses[index];
    if (direct.at < nextStart || direct.level < anchors) continue;
    nextStart = direct.at + maxMs + 120;
    if (direct.at + maxMs > frames / sampleRate * 1_000) { rejected++; continue; }

    let playback;
    let alternative = 0;
    for (let echo = index + 1; echo < pulses.length; echo++) {
      const candidate = pulses[echo];
      const delay = candidate.at - direct.at;
      if (delay > maxMs) break;
      if (delay < minMs || candidate.level < direct.level * 0.045) continue;
      if (!playback || candidate.level > playback.level) {
        alternative = playback?.level ?? 0;
        playback = candidate;
      } else alternative = Math.max(alternative, candidate.level);
    }
    if (!playback || alternative > playback.level * 0.68) { rejected++; continue; }
    pairs.push({ directMs: direct.at, playbackMs: playback.at, delayMs: playback.at - direct.at });
  }
  return { pairs, rejected, envelope, binMs, durationMs: frames / sampleRate * 1_000 };
}

function findPulses(envelope, threshold, binMs) {
  const pulses = [];
  const quietBins = Math.ceil(6 / binMs);
  for (let start = 0; start < envelope.length; start++) {
    if (envelope[start] < threshold) continue;
    let peak = start;
    let end = start + 1;
    let quiet = 0;
    for (; end < envelope.length && quiet < quietBins; end++) {
      if (envelope[end] >= threshold) quiet = 0;
      else quiet++;
      if (envelope[end] > envelope[peak]) peak = end;
    }
    // A long region above the noise floor is usually music or feedback, not a test tap.
    if ((end - quiet - start) * binMs <= 55) {
      const onset = Math.max(threshold, envelope[peak] * 0.18);
      let bin = peak;
      while (bin > start && envelope[bin - 1] >= onset) bin--;
      pulses.push({ at: bin * binMs, level: envelope[peak] });
    }
    start = end - 1;
  }
  return pulses;
}
