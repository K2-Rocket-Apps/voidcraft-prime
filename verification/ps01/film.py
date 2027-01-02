"""Encode genuine framebuffer samples. No simulated hits, edits to the field or generated frames."""
import csv, subprocess
import review
from review import load,info,Path,sys,np,re,Image
if len(sys.argv)>3: review.run=Path(sys.argv[3]).resolve()
run=review.run
out=Path(__file__).resolve().parents[3]/'PS-01-Gameplay'
if len(sys.argv)>2: out=out/sys.argv[2]
out.mkdir(exist_ok=True)
server=(run/'server.log').read_text(errors='replace')
transport='PS_CONSOLE ' in server
if transport:
    from evidence import transfer
    transfer(run)
assert 'Done (' in server and (transport or 'PS01 absorbed=' in server)
shots=[l for l in server.splitlines() if 'PS01 absorbed=' in l or 'PHASER shot #' in l or 'PERSONNEL ' in l
       or 'PS_MOUNT ' in l or 'weapon.request_fire' in l or 'launcher.request_launch' in l or 'PS_RACK ' in l or 'MOVING STAGED' in l or 'Encountered an unexpected exception' in l]
(out/'committed.txt').write_text((run/'transfer.txt').read_text() if transport else '\n'.join(shots))
ff=sys.argv[1]
raw={}
rows={}
with (out/'capture.csv').open('w',newline='') as file:
    csvout=csv.writer(file)
    csvout.writerow(['view','samples','duration_s','recording_Hz','p95_interval_ms'])
    for v in ['client','observer']:
        raw[v]=load(v)
        rows[v]=info(v)
        assert len(rows[v])==len(raw[v]) and len(rows[v])>30
        log=(run/(v+'.log')).read_text(errors='replace')
        assert 'PS DONE' in log and 'GL ERROR' not in log
        (out/(v+'.txt')).write_text('\n'.join(l for l in log.splitlines()
                if 'WEARER ' in l or 'TRIGGER ' in l or 'FILM FRAME' in l or 'PS DONE' in l))
        intervals=np.diff([r[3] for r in rows[v]])/1e6
        csvout.writerow([v,len(rows[v]),sum(intervals)/1000,1000/np.mean(intervals),np.percentile(intervals,95)])
def get(v,t):
    i=min(rows[v],key=lambda r:abs(r[2]-t))[0]
    return raw[v][i,::-1]
battery = "PS_MOUNT " in server
duration = int(min(r[-1][2] for r in rows.values()))
if battery: assert duration>=410, "Missing impact tail"
for t in [52,150,275,317,335,340,345,360,366,370,380,398,430,448,490,540,572,595,606,630,710,823,1026,1214,1355,1432,1510]:
    if t > duration: continue
    for v in rows:
        Image.fromarray(get(v,t)).save(out/f'{v}-{t}.png')
sound=[]
wav=run/'client'/'wearer.wav'
if wav.exists():
    start=int(re.search(r'FILM AUDIO (\d+)',(run/'client.log').read_text(errors='replace'))[1])
    assert start>0 and wav.stat().st_size>start+48000*4
    offset=max(0,(start-44)/(48000*4)-rows['client'][0][2]/20)
    sound=['-ss',str(offset),'-i',str(wav),'-map','0:v','-map','1:a','-c:a','aac',
           '-b:a','192k','-filter:a','apad','-shortest']
for split in [False,True]:
    path=out/('Two-players.mp4' if split else 'Aegis.mp4')
    p=subprocess.Popen([ff,'-v','error','-y','-f','rawvideo','-pixel_format','rgb24','-video_size',
        '2560x720' if split else '1280x720','-framerate','20','-i','-',*sound,'-c:v','libx264','-threads','4',
        '-preset','veryfast','-crf','16','-pix_fmt','yuv420p','-movflags','+faststart',str(path)],stdin=subprocess.PIPE)
    for t in range(duration):
        frame=np.hstack([get(v,t) for v in rows]) if split else get('client',t) if transport else get(
            'observer' if (battery and 312<=t<420) or 110<=t<205 or 300<=t<330 or 380<=t<419 or 480<=t<590 or 796<=t<875 or 1001<=t<1071 or 1200<=t<1240 or 1340<=t<1450 else 'client',t)
        p.stdin.write(frame.tobytes())
    p.stdin.close()
    assert p.wait()==0
    subprocess.run([ff,'-v','error','-xerror','-i',str(path),'-f','null','-'],check=True)
print(server.count('PS01 absorbed='),out)
