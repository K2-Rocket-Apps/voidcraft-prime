import numpy as np, sys, json
from scipy import ndimage
PLAIN = {"hull_plating","hull_plate","capital_hull_plate","belt_armor","ablative_plate","spall_liner",
         "reactive_plate","capital_armor","structural_rib","wall_panel","bulkhead_plating","hull_marking",
         "hull_marking_light","light_strip","minecraft:sea_lantern","minecraft:smooth_stone","minecraft:smooth_stone_slab",
         "minecraft:reinforced_deepslate"}
def load(name):
    rows=[l.rstrip("\n").split("\t") for l in open(f"out/{name}.tsv")]
    xs=[int(r[0]) for r in rows]; ys=[int(r[1]) for r in rows]; zs=[int(r[2]) for r in rows]
    ox,oy,oz=min(xs)-8,min(ys)-8,min(zs)-8
    shape=(max(xs)-ox+9,max(ys)-oy+9,max(zs)-oz+9)
    solid=np.zeros(shape,bool); prot=np.zeros(shape,bool); cond=np.zeros(shape,bool)
    types={}
    for r,x,y,z in zip(rows,xs,ys,zs):
        t=r[3]; p=t.split(":",1)[1] if t.startswith("voidcraft:") else t
        i=(x-ox,y-oy,z-oz); solid[i]=True; types[(x,y,z)]=t
        if p not in PLAIN: prot[i]=True
        if p in ("power_conduit",): cond[i]=True
    air=~solid
    lab,_=ndimage.label(air)
    ext=lab==lab[0,0,0]
    interior=air & ~ext
    return dict(o=(ox,oy,oz),solid=solid,prot=prot,cond=cond,ext=ext,interior=interior,types=types)

def csum(a):
    c=np.zeros(tuple(s+1 for s in a.shape),np.int32)
    c[1:,1:,1:]=a.astype(np.int32).cumsum(0).cumsum(1).cumsum(2); return c
def box(c,x0,y0,z0,x1,y1,z1):  # inclusive-exclusive
    return (c[x1,y1,z1]-c[x0,y1,z1]-c[x1,y0,z1]-c[x1,y1,z0]+c[x0,y0,z1]+c[x0,y1,z0]+c[x1,y0,z0]-c[x0,y0,z0])

# orientation transforms: map grid so the outward direction is +X (axis0 increasing)
DIRS={"+X":((0,1,2),False),"-X":((0,1,2),True),"+Z":((2,1,0),False),"-Z":((2,1,0),True),"-Y":((1,0,2),True),"+Y":((1,0,2),False)}
def orient(a,perm,flip):
    b=np.transpose(a,perm)
    return b[::-1] if flip else b

def search(d,name,D,H,W,L=8,maxfill=0.35):
    perm,flip=DIRS[name]
    S={k:orient(d[k],perm,flip) for k in ("solid","prot","cond","ext","interior")}
    nx,ny,nz=S["solid"].shape
    C={k:csum(v) for k,v in S.items()}
    out=[]
    # dilated conduit within 4
    cd=csum(ndimage.binary_dilation(S["cond"],iterations=4))
    for y0 in range(1,ny-H-1):
        for z0 in range(1,nz-W-1):
            col=S["solid"][:,y0:y0+H,z0:z0+W]
            occ=np.where(col.any(axis=(1,2)))[0]
            if len(occ)==0: continue
            xm=occ.max()  # outermost solid layer along outward axis
            x0=xm-D+1
            if x0<1 or xm+L+1>nx: continue
            # corridor beyond mouth must be fully exterior air
            if box(C["ext"],xm+1,y0,z0,xm+1+L,y0+H,z0+W)!=L*H*W: continue
            vol=D*H*W
            if box(C["prot"],x0,y0,z0,xm+1,y0+H,z0+W)>0: continue
            # 1-cell shell ring (excluding mouth face) must have no protected blocks
            ring=box(C["prot"],x0-1,y0-1,z0-1,xm+1,y0+H+1,z0+W+1)-0
            if ring>0: continue
            extin=box(C["ext"],x0,y0,z0,xm+1,y0+H,z0+W)
            if extin>maxfill*vol: continue
            solidin=box(C["solid"],x0,y0,z0,xm+1,y0+H,z0+W)
            intin=box(C["interior"],x0,y0,z0,xm+1,y0+H,z0+W)
            # inner face (x0-1) touches interior air -> crew access
            access=box(C["interior"],x0-2,y0,z0,x0,y0+H,z0+W)
            ringext=box(C["ext"],x0-1,y0-1,z0-1,xm+1,y0+H+1,z0+W+1)-extin
            ringint=box(C["interior"],x0-1,y0-1,z0-1,xm+1,y0+H+1,z0+W+1)-intin
            power=box(cd,x0-1,y0-1,z0-1,xm+1,y0+H+1,z0+W+1)>0
            out.append(dict(dir=name,x0=x0,xm=xm,y0=y0,z0=z0,carve=int(solidin),airin=int(intin),fill=int(extin),
                            access=int(access),ringext=int(ringext),ringint=int(ringint),power=bool(power)))
    return out,(perm,flip,(nx,ny,nz))

def to_world(d,c,meta,D,H,W):
    perm,flip,(nx,ny,nz)=meta
    ox,oy,oz=d["o"]
    def back(a,b,cz):
        if flip: a=nx-1-a
        v=[0,0,0]; t=(a,b,cz)
        for i,p in enumerate(perm): v[p]=t[i]
        return (v[0]+ox,v[1]+oy,v[2]+oz)
    p1=back(c["x0"],c["y0"],c["z0"]); p2=back(c["xm"],c["y0"]+H-1,c["z0"]+W-1)
    lo=tuple(min(a,b) for a,b in zip(p1,p2)); hi=tuple(max(a,b) for a,b in zip(p1,p2))
    m=back(c["xm"],c["y0"],c["z0"]); m2=back(c["xm"],c["y0"]+H-1,c["z0"]+W-1)
    mouth=(tuple(min(a,b) for a,b in zip(m,m2)),tuple(max(a,b) for a,b in zip(m,m2)))
    return lo,hi,mouth
