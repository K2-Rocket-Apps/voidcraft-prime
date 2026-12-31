from pathlib import Path
import numpy as np, re, sys
from PIL import Image,ImageDraw
build=Path(__file__).resolve().parents[2]/'build'
run=Path(sys.argv[1]) if __name__=='__main__' and len(sys.argv)>1 else Path((build/'psrun.txt').read_text())
def info(view):
    log=(run/(view+'.log')).read_text(errors='replace')
    rows=re.findall(r'FILM FRAME (\d+) (\d+) ([0-9.E+-]+) (\d+) (\w+) (\w+)',log)
    return [(int(i)-1,int(s),float(t),int(n),stage,cam) for i,s,t,n,stage,cam in rows]
def load(view):
    path=run/view/'capture.rgb'
    return np.memmap(path,mode='r',dtype='u1',shape=(path.stat().st_size//2764800,720,1280,3))
