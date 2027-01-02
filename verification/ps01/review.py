from pathlib import Path
import numpy as np, re, sys
from PIL import Image
import zlib,struct,functools,io
build=Path(__file__).resolve().parents[2]/'build'
run=Path(sys.argv[1]) if __name__=='__main__' and len(sys.argv)>1 else Path((build/'psrun.txt').read_text())
def info(view):
    log=(run/(view+'.log')).read_text(errors='replace')
    rows=re.findall(r'FILM FRAME (\d+) (\d+) ([0-9.E+-]+) (\d+) (\w+) (\w+)',log)
    return [(int(i)-1,int(s),float(t),int(n),stage,cam) for i,s,t,n,stage,cam in rows]
class Frames:
    def __init__(self, path):
        self.jpeg=path.suffix=='.jpgs'
        self.data=np.memmap(path,mode='r',dtype='u1')
        self.offsets=[]
        n=0
        while n<len(self.data):
            size=struct.unpack_from('>I',self.data,n)[0]
            n+=4
            assert 0<size<=2772992 and n+size<=len(self.data)
            self.offsets.append((n,n+size))
            n+=size
    def __len__(self):
        return len(self.offsets)
    @functools.lru_cache(6)
    def decode(self,i):
        start,end=self.offsets[i]
        if self.jpeg:
            with Image.open(io.BytesIO(self.data[start:end])) as image:
                return np.asarray(image.convert('RGB'))
        return np.frombuffer(zlib.decompress(self.data[start:end]),dtype='u1').reshape(720,1280,3)
    def __getitem__(self,index):
        i,vertical=index
        return self.decode(i)[vertical]
def load(view):
    compact=run/view/'capture.jpgs'
    if compact.exists(): return Frames(compact)
    compressed=run/view/'capture.zrgb'
    if compressed.exists(): return Frames(compressed)
    path=run/view/'capture.rgb'
    return np.memmap(path,mode='r',dtype='u1',shape=(path.stat().st_size//2764800,720,1280,3))
