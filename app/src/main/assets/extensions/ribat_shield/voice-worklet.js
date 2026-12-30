// SPDX-License-Identifier: Apache-2.0
"use strict";

class RibatVoice extends AudioWorkletProcessor {
  constructor({processorOptions: {channels, epoch}}) {
    super();
    this.channels = channels;
    this.epoch = epoch;
    this.input = new Float32Array(480 * channels);
    this.message = {epoch, pcm: this.input};
    this.queue = new Array(16);
    this.front = this.count = this.read = this.write = this.pending = this.quiet = 0;
    this.active = sampleRate === 48000;
    this.primed = false;
    this.port.onmessage = ({data}) => {
      if (!this.active || data.epoch !== epoch) return;
      if (data.stop || !this.pending || data.pcm?.length !== this.input.length || this.count === 16)
        return this.fail();
      this.pending--;
      this.queue[(this.front + this.count++) & 15] = data.pcm;
      if (this.count >= 5) this.primed = true;
    };
  }
  fail() {
    this.active = false;
    this.count = 0;
    this.port.postMessage({fault: true});
  }
  process(inputs, outputs) {
    const output = outputs[0], input = inputs[0];
    for (let c = 0; c < output.length; c++) output[c].fill(0);
    if (!this.active) return false;
    if (!input.length) {
      if ((this.quiet += output[0].length) > 48000) this.fail();
      return true;
    }
    for (let i = 0; i < output[0].length; i++) {
      const l = input[0][i], r = input.length > 1 ? input[1][i] : l;
      if (!Number.isFinite(l+r)) { this.fail(); break; }
      this.quiet = l || r ? 0 : this.quiet + 1;
      if (this.quiet === 48000) this.port.postMessage({silent:true});
      if (!this.quiet && this.wasQuiet) this.port.postMessage({audible:true});
      this.wasQuiet = this.quiet >= 48000;
      this.input[this.write] = this.channels === 1 ? (l+r)*.5 : l;
      if (this.channels === 2) this.input[480+this.write] = r;
      if (++this.write === 480) {
        if (++this.pending > 12) { this.fail(); break; }
        this.port.postMessage(this.message);
        this.write = 0;
      }
      if (!this.primed) continue;
      if (!this.count) { this.fail(); break; }
      const block = this.queue[this.front];
      for (let c=0; c<output.length; c++) {
        output[c][i] = block[(c % this.channels)*480 + this.read];
      }
      if (++this.read === 480) {
        this.read = 0;
        this.front = (this.front+1)&15;
        this.count--;
      }
    }
    return this.active;
  }
}
registerProcessor("ribat-voice", RibatVoice);
