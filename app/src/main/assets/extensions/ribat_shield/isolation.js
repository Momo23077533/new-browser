// SPDX-License-Identifier: Apache-2.0
"use strict";

// Both networks use 480-sample, 48 kHz mono frames. Never run inference on the rendering thread.
async function ribatNetworks(filterBytes, postBytes) {
  const [df, rn] = await Promise.all([filterBytes, postBytes].map(bytes => WebAssembly.compile(bytes)));
  let api;
  const imports = {
    __wbg___wbindgen_throw_6b64449b9b9ed33c() { throw Error("Filter failure"); },
    __wbg_getRandomValues_cc7f052a444bb2ce(ptr, size) {
      crypto.getRandomValues(new Uint8Array(api.memory.buffer, ptr, size));
    },
    __wbg_new_from_slice_b6858b485924da4e(ptr, length) {
      return new Float32Array(api.memory.buffer, ptr, length).slice();
    },
    __wbindgen_init_externref_table() {
      const refs = api.__wbindgen_externrefs, i = refs.grow(4);
      [undefined, null, true, false].forEach((v, k) => refs.set(i + k, v));
    }
  };
  api = (await WebAssembly.instantiate(df, {"./df_bg.js": imports})).exports;
  api.__wbindgen_start();
  function channel() {
    const handle = api.df_create_default(100);
    if (!handle || api.df_get_frame_length(handle) !== 480) throw Error("Frame mismatch");
    const post = new WebAssembly.Instance(rn, {wasi_snapshot_preview1: {
      random_get(ptr, size) {
        crypto.getRandomValues(new Uint8Array(post.memory.buffer, ptr, size));
        return 0;
      }
    }}).exports;
    post._initialize();
    const addr = post.init();
    return {
      free() { api.df_free(handle); },
      resetGate() { post.init(); },
      run(input) {
        const ptr = api.__wbindgen_malloc_command_export(1920, 4);
        new Float32Array(api.memory.buffer, ptr, 480).set(input);
        const filtered = api.df_process_frame(handle, ptr, 480);
        const pcm = new Float32Array(post.memory.buffer, addr, 480);
        for (let j = 0; j < 480; j++) pcm[j] = 32768 * filtered[j];
        const score = post.process();
        const output = new Float32Array(post.memory.buffer, addr, 480).slice();
        for (let j = 0; j < 480; j++) output[j] /= 32768;
        return {output, score};
      }
    };
  }
  return channel;
}

// Sustained pitched instruments sometimes score as voice. Reject near-identical
// periodic waveforms using normalized autocorrelation at 12 kHz in the worker.
function tonalDetector() {
  const window = new Float32Array(270);
  let hold = 0;
  return (input, channels) => {
    window.copyWithin(0, 120);
    let power = 0;
    for (let i=0; i<120; i++) {
      const value = channels === 1 ? input[i*4] : (input[i*4]+input[i*4+480])*.5;
      window[150+i] = value;
      power += value * value;
    }
    if (power > 1e-8) for (let lag=22; lag<=150; lag++) {
      let dot=0, energy=0;
      for (let i=150; i<270; i++) {
        const prev = window[i-lag];
        dot += window[i]*prev;
        energy += prev*prev;
      }
      if (dot > 0 && dot*dot > .997 * power * energy) {
        hold = 7;
        break;
      }
    }
    hold = Math.max(0, hold-1);
    return hold > 0;
  };
}

// Three future decisions protect consonant onsets. No input sample is copied to output.
function ribatPipeline(make, channels) {
  if (![1, 2].includes(channels)) throw Error("Channels");
  const models = Array.from({length: channels}, make);
  let tonal = tonalDetector();
  const delay = [], history = [0, 0, 0, 0];
  let dry = 0, wet = 0;
  let speechHold = 0, gain = 0, hang = 0, frames = 0;
  return {
    free() { for (const model of models) model.free(); },
    // Only within one stream. Keep the expensive separator warm, reset RNNoise,
    // discard the lookahead and suppress output during the initial filter delay.
    reprime() {
      for (const model of models) model.resetGate();
      tonal = tonalDetector();
      delay.length = 0;
      history.fill(0);
      dry = wet = speechHold = gain = hang = frames = 0;
    },
    run(input) {
      if (input.length !== 480 * channels || !input.every(Number.isFinite)) throw Error("Input");
      const audio = new Float32Array(input.length);
      let vad = 0;
      for (let i = 0; i < channels; i++) {
        const {output, score} = models[i].run(input.subarray(i * 480, i * 480 + 480));
        if (!Number.isFinite(score) || !output.every(Number.isFinite)) throw Error("Inference");
        vad = Math.max(vad, score);
        audio.set(output, i * 480);
      }
      // Compare aligned running energies. Vocal-like residual peaks in an otherwise
      // strongly suppressed instrumental passage should not reopen the gate.
      let before = 0, after = 0;
      for (let i = 0; i < audio.length; i++) {
        before += input[i] ** 2;
        after += audio[i] ** 2;
      }
      history.push(before);
      dry = .88 * dry + history.shift();
      wet = .88 * wet + after;
      const pitched = tonal(input, channels);
      delay.push({audio, vad: wet > (speechHold ? .09 : .32) * dry ? vad : 0});
      if (delay.length < 4) return new Float32Array(input.length);
      const votes = delay.filter(f => f.vad > (speechHold ? .68 : .97)).length;
      const detected = votes >= 3;
      if (detected && !pitched && wet > .32 * dry && vad > .97) speechHold = 45;
      else if (speechHold) speechHold--;
      hang = pitched ? 0 : detected ? 9 : Math.max(0, hang - 1);
      const frame = delay.shift().audio;
      const target = ++frames >= 4 && hang > 0 ? 1 : 0;
      for (let i = 0; i < 480; i++) {
        gain = Math.max(0, Math.min(1, gain + (target ? 1/320 : -1/240)));
        for (let c = 0; c < channels; c++) {
          const j = c * 480 + i;
          frame[j] = Math.max(-1, Math.min(1, frame[j] * gain));
        }
      }
      return frame;
    }
  };
}
