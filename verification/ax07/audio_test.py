"""Check the actual Vorbis mix, including the upper midrange on repeated play."""
import subprocess
from pathlib import Path
import unittest
import imageio_ffmpeg
import numpy as np


class Mix(unittest.TestCase):
    def test_headroom_and_harshness(self):
        root = Path(__file__).resolve().parents[2]
        bank = root/'modules/voidcraft-client/src/main/resources/assets/voidcraft/sounds/ax07'
        sounds = sorted(bank.glob('*.ogg'))
        self.assertEqual(20, len(sounds))
        for path in sounds:
            with self.subTest(cue=path.stem):
                data = subprocess.check_output([imageio_ffmpeg.get_ffmpeg_exe(), '-loglevel', 'error',
                    '-i', str(path), '-ar', '44100', '-ac', '1', '-f', 'f32le', '-'])
                x = np.frombuffer(data, '<f4')
                power = abs(np.fft.rfft(x))**2
                freq = np.fft.rfftfreq(len(x), 1/44100)
                self.assertLess(float(abs(x).max()), .31)
                self.assertGreater(float(abs(x).max()), .055)
                self.assertLess(power[freq > 2000].sum()/power.sum(), .025)
                if path.stem.endswith(('_fire', '_impact')):
                    self.assertGreater(power[freq < 250].sum()/power.sum(), .55)


if __name__ == '__main__':
    unittest.main()
