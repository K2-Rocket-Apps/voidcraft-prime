"""Fail an axial head-on replay if the bodies rebound before the primary material work.

Uses recorded ticks as an optimistic upper bound, crediting even same-tick work.
Only a necessary condition. This does not establish causal ordering inside the tick,
penetration or work balance, and is intended for a single centered pair in isolation.
"""
import json, sys
from collections import defaultdict

def measure(rows):
    shift = 0 if rows[0].get("alignedCrushTicks") else 1
    hits = [r for r in rows if r['type']=='collisionWitness' and r.get('reason')=='MEASURED']
    hit = max(hits, key=lambda r:r['closingSpeed'])
    assert hit['geometry']=='SHIP' and abs(hit['worldNormal']['z'])>.9999
    bodies = [hit['ship'],hit['shipB']]
    frames = defaultdict(dict)
    work = defaultdict(int)
    for row in rows:
        if row['type']=='physics' and row['ship'] in bodies:
            frames[row['globalStep']][row['ship']]=row
        if row['type']=='crush' and row['ship'] in bodies:
            work[row['tick'] + shift]+=row['spent']
    assert work and all(t>=0 for t in work.values())
    steps = [(f[bodies[0]], f[bodies[1]]) for n,f in sorted(frames.items())
             if n>=hit['globalStep'] and len(f)==2]
    assert steps
    sign = hit['worldNormal']['z']
    closing = lambda a,b: -sign*(a['velocity'][2]-b['velocity'][2])
    bounce = next((a['tick'] for a,b in steps if closing(a,b)<-0.35),None)
    stop = bounce if bounce is not None else steps[-1][0]['tick']
    if min(closing(a,b) for a,b in steps) >= hit['closingSpeed']:
        raise ValueError('no observed deceleration')
    total=sum(work.values())
    # Credit every commit on the response tick, even if its intra-tick order is ambiguous.
    fraction=sum(v for t,v in work.items() if t <= stop)/total
    return dict(closing=hit['closingSpeed'], response=hit['tick'], firstOutward=bounce,
                firstCommit=min(work),lastCommit=max(work),paidJ=total,paidBeforeRebound=fraction,
                speedAfterResponse=closing(*steps[0]))

if __name__=='__main__':
    with open(sys.argv[1]) as f:
        report=measure([json.loads(line) for line in f])
    print(json.dumps(report, indent=2))
    if report['paidBeforeRebound'] <= .5:
        sys.exit('FAIL most structural work occurred after the first outward motion')
