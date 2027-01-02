"""Cut a field-test reel from the real two-client captures and their wearer audio."""
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

ff=sys.argv[1]
base=Path(sys.argv[2]).resolve()
font=Path(sys.argv[3]).resolve()
assert font.is_file()
# Camera 0 is the wearer (including the native F5 switch). Camera 1 is the other player.
cuts=[
    ('range',0,0.25,5.3,"PS-01   /   AEGIS","Personal shield projector"),
    ('range',1,6,9,"",""),
    ('range',0,10.3,15,"",""),
    ('range',1,15,18.25,"Phaser pistol","6 EU per impact"),
    ('range',0,18.25,21.15,"",""),
    ('range',1,21.15,23.1,"",""),
    ('range',0,23.1,31.2,"Recovery","Shield recharges from the onboard cell"),
    ('strategic',1,6.2,11.1,"Endeavour 5","Offhand return fire on the strategic deck"),
    ('strategic',0,14.1,18.85,"",""),
    ('strategic',1,18.85,22.55,"AX-07   /   Penetrator","18 EU absorbed on the last shot     12 EU through"),
    ('range',1,39.9,43.3,"AX-07   /   Scatter",""),
    ('range',1,49.9,54.2,"AX-07   /   Heavy beam","Three pulses of 8 EU"),
    ('range',1,59.4,62.6,"AX-07   /   Super torpedo","44 EU absorbed"),
    ('range',0,62.6,65.9,"",""),
    ('range',1,66.6,69.4,"Arrow",""),
    ('range',0,70.2,74.4,"TNT",""),
    ('endeavour',0,2.2,6.3,"Endeavour","Powered flight"),
    ('endeavour',1,14,18.45,"",""),
    ('transport',0,18.65,23.3,"",""),
    ('transport',0,23.3,28.5,"Ship-to-ship transport","Endeavour to Strake     /     60 EU maintained"),
    ('transport',0,28.5,33.25,"",""),
    ('eva',0,10.3,14.85,"EVA","Voidcraft space"),
    ('eva',1,14.85,19.2,"",""),
    ('eva',0,19.2,23.5,"",""),
    ('beam',1,13.75,19.9,"Ship-mounted beam","Field overload"),
    ('nullstar',1,14.5,20.5,"Nullstar","Field overload"),
]
extended='--extended' in sys.argv
if extended:
    def insert(scene,extra):
        index=next(i for i,row in enumerate(cuts) if row[0]==scene)
        cuts[index:index]=extra
    insert('strategic',[
        ('course',1,20.2,23.6,"Survival","Workbench-built projector"),
        ('course',0,24.5,27.85,"Underwater",""),
    ])
    insert('transport',[
        ('turn',1,14.5,18.55,"Turning under fire","Endeavour"),
        ('turn',0,19.1,23.8,"",""),
    ])
    insert('beam',[
        ('flak',0,15.1,19.1,"Flak","60 EU absorbed     /     19 EU through"),
        ('array',1,15.2,18.85,"Phaser array",""),
        ('spinal',1,15.2,18.85,"Spinal mount",""),
        ('launcher',1,15.2,19.4,"Guided launcher",""),
    ])
final=base/('PS-01-Extended.mp4' if extended else 'PS-01-Field-Trials.mp4')
with tempfile.TemporaryDirectory(dir=base) as scratch:
    tmp=Path(scratch)
    shutil.copyfile(font,tmp/'type.ttf')
    parts=[]
    for i,(scene,cam,start,end,title,sub) in enumerate(cuts):
        directory=base/scene
        witness='COMMIT -> MATERIALIZING' if scene=='transport' else 'PS01 absorbed='
        assert witness in (directory/'committed.txt').read_text(),scene
        source=directory/'Two-players.mp4'
        probe=subprocess.run([ff,'-hide_banner','-i',str(source)],capture_output=True,text=True).stderr
        assert '2560x720' in probe,scene
        silence=[]
        if 'Audio:' not in probe:
            assert scene=='eva'
            silence=['-f','lavfi','-i','anullsrc=r=48000:cl=stereo']
            if title: sub+='    /    silent capture'
        duration=end-start
        video=f'crop=1280:720:{1280*cam}:0'
        if title:
            video+=(",drawbox=x=34:y=32:w=3:h="+("60" if sub else "36")+":color=0x5eecff:t=fill")
            for y,text,size in [(36,title,25),(69,sub,17)]:
                if text:
                    colour='white' if y==36 else '0xb3f2fc'
                    video+=f",drawtext=fontfile=type.ttf:text='{text}':fontsize={size}:fontcolor={colour}:x=52:y={y}:shadowcolor=black:shadowx=1:shadowy=2"
        if i==0: video+=",fade=t=in:st=0:d=0.45"
        if i==len(cuts)-1: video+=f",fade=t=out:st={duration-.65}:d=0.65"
        audio=f'afade=t=in:st=0:d=0.04,afade=t=out:st={duration-.1}:d=0.10'
        filename=f'{i:02d}.mp4'
        subprocess.run([ff,'-v','error','-xerror','-ss',str(start),'-threads','2','-i',str(source),*silence,
            '-t',str(round(duration,2)),'-filter_threads','2','-vf',video,'-af',audio,
            '-c:v','libx264','-threads','3','-crf','16','-preset','fast','-pix_fmt','yuv420p',
            '-c:a','aac','-b:a','192k',filename],check=True,cwd=tmp)
        parts.append("file '"+filename+"'")
    (tmp/'list.txt').write_text('\n'.join(parts))
    subprocess.run([ff,'-v','error','-f','concat','-safe','1','-i','list.txt','-c','copy',
                    '-movflags','+faststart','reel.mp4'],cwd=tmp,check=True)
    subprocess.run([ff,'-v','error','-xerror','-threads','2','-i','reel.mp4','-f','null','-'],cwd=tmp,check=True)
    os.replace(tmp/'reel.mp4',final)
print(final)
