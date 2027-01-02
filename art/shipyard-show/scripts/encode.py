"""Frames and soundtrack to videos: the whole show, one video a step, and a small 720p copy for the repository.

    python encode.py <frames folder> <show.wav> <1080p folder> <small.mp4>
"""
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import timeline as tl

FPS = tl.FILM_FPS


def encode(frames, sound, out, start, count, *video):
    begin, seconds = start / FPS, count / FPS
    fade = f'afade=t=in:d=0.04,afade=t=out:st={seconds - 0.15:.3f}:d=0.15'
    subprocess.run(['ffmpeg', '-y', '-v', 'error', '-framerate', str(FPS), '-start_number', str(start), '-i', str(Path(frames) / '%05d.jpg'),
                    '-ss', f'{begin:.4f}', '-i', str(sound), '-frames:v', str(count), '-t', f'{seconds:.4f}', '-af', fade, *video,
                    '-pix_fmt', 'yuv420p', '-c:a', 'aac', '-ar', '48000', '-movflags', '+faststart', str(out)], check=True)
    found = subprocess.run(['ffprobe', '-v', 'error', '-count_packets', '-show_entries', 'stream=codec_type,nb_read_packets,duration', '-of', 'csv=p=0', str(out)],
                           check=True, capture_output=True, text=True).stdout.split()
    video_line = next(line for line in found if line.startswith('video')).split(',')
    assert int(video_line[2]) == count and any(line.startswith('audio') for line in found), (out, found)
    return f'{Path(out).name}: {count} frames, {seconds:.1f} s, {Path(out).stat().st_size / 1e6:.1f} MB'


def main():
    frames, sound, big, small = (Path(a) for a in sys.argv[1:5])
    total = round(tl.TOTAL * FPS)
    missing = [n for n in range(total) if not (frames / f'{n:05}.jpg').is_file()]
    assert not missing, f'{len(missing)} frames missing, first {missing[:5]}'
    big.mkdir(parents=True, exist_ok=True)
    sharp = ('-c:v', 'libx264', '-preset', 'medium', '-crf', '18', '-threads', '4', '-b:a', '256k')
    light = ('-vf', 'scale=1280:720', '-c:v', 'libx264', '-preset', 'medium', '-crf', '35', '-threads', '4', '-b:a', '96k')
    jobs = [(big / '00-full-show.mp4', 0, total, sharp), (small, 0, total, light)]
    jobs += [(big / f'{i + 1:02}-{key}.mp4', round(tl.START[key] * FPS), round(tl.LENGTH[key] * FPS), sharp) for i, key in enumerate(tl.KEYS)]
    with ThreadPoolExecutor(3) as pool:
        for line in pool.map(lambda j: encode(frames, sound, j[0], j[1], j[2], *j[3]), jobs):
            print(line)


if __name__ == '__main__':
    main()
