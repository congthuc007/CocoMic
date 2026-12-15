globalThis.createVoiceOutput = (volume, volumeValue, mute, play) => {
  let graph;
  let muted = false;

  function updateVolume() {
    volumeValue.value = `${volume.value}%`;
    if (graph) {
      const { context, gain } = graph;
      gain.gain.setTargetAtTime(muted ? 0 : Number(volume.value) / 100, context.currentTime, 0.005);
    }
  }

  function updateMute() {
    mute.textContent = muted ? 'Bỏ tắt tiếng mic' : 'Tắt tiếng mic';
    updateVolume();
  }

  function disconnect() {
    const current = graph;
    graph = null;
    current?.source.disconnect();
    if (current) void current.context.close();
    muted = false;
    mute.disabled = true;
    play.hidden = true;
    updateMute();
  }

  async function resume() {
    const current = graph;
    if (!current) return;
    play.hidden = current.context.state === 'running';
    try { await current.context.resume(); } catch { return; }
    if (graph === current) play.hidden = true;
  }

  function connect({ track, receiver }) {
    disconnect();
    // Let WebRTC use its shortest buffer for the current network conditions.
    if ('jitterBufferTarget' in receiver) receiver.jitterBufferTarget = 0;
    const context = new AudioContext({ latencyHint: 'interactive' });
    const source = context.createMediaStreamSource(new MediaStream([track]));
    const gain = context.createGain();
    gain.gain.value = Number(volume.value) / 100;
    // Smooth loud peaks without adding a separate look-ahead buffer.
    const limiter = context.createWaveShaper();
    limiter.curve = Float32Array.from({ length: 1025 }, (_, index) => {
      const sample = index / 512 - 1;
      const peak = Math.abs(sample);
      return peak <= 0.65 ? sample : Math.sign(sample) * (0.65 + 0.35 * Math.tanh((peak - 0.65) / 0.35));
    });
    source.connect(gain).connect(limiter).connect(context.destination);
    graph = { context, source, gain };
    mute.disabled = false;
    void resume();
  }

  updateVolume();
  volume.addEventListener('input', updateVolume);
  mute.addEventListener('click', () => {
    muted = !muted;
    updateMute();
  });
  play.addEventListener('click', resume);
  return { connect, disconnect };
};
