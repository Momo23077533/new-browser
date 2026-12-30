// SPDX-License-Identifier: Apache-2.0
class RibatRms extends AudioWorkletProcessor {
  constructor() {
    super();
    this.frames = 0;
    this.samples = 0;
    this.power = 0;
    this.port.onmessage = () => {
      this.frames = this.samples = this.power = 0;
    };
  }

  process(inputs, outputs) {
    const input = inputs[0];
    const output = outputs[0];
    for (let c = 0; c < output.length; c++) {
      const src = input[c] || input[0];
      if (!src) continue;
      output[c].set(src);
      for (let i = 0; i < src.length; i++) this.power += src[i] * src[i];
      this.samples += src.length;
    }
    this.frames += output[0]?.length || 0;
    if (this.frames >= sampleRate) {
      this.port.postMessage(this.samples ? Math.sqrt(this.power / this.samples) : null);
      this.frames = this.samples = this.power = 0;
    }
    return true;
  }
}
registerProcessor("ribat-rms", RibatRms);
