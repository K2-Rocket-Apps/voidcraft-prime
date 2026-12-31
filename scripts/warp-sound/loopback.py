"""Records what the default speakers play (WASAPI loopback) to a WAV until a stop file appears.

    uv run --with soundcard --with numpy python scripts/warp-sound/loopback.py OUT.wav STOP_FILE
"""
import os
import sys
import wave

import numpy as np
import soundcard as sc

out, stop = sys.argv[1], sys.argv[2]
RATE = 48000
mic = sc.get_microphone(id=str(sc.default_speaker().name), include_loopback=True)
with wave.open(out, "wb") as w, mic.recorder(samplerate=RATE, channels=2) as rec:
    w.setnchannels(2)
    w.setsampwidth(2)
    w.setframerate(RATE)
    while not os.path.exists(stop):
        frames = rec.record(numframes=RATE // 10)
        w.writeframes((np.clip(frames, -1, 1) * 32767).astype("<i2").tobytes())
os.remove(stop)
