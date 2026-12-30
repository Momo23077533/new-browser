# SPDX-License-Identifier: Apache-2.0
"""Speech-only public sample and locally synthesized instrumental test signals."""
import hashlib
import json
import subprocess as sp
import tempfile
import numpy as np
from pathlib import Path
from scipy.signal import correlate

root = Path(__file__).resolve().parents[2]
sr = 48000
# LibriSpeech SLR12, Ashiel Mystery ch. 2, Garth Comira, CC BY 4.0. Resampled and mixed.
def get(url, digest):
    data = sp.check_output(['curl', '-fsSL', '--retry', '3', url])
    assert hashlib.sha256(data).hexdigest() == digest
    return data


def pcm(args, data=None):
    out = sp.run(['ffmpeg', '-loglevel', 'error', *args, '-ac', '1', '-ar', '48000',
                  '-f', 'f32le', '-'], input=data, check=True, stdout=sp.PIPE)
    return np.frombuffer(out.stdout, dtype='<f4').astype(float)


def rms(x):
    return np.sqrt(np.mean(x*x))


def db(v):
    return float(np.round(20*np.log10(max(1e-8, v)), 2))


speech = pcm(['-i', '-'], get('https://librosa.org/data/audio/5703-47212-0000.ogg',
    'a284612b46af0535f7e1873758c4387bb8369f6dbbe192ffdec1f171108f98dd'))
speech = speech[:14*sr]
speech *= .065/rms(speech)
robot = pcm(['-f', 'lavfi', '-i', "flite=text='The quick brown fox ran over the hill. Please listen to the sound of my voice. Three bright birds flew across the blue sky.':voice=slt"])
t = np.arange(len(speech))/sr
# Original chord, bass, plucked harmonics and percussion stimulus. No external music.
u = t % .48
beat = np.floor(t/.48).astype(int)
noise = np.random.default_rng(51).standard_normal(len(t))
music = .28*np.sin(2*np.pi*(58*u + 2*(1-np.exp(-35*u))))*np.exp(-12*u)
music += .08*noise*np.exp(-55*(t%.24))
for i in (0, 4, 7):
    hz = 196*2**((np.array([0,5,2,7])[(beat//4)%4]+i)/12)
    music += (.16*np.sin(2*np.pi*hz*u)+.06*np.sin(4*np.pi*hz*u))*np.sin(np.pi*u/.48)**.5
music *= .032/rms(music)
# A separate timbre and speaker for evaluation after gate tuning.
other = pcm(['-i', '-'], get('https://librosa.org/data/audio/3436-172162-0000.ogg',
    '780e482b52f2c8a500356babf60178ce005449cc171a8537eb3ef2961eb3e855'))[:len(t)]
other *= .06/rms(other)
v = t % .375
f = np.array([130.81, 164.81, 196, 261.63, 220, 174.61])[np.floor(t/.375).astype(int)%6]
pluck = sum(np.sin(2*np.pi*k*f*v)*np.exp(-5*v*k)/k for k in (1,2,3,4,5))
pluck += .04 * noise * np.exp(-45*v)
pluck *= .03/rms(pluck)
quiet = np.r_[speech[:3*sr]*.085, np.zeros(2*sr), speech[6*sr:9*sr]*.085, np.zeros(sr)]
tests = {'synthetic': (robot, robot), 'speech': (speech, speech), 'mixed': (speech+music, speech),
         'instrumental': (music, None), 'quiet': (quiet, quiet),
         'pluck': (pluck, None), 'second_mix': (other + pluck, other)}
with tempfile.TemporaryDirectory() as temp:
    folder = Path(temp)
    weights = get('https://raw.githubusercontent.com/Rikorose/DeepFilterNet/7b14b895fe7fc42cab72b4a4c1e49c982bd6404b/models/DeepFilterNet3_onnx.tar.gz',
        'c94d91f70911001c946e0fabb4aa9adc37045f45a03b56008cb0c8244cb63616')
    (folder/'model').write_bytes(weights)
    for name, (audio, _) in tests.items():
        audio.astype('<f4').tofile(folder/name)
    sp.run(["node", "tools/voice/pack-test.cjs", temp], cwd=root, check=True)
    sp.run(['node', 'tools/voice/worker-test.cjs', temp], cwd=root, check=True)
    sp.run(['node', 'tools/voice/run.cjs', temp, *tests], cwd=root, check=True)
    report = {}
    for name, (audio, ref) in tests.items():
        y = np.fromfile(folder/(name+'.out'), '<f4').astype(float)
        assert np.isfinite(y).all() and not np.any(y[:6*480])
        result = {'before_dBFS': db(rms(audio)), 'after_dBFS': db(rms(y)), 'change_dB': db(rms(y)/rms(audio))}
        if ref is None:
            result["nonzero_10ms_frames"] = int((np.max(abs(y.reshape(-1,480)),axis=1)>0).sum())
        if ref is not None:
            lag = int(np.argmax(correlate(y, ref)) - len(ref) + 1)
            assert 0 <= lag < sr//4
            a, b = y[lag:], ref[:len(y)-lag]
            corr = np.corrcoef(a,b)[0,1]
            if name in ('mixed', 'second_mix'):
                result['input_SNR_dB'] = db(rms(ref)/rms(audio-ref))
                bed = (audio-ref)[:len(a)]
                result['aligned_music_projection_dB'] = db(abs(np.linalg.lstsq(
                    np.column_stack((b,bed)), a, rcond=None)[0][1]))
            result.update(lag_ms=round(lag/48, 2), correlation=round(float(corr), 3),
                          SI_SDR_dB=db(corr/np.sqrt(1-corr*corr)))
        if name == 'quiet':
            result['pause_dBFS'] = db(rms(y[4*sr:5*sr]))
            result['pause_nonzero_samples'] = int(np.count_nonzero(y[4*sr:5*sr]))
        report[name] = result
    print(json.dumps(report, indent=2), flush=True)
    assert report['speech']['correlation'] > .7 and report['mixed']['correlation'] > .55
    assert report['instrumental']['change_dB'] < -30 and report['quiet']['pause_dBFS'] < -80
    assert report['quiet']['correlation'] > .55
    assert report['pluck']['change_dB'] < -30 and report['second_mix']['correlation'] > .7
    assert report['mixed']['aligned_music_projection_dB'] < -8
    assert report['second_mix']['aligned_music_projection_dB'] < -8
