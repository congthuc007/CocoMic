globalThis.createVoiceOutput = (volume, volumeValue, mute, play, level, capture) => {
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
    capture.pause();
    capture.srcObject = null;
    current?.source?.disconnect();
    if (current) {
      clearInterval(current.measure);
      void current.context.close();
    }
    muted = false;
    mute.disabled = true;
    play.hidden = true;
    level.value = 0;
    updateMute();
  }

  async function resume() {
    const current = graph;
    if (!current) return;
    play.hidden = current.context.state === 'running';
    try {
      await Promise.all([current.context.resume(), capture.srcObject ? capture.play() : undefined]);
    } catch {
      if (graph === current) play.hidden = false;
      return;
    }
    if (graph === current) play.hidden = true;
  }

  function prepare() {
    if (graph) return;
    const context = new AudioContext({ latencyHint: 'interactive' });
    const gain = context.createGain();
    gain.gain.value = muted ? 0 : Number(volume.value) / 100;
    // Smooth loud peaks without adding a separate look-ahead buffer.
    const limiter = context.createWaveShaper();
    limiter.curve = Float32Array.from({ length: 1025 }, (_, index) => {
      const sample = index / 512 - 1;
      const peak = Math.abs(sample);
      return peak <= 0.65 ? sample : Math.sign(sample) * (0.65 + 0.35 * Math.tanh((peak - 0.65) / 0.35));
    });
    const analyser = context.createAnalyser();
    analyser.fftSize = 512;
    analyser.connect(gain).connect(limiter).connect(context.destination);
    graph = { context, analyser, gain };
    // Resume from the pairing button's gesture before the remote track arrives.
    void resume();
  }

  function connect({ track, receiver }) {
    if ('jitterBufferTarget' in receiver) receiver.jitterBufferTarget = 0;
    prepare();
    const current = graph;
    current.source?.disconnect();
    const stream = new MediaStream([track]);
    // Chromium needs a playing media element to deliver some remote tracks to Web Audio.
    capture.srcObject = stream;
    current.source = current.context.createMediaStreamSource(stream);
    current.source.connect(current.analyser);
    clearInterval(current.measure);
    const samples = new Float32Array(current.analyser.fftSize);
    current.measure = setInterval(() => {
      current.analyser.getFloatTimeDomainData(samples);
      let peak = 0;
      for (const sample of samples) peak = Math.max(peak, Math.abs(sample));
      level.value = peak;
    }, 100);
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
  return { prepare, connect, disconnect };
};
