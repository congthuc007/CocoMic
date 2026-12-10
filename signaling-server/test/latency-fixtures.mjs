export const sampleRate = 48_000;
export const delays = [82, 84, 85, 84, 87];

export function recording(sequence, { extraEcho = false } = {}) {
  const length = sampleRate * (sequence.length * 2 + 2);
  const pcm = new Float32Array(length);
  let state = 7;
  for (let i = 0; i < length; i++) {
    state = (Math.imul(state, 1_664_525) + 1_013_904_223) >>> 0;
    pcm[i] = (state / 0xffffffff - 0.5) * 0.001;
  }
  const pulse = (time, amplitude) => {
    const offset = Math.round(time * sampleRate / 1_000);
    for (let step = 0; step < 180; step++) pcm[offset + step] +=
      amplitude * Math.sin(2 * Math.PI * step * 1_600 / sampleRate) * Math.exp(-step / 65);
  };
  sequence.forEach((delay, index) => {
    const time = 1_000 + index * 2_000;
    pulse(time, 0.8 - index * 0.06);
    pulse(time + 10, 0.12);
    if (delay != null) pulse(time + delay, 0.2);
    if (extraEcho) pulse(time + delay + 50, 0.18);
  });
  return pcm;
}

export function wav(pcm) {
  const bytes = Buffer.alloc(44 + pcm.length * 2);
  bytes.write('RIFF', 0); bytes.writeUInt32LE(bytes.length - 8, 4);
  bytes.write('WAVEfmt ', 8); bytes.writeUInt32LE(16, 16);
  bytes.writeUInt16LE(1, 20); bytes.writeUInt16LE(1, 22);
  bytes.writeUInt32LE(sampleRate, 24); bytes.writeUInt32LE(sampleRate * 2, 28);
  bytes.writeUInt16LE(2, 32); bytes.writeUInt16LE(16, 34);
  bytes.write('data', 36); bytes.writeUInt32LE(pcm.length * 2, 40);
  pcm.forEach((sample, index) => bytes.writeInt16LE(Math.round(sample * 32_767), 44 + index * 2));
  return bytes;
}
