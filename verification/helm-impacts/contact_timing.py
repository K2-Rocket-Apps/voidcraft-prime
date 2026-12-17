"""Fail an axial head-on replay if most payments follow the stop, rebound or through pass.

Uses recorded ticks as an optimistic upper bound, crediting even same-tick work.
Only a necessary condition. This does not establish causal ordering inside the tick,
penetration or work balance, and is intended for a single centered pair in isolation.
"""
import json, sys
from collections import defaultdict

def measure(rows, primary=None):
    shift = 0 if rows[0].get("alignedCrushTicks") else 1
    hits = [r for r in rows if r['type']=='collisionWitness' and r.get('reason')=='MEASURED']
    if not hits or (primary is not None and primary not in hits):
        raise ValueError('no measured primary witness')
    hit = primary if primary is not None else max(hits, key=lambda r:r['closingSpeed'])
    if hit['geometry'] != 'SHIP' or abs(hit['worldNormal']['z']) <= .9999:
        raise ValueError('expected an axial ship witness')
    bodies = [hit['ship'],hit['shipB']]
    frames = defaultdict(dict)
    work = defaultdict(int)
    for row in rows:
        if row['type']=='physics' and row['ship'] in bodies:
            frames[row['globalStep']][row['ship']]=row
        if row['type']=='crush' and row['ship'] in bodies:
            tick = row['tick'] + shift
            if tick >= hit['tick']:
                if row['spent'] < 0:
                    raise ValueError('negative crush payment')
                work[tick] += row['spent']
    if not sum(work.values()):
        raise ValueError('no positive crush payment following this contact')
    steps = [(f[bodies[0]], f[bodies[1]]) for n,f in sorted(frames.items())
             if n>=hit['globalStep'] and len(f)==2]
    if not steps:
        raise ValueError("no paired physics samples")
    sign = hit['worldNormal']['z']
    closing = lambda a,b: -sign*(a['velocity'][2]-b['velocity'][2])
    bounce = next((a['tick'] for a,b in steps if closing(a,b)<-0.35),None)
    # A pass can keep the incoming velocity sign indefinitely. The trailing face of A
    # clearing the far face of B proves separation even when neither ship rebounds.
    def passed(a, b):
        if 'bounds' not in a or 'bounds' not in b:
            return False
        if sign < 0:
            return a['bounds'][2] > b['bounds'][5]
        return a['bounds'][5] < b['bounds'][2]

    clear = next((a['tick'] for a, b in steps if passed(a, b)), None)
    halted = next((a['tick'] for a, b in steps if closing(a, b) <= 0), None)
    stop = bounce if bounce is not None else steps[-1][0]['tick']
    approach = min(t for t in (stop, clear, halted) if t is not None)
    if min(closing(a,b) for a,b in steps) >= hit['closingSpeed']:
        raise ValueError('no observed deceleration')
    if clear is None and halted is None:
        raise ValueError("incomplete approach without observed stop or separation")
    total=sum(work.values())
    # Credit every commit on the response tick, even if its intra-tick order is ambiguous.
    fraction=sum(v for t,v in work.items() if t <= stop)/total
    return dict(closing=hit['closingSpeed'], response=hit['tick'], firstOutward=bounce,
                firstCommit=min(work),lastCommit=max(work),paidJ=total,paidBeforeRebound=fraction,
                firstClear=clear, firstNonClosing=halted,
                paidDuringApproach=sum(v for t,v in work.items() if t <= approach)/total,
                speedAfterResponse=closing(*steps[0]))

if __name__=='__main__':
    with open(sys.argv[1]) as f:
        report=measure([json.loads(line) for line in f])
    print(json.dumps(report, indent=2))
    if report['paidDuringApproach'] <= .5:
        sys.exit('FAIL most structural work occurred after the end of the approach')
