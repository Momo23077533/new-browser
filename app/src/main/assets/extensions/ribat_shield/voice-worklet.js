// SPDX-License-Identifier: Apache-2.0
"use strict";

const FRAME = 480, CAPACITY = 32, RESERVE = 8;

class RibatVoice extends AudioWorkletProcessor {
  constructor({processorOptions: {channels, epoch}}) {
    super();
    this.channels = channels;
    this.epoch = epoch;
    this.input = new Float32Array(FRAME * channels);
    this.queue = new Array(CAPACITY);
    this.front = this.count = this.read = this.write = this.pending = this.quiet = 0;
    this.discard = this.unanswered = 0;
    this.active = sampleRate === 48000;
    this.primed = this.started = this.restart = false;
    this.state = "warming";
    this.port.onmessage = ({data}) => {
      if (!this.active || data.epoch !== epoch) return;
      if (data.stop || !this.pending || data.pcm?.length !== this.input.length) return this.fail();
      this.pending--;
      this.unanswered = 0;
      // The single worker returns one block per request in FIFO order.
      if (this.discard) { this.discard--; return; }
      if (this.count === CAPACITY) this.advance();
      this.queue[(this.front + this.count++) % CAPACITY] = data.pcm;
      if (this.count >= RESERVE) this.primed = true;
    };
  }
  advance() {
    this.read = 0;
    this.front = (this.front + 1) % CAPACITY;
    this.count--;
  }
  report(state) {
    if (this.state === state) return;
    this.state = state;
    this.port.postMessage({state});
  }
  discontinuity() {
    this.discard = this.pending;
    this.count = this.read = this.write = 0;
    this.primed = false;
    this.restart = this.started;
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
    const frames = output[0].length;
    if (!input.length) {
      // MSE can disconnect the source for an arbitrary interval during a handoff.
      this.discontinuity();
      this.unanswered = 0;
      this.quiet += frames;
      this.report(this.quiet >= sampleRate ? "unreadable" : "warming");
      return true;
    }
    if (this.pending && (this.unanswered += frames) >= 8 * sampleRate) {
      this.fail();
      return false;
    }
    for (let i = 0; i < frames; i++) {
      const l = input[0][i], r = input.length > 1 ? input[1][i] : l;
      if (!Number.isFinite(l+r)) { this.fail(); break; }
      this.quiet = l || r ? 0 : this.quiet + 1;
      this.input[this.write] = this.channels === 1 ? (l+r)*.5 : l;
      if (this.channels === 2) this.input[FRAME+this.write] = r;
      if (++this.write === FRAME) {
        if (this.pending === CAPACITY || this.discard) {
          // Bound latency and memory. Never fill a hole with dry audio.
          this.discontinuity();
        } else {
          const pcm = this.input.slice();
          this.port.postMessage({epoch:this.epoch, pcm, restart:this.restart}, [pcm.buffer]);
          this.pending++;
          this.started = true;
          this.restart = false;
          this.write = 0;
        }
      }
      if (!this.count) this.primed = false;
      if (!this.primed) continue;
      const block = this.queue[this.front];
      for (let c=0; c<output.length; c++) {
        output[c][i] = block[(c % this.channels)*FRAME + this.read];
      }
      if (++this.read === FRAME) this.advance();
    }
    this.report(this.quiet >= sampleRate ? "unreadable" : this.primed ? "filtered" : "warming");
    return this.active;
  }
}
registerProcessor("ribat-voice", RibatVoice);
