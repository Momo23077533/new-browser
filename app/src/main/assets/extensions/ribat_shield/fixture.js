// SPDX-License-Identifier: Apache-2.0
"use strict";

// Locally generated, low-level 440 Hz test signal.
const rate = 48000;
const size = rate * 4 * 2;
const pcm = new DataView(new ArrayBuffer(44 + size));
function label(offset, name) {
  for (let i = 0; i < name.length; i++) pcm.setUint8(offset + i, name.charCodeAt(i));
}
label(0, "RIFF");
pcm.setUint32(4, size + 36, true);
label(8, "WAVEfmt ");
pcm.setUint32(16, 16, true);
pcm.setUint16(20, 1, true);
pcm.setUint16(22, 1, true);
pcm.setUint32(24, rate, true);
pcm.setUint32(28, rate * 2, true);
pcm.setUint16(32, 2, true);
pcm.setUint16(34, 16, true);
label(36, "data");
pcm.setUint32(40, size, true);
for (let i = 0; i < size / 2; i++) {
  pcm.setInt16(44 + i * 2, 1600 * Math.sin(2 * Math.PI * 440 * i / rate), true);
}
const audioTarget = document.querySelector("audio");
audioTarget.src = URL.createObjectURL(new Blob([pcm], {type: "audio/wav"}));
const surface = document.createElement("canvas");
surface.width = 256;
surface.height = 144;
const context = surface.getContext("2d");
function paint(x) {
  context.fillStyle = "#237";
  context.fillRect(0, 0, 256, 144);
  context.fillStyle = "#9fc";
  context.fillRect(x % 208, 0, 48, 144);
}
paint(40);
const target = surface.toDataURL();
const statusLine = document.querySelector("output");
document.querySelector("img").src = target;
document.getElementById("pattern").style.backgroundImage = "url(" + target + ")";
let player = document.querySelector("video");
player.poster = target;
let recording = false;
const format = 'video/webm; codecs="vp8,opus"';

let latest;
async function attach(player, clip, mse) {
  URL.revokeObjectURL(player.src);
  if (mse) {
    const bytes = await clip.arrayBuffer();
    const media = new MediaSource();
    media.addEventListener("sourceopen", () => {
      try {
        const buffer = media.addSourceBuffer(format);
        buffer.onupdateend = () => media.endOfStream();
        buffer.onerror = () => { statusLine.textContent = "MSE buffer rejected"; };
        buffer.appendBuffer(bytes);
      } catch (error) { statusLine.textContent = "MSE " + error.name; }
    }, {once: true});
    player.src = URL.createObjectURL(media);
  } else {
    player.src = URL.createObjectURL(clip);
  }
  player.dataset.ribatType = mse ? "MSE fixture" : "Blob fixture";
  statusLine.textContent = player.dataset.ribatType + " · press play if paused";
  player.play().catch(() => {});
}

async function record(mse) {
  if (recording) return;
  recording = true;
  let timer, source, stream;
  try {
    statusLine.textContent = "Recording a four-second local test…";
    source = new AudioContext();
    await source.resume();
    const wave = source.createOscillator();
    const volume = source.createGain();
    volume.gain.value = 0.05;
    const destination = source.createMediaStreamDestination();
    wave.connect(volume).connect(destination);
    wave.start();
    stream = surface.captureStream(24);
    stream.addTrack(destination.stream.getAudioTracks()[0]);
    const recorder = new MediaRecorder(stream, {mimeType: format});
    const chunks = [];
    const data = new Promise((resolve, reject) => {
      recorder.ondataavailable = event => chunks.push(event.data);
      recorder.onstop = () => resolve(new Blob(chunks, {type: format}));
      recorder.onerror = () => reject(new Error("Recording failed"));
    });
    recorder.start();
    timer = setInterval(() => paint(Math.floor(performance.now() / 8)), 42);
    setTimeout(() => { if (recorder.state !== "inactive") recorder.stop(); }, 4000);
    const clip = await data;
    latest = {clip, mse};
    await attach(player, clip, mse);
  } catch (error) {
    statusLine.textContent = "Fixture unavailable · " + error.name;
  } finally {
    clearInterval(timer);
    stream?.getTracks().forEach(track => track.stop());
    if (source) await source.close();
    recording = false;
  }
}
document.getElementById("direct").onclick = () => record(false);
document.getElementById("mse").onclick = () => record(true);
document.getElementById("replace").onclick = () => {
  if (recording) return;
  const next = document.createElement("video");
  next.width = 256;
  next.controls = next.playsInline = next.loop = true;
  next.poster = target;
  URL.revokeObjectURL(player.src);
  player.pause();
  player.replaceWith(next);
  player = next;
  history.pushState({}, "", "#swap-" + Date.now());
  window.dispatchEvent(new PopStateEvent("popstate"));
  if (latest) attach(next, latest.clip, latest.mse).catch(error => {
    statusLine.textContent = "Replacement failed · " + error.name;
  });
  else statusLine.textContent = "Replacement ready · record a clip";
};
