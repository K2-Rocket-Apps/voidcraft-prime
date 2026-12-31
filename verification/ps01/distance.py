"""Add a far level to the six approved meshes. Full and reduced payloads stay byte-identical."""
import struct
from pathlib import Path
import numpy as np

assets = Path(__file__).resolve().parents[2]/'modules/voidcraft-client/src/main/resources/assets/aegis'
for path in sorted(assets.glob('*.vmesh')):
    data = path.read_bytes()
    assert data[:4] == b'VMSH'
    end = 8
    for _ in range(2):
        start = end
        *box,count,lit,glow = struct.unpack_from('<6fIII',data,start)
        end += 36+13*count+6*(lit+glow)
    # Preserve original normals, atlas seams, winding and emissive groups.
    pos = np.ndarray((count,3),dtype='<u2',buffer=data,offset=start+36,strides=(13,2))
    xyz = np.array(box[:3])+pos/65535.*(np.array(box[3:])-box[:3])
    _,labels = np.unique(np.rint(xyz/.020),axis=0,return_inverse=True)
    labels = labels.reshape(-1)
    centres = np.array([np.rint(np.mean(pos[labels==k],axis=0)) for k in range(max(labels)+1)])
    tris = np.frombuffer(data,'<u2',count=3*(lit+glow),offset=start+36+13*count).reshape(-1,3)
    seen = set()
    vertices = {}
    indices = [[],[]]
    for t,triangle in enumerate(tris):
        group = int(t>=lit)
        cells = tuple(sorted(labels[triangle]))
        if len(set(cells)) != 3 or (group,cells) in seen:
            continue
        seen.add((group,cells))
        for v in triangle:
            after = start+36+int(v)*13+6
            packed = struct.pack('<HHH',*map(int,centres[labels[v]]))+data[after:after+7]
            indices[group].append(vertices.setdefault(packed,len(vertices)))
    counts = [len(group)//3 for group in indices]
    assert 0 < sum(counts) < len(tris)
    extra = struct.pack('<6fIII',*box,len(vertices),*counts)+b''.join(vertices)
    extra += np.array(indices[0]+indices[1],dtype='<u2').tobytes()
    path.write_bytes(data[:6]+struct.pack('<H',3)+data[8:end]+extra)
    print(path.stem,lit+glow,'->',sum(counts))
