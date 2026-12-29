"""Mux captured Minecraft RGB frames and the registered cues at their logged client ticks."""
from pathlib import Path
import re
import subprocess
import sys
import wave

import imageio_ffmpeg
import numpy as np
from PIL import Image

run = Path(sys.argv[1])
dest = Path(sys.argv[2])
dest.mkdir(exist_ok=True, parents=True)
takes = []
cues = []
offset = 0
for source in ['client','observer']:
    log = (run/(source+'.log')).read_text(errors='replace')
    w, h = map(int, re.search(r'FILM SIZE (\d+) (\d+)',log).groups())
    ticks = np.array([int(t) for t in re.findall(r'FILM FRAME \d+ (\d+)',log)])
    assert len(ticks)>0 and (np.diff(ticks)>0).all()
    src = np.memmap(run/source/'capture.rgb',mode='r',dtype='u1',shape=(len(ticks),h,w,3))
    if source == 'client' and (w,h)==(1280,720):
        # At GUI scale 2 the standard panel divider occupies rows 636-637.
        # The blue first-mode label must finish above it with at least a one-pixel gutter.
        blue = src[5,::-1,136:330,2]
        assert (blue[618:634]>150).sum()>60 and not (blue[634:636]>150).any(), 'label overlaps HUD divider'
    events = [(int(t),cue) for t,cue in re.findall(r'AXSOUND (\d+) (\w+\.\w+)',log)
              if ticks[0] <= int(t) <= ticks[-1]]
    fires = [t for t,cue in events if cue.endswith('.fire')]
    assert len(fires)==4 and 'AX LIVE DONE' in log,(source,fires)
    print(source,len(ticks),'frames',w,h,'ticks',ticks[0],ticks[-1],'shots',fires)
    stop = min(ticks[-1],fires[-1]+43)
    cues.extend((t-ticks[0]+offset,cue) for t,cue in events if t<=stop)
    takes.extend((src,int(np.argmin(abs(ticks-t)))) for t in range(ticks[0],stop+1))
    offset = len(takes)
fires = [t for t,cue in cues if cue.endswith('.fire')]
def frame(t):
    data,i = takes[t]
    return Image.fromarray(data[i,::-1])
sheet = Image.new('RGB',(4*400,4*225))
for i,t in enumerate(fires[:8]):
    for row,delta in enumerate(([-6,-4,-3,4][i%4],[2,2,8,12][i%4])):
        sheet.paste(frame(t+delta).resize((400,225)),((i%4)*400,(i//4*2+row)*225))
sheet.save(dest/'AX-07-frames.jpg',quality=95)
if '--sheet' in sys.argv:
    sys.exit()
assert len(fires)==8
ffmpeg = imageio_ffmpeg.get_ffmpeg_exe()
bank = Path(__file__).resolve().parents[2]/'modules/voidcraft-client/src/main/resources/assets/voidcraft/sounds/ax07'
rate = 48000
timeline = range(len(takes))
audio = np.zeros(len(timeline)*(rate//20),dtype=np.float32)
for t,cue in cues:
    at = t*(rate//20)
    if at<0 or at>=len(audio):
        continue
    path = bank/(cue.replace('.','_')+'.ogg')
    data = subprocess.check_output([ffmpeg,'-loglevel','error','-i',str(path),'-f','f32le',
                                    '-ar',str(rate),'-ac','1','-'])
    sample = np.frombuffer(data,dtype='<f4')[:len(audio)-at]
    audio[at:at+len(sample)] += sample*(.66 if cue.endswith('.fire') else .48)
print('audio peak',abs(audio).max())
with wave.open(str(run/'cues.wav'),'wb') as f:
    f.setparams((1,2,rate,0,'NONE','uncompressed'))
    f.writeframes((np.tanh(audio*1.35)*30000).astype('<i2').tobytes())
cmd = [ffmpeg,'-y','-loglevel','error','-f','rawvideo','-pix_fmt','rgb24','-s',f'{w}x{h}',
       '-framerate','20','-i','pipe:0','-i',str(run/'cues.wav'),'-vf','vflip',
       '-c:v','libx264','-crf','15','-pix_fmt','yuv420p','-c:a','aac','-b:a','160k',
       '-movflags','+faststart',str(dest/'AX-07-Minecraft.mp4')]
with subprocess.Popen(cmd,stdin=subprocess.PIPE) as proc:
    for data,i in takes:
        proc.stdin.write(data[i].tobytes())
    proc.stdin.close()
    assert proc.wait()==0
