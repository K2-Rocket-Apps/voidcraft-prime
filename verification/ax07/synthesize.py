"""Build the mono AX-07 bank from the four original Sound effects in the foley directory."""
from pathlib import Path
import subprocess
import wave
import numpy as np
import imageio_ffmpeg

root = Path(__file__).resolve().parents[2]
out = root / "modules/voidcraft-client/src/main/resources/assets/voidcraft/sounds/ax07"
rate = 44100


def source(name):
    with wave.open(str(Path(__file__).parent / "foley" / f"{name}.wav")) as w:
        assert w.getframerate() == 48000 and w.getsampwidth() == 2
        raw = np.frombuffer(w.readframes(w.getnframes()), '<i2').reshape(-1, w.getnchannels()).mean(axis=1)
    return raw/np.max(abs(raw))


bolt, pump, roar, boom = source('bolt'), source('pump'), source('roar'), source('source')


def mix(name, seconds, peak, layers, cutoff):
    t = np.arange(round(seconds*rate))/rate
    y = np.zeros_like(t)
    for src, delay, speed, gain, offset, release in layers:
        u = t-delay
        position = (offset + u*speed)*48000
        v = np.interp(position, np.arange(len(src)), src, left=0, right=0)
        y += v*gain*np.clip(u/.003, 0, 1)*np.exp(-np.maximum(0, u)*release)
    # Remove subsonics and roll off the harsh upper midrange after saturation.
    freq = np.fft.rfftfreq(len(t), 1/rate)
    filt = 1/np.sqrt((1+(freq/cutoff)**8)*(1+(32/np.maximum(freq,.01))**6))
    y = np.fft.irfft(np.fft.rfft(np.tanh(y*1.6))*filt, n=len(t))
    y *= np.minimum(1, t/.002)*np.minimum(1, (seconds-t)/min(seconds*.26, .3))**2
    y *= peak/np.max(abs(y))
    subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(),'-loglevel','error','-y','-f','f32le','-ar',str(rate),
        '-ac','1','-i','-','-c:a','libvorbis','-q:a','6',str(out/(name+'.ogg'))],
        input=y.astype('<f4').tobytes(),check=True)


# Each layer is (recording, delay, playback rate, gain, in point, decay per second).
mix('penetrator_fire', .79, .27, [(bolt,0,1.22,1,0,1),(pump,.046,1.45,.36,.19,8),
    (boom,.01,1.42,.52,.035,5)], 1820)
mix('scatter_fire', 1.02, .26, [(bolt,0,.86,.91,0,2),(bolt,.053,1.19,.64,.012,2),
    (bolt,.099,1.43,.49,0,2),(roar,.04,1.8,.6,.92,6),(pump,.21,.83,.55,.18,4)], 1550)
mix('heavy_beam_fire', 1.54, .235, [(bolt,0,.9,.55,.01,4),(roar,0,1.56,.93,.11,.22),
    (roar,.016,.83,.85,.43,.15),(boom,0,1.1,.44,.01,2)], 1280)
mix('super_torpedo_fire', 1.42, .26, [(pump,0,.78,.7,.196,3),(bolt,.028,.75,.95,0,1),
    (roar,.055,1.85,.66,.68,2),(boom,.025,.87,.7,.043,2)], 1420)
for i, mode in enumerate(('penetrator','scatter','heavy_beam','super_torpedo')):
    speed = [1.35,1.1,.89,.73][i]
    layers = [(pump,0,speed,.68,.182,6),(pump,.102+i*.046,speed*.75,1,.78,5)]
    if i == 1:
        layers.append((pump,.061,1.3,.45,.8,8))
    mix(mode+'_switch', .38+i*.084,.155,layers,1650)
    mix(mode+'_charge', [.27,.41,.95,.66][i], .135,
        [(roar[::-1],0,speed,.84,.52,.25),(pump,0,.78*speed,.4,.18,7)], 950)
    mix(mode+'_cool', .48+i*.135, .105,
        [(roar,0,1.24*speed,.54,1.89,3),(pump,.064+i*.04,speed*.85,.34,.76,6)], 1100)
    mix(mode+'_impact', [.64,.83,1.16,2.35][i], [.19,.19,.18,.255][i],
        [(boom,0,[1.66,1.32,1.1,.94][i],1,.037,[3,2,1,.2][i]),
         (bolt,.02,speed,.43,.012,4),(roar,.063,speed,.43,.63,3),
         (pump,.142,speed,.19,.17,3)], 1300)
