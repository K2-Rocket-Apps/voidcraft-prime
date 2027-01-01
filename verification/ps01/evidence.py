"""Verify the recorded server and two rendered clients, including previously captured runs."""
import re,math
from pathlib import Path

def crossing(run):
    log=(run/'server.log').read_text(errors='replace')
    assert 'Encountered an unexpected exception' not in log,run
    takeoff=log.index('WARP-DEPART ship=ship#')
    landing=log.index('WARP-ARRIVE ship=ship#',takeoff)
    assert 'PS01 absorbed=6 ' in log[landing:]
    proof=[l for l in log.splitlines() if any(tag in l for tag in (
        'WARP-DEPART ship=', 'WARP-ARRIVE ship=', 'PS01 absorbed=', 'pose: at ('))]
    for which in ('client','observer'):
        lines=(run/(which+'.log')).read_text(errors='replace')
        assert 'PS DONE' in lines
        samples=[l.split('PS_WARP ')[1] for l in lines.splitlines() if 'PS_WARP ' in l]
        for stage in ('flight','arrival'):
            hits=[s for s in samples if ' '+stage+' true ACTIVE ' in s and s.endswith(' 20.0')]
            assert len(hits)>=2,(which,stage)
            proof.extend([which+' '+hits[0],which+' '+hits[-1]])
        if which=='client':
            trace=[l.split('WEARER ')[1] for l in lines.splitlines() if 'WEARER ' in l]
            charged=[s for s in trace if 'ACTIVE 60/60' in s]
            first,last=charged[0],charged[-1]
            assert int(last.split()[0])>int(hits[0].split()[0])
            charge=lambda s:int(s.split('CELL ')[1].split('/')[0])
            assert charge(first)>charge(last)>0
            assert all('OFF' not in s and 'DEPLETED' not in s for s in trace[trace.index(first):])
            proof.extend([first,last])
    (run/'crossing.txt').write_text('\n'.join(proof)+'\n')
    print('Warp arrival, paid shield and post-warp phaser contact',run)

def movement(run):
    log=(run/'server.log').read_text(errors='replace')
    assert 'Encountered an unexpected exception' not in log,run
    inventories=[l for l in log.splitlines() if 'AegisPilot has the following entity data: [' in l]
    before,crafted,finished=inventories
    assert 'personal_shield_projector' not in before and before.count('Count: 1b')==9
    assert crafted.count('Count: 1b')==1 and 'voidcraft:personal_shield_projector' in crafted
    assert finished.count('personal_shield_projector')==1
    assert 'PS01 absorbed=' in log
    proof=[before,crafted,finished]
    for which in ('client','observer'):
        lines=(run/(which+'.log')).read_text(errors='replace')
        assert 'PS DONE' in lines
        if which=='client':
            assert 'PS_CRAFT result=voidcraft:personal_shield_projector count=1' in lines
            assert 'WEARER 600 OFF' in lines
        samples=[l.split('PS_COURSE ')[1] for l in lines.splitlines() if 'PS_COURSE ' in l]
        for expected in ['STANDING sprint=false ground=true','CROUCHING','STANDING sprint=true',
                         'ground=false water=false','SWIMMING']:
            match=next((l for l in samples if 410<=int(l.split()[0])<=555 and ' ACTIVE ' in l and expected in l),None)
            assert match,(which,expected)
            proof.append(which+' '+match)
    (run/'course.txt').write_text('\n'.join(proof)+'\n')
    print('Survival workbench, arrow, movement and deactivation',run)

def rack(log):
    rows=[tuple(map(int, row)) for row in re.findall(
        r'PS_RACK t=(\d+) served=(\d+) wanted=(\d+) milli=(\d+) last=(\d+)',log)]
    partial=[(a,b) for a,b in zip(rows,rows[1:]) if a[2]==6 and b[2]==6 and 0<a[1]<6
             and a[1]==b[1] and a[3]<b[3] and a[4]==b[4]]
    assert partial,"No measured partial allocation"
    stopped=[r for r in rows if 260<=r[0]<=440]
    assert len(stopped)>=17 and all(r[1]==0 and r[3:]==stopped[0][3:] for r in stopped)
    assert any(t>=470 and served==6 and first>stopped[-1][3] and last>stopped[-1][4]
               for t,served,wanted,first,last in rows)
    print("Armory partial allocation, outage and restoration",partial[0])

def concealment(run):
    server=(run/'server.log').read_text(errors='replace')
    trace=[line for line in server.splitlines() if 'player Aegis' in line and 'hidden=' in line]
    assert len(trace)>=10,trace
    labels=['open','camouflage','recover','cloak','visible']
    for name in ('client','observer'):
        log=(run/(name+'.log')).read_text(errors='replace')
        assert 'PS DONE' in log
        for label in labels:
            rows=re.findall(r'PS_VIS '+label+r' (\d+) (true|false)',log)
            expected=name=='client' or label in ('open','recover','visible')
            assert len(rows)>=3 and all((val=='true')==expected for _,val in rows[:3]),(label,name,rows[:4])
            trace.append(f'{name} {label} {rows[0][0]} {rows[0][1]}')
    assert server.count('player AegisPilot ABOARD')>=5
    assert len(re.findall(r'player AegisLens outside.*hidden=true',server))>=2
    (run/'disclosure.txt').write_text('\n'.join(trace)+'\n')
    print('Cloak and camouflage withheld the exterior field',run)

def turning(run):
    server=(run/'server.log').read_text(errors='replace')
    frames=[l for l in server.splitlines() if 'pose: at (' in l or 'PS01 absorbed=' in l]
    impact=[i for i,line in enumerate(frames) if 'PS01 absorbed=' in line]
    assert len(impact)>=4 and 'remaining=0' in frames[impact[-1]],frames
    headings=[float(re.search(r'heading ([-\d.]+)',line)[1]) for line in frames[impact[0]:impact[-1]] if 'pose:' in line]
    assert len(headings)>=2 and abs(math.remainder(headings[-1]-headings[0],360))>=2,headings
    (run/'turn.txt').write_text('\n'.join(frames)+'\n')
    print('Confirmed turning during paid contact',headings)

def transfer(run):
    server=(run/'server.log').read_text(errors='replace')
    client=(run/'client.log').read_text(errors='replace')
    observer=(run/'observer.log').read_text(errors='replace')
    assert 'PS DONE' in client and 'PS DONE' in observer and 'Encountered an unexpected exception' not in server
    assert 'PS_PRESS 144' in client and 'voidcraft:transporter.energize' in server
    assert server.count('MOVING STAGED AegisPilot')==2 and (run/'walk').exists()
    stages=['LOCKED -> ENERGIZING','ENERGIZING -> DEMATERIALIZING','DEMATERIALIZING -> COMMIT',
            'COMMIT -> MATERIALIZING','MATERIALIZING -> COMPLETING','COMPLETING -> TARGETING']
    pos=server.index("voidcraft:transporter.energize")
    for phase in stages:
        pos=server.index(phase,pos)+len(phase)
    decks=re.findall(r'PS_TRANSFER (\d+) \(([^)]+)\) ACTIVE Optional\[Status\[ship=(\d+)',client)
    assert len(decks)>3 and decks[0][2]!=decks[-1][2],decks
    assert math.dist(*(tuple(map(float,d[1].split(','))) for d in (decks[0],decks[-1])))>50
    samples=[(int(t),state,int(charge),float(hp)) for t,state,charge,hp in re.findall(
        r'WEARER (\d+) (\w+ \d+/60) EU +CELL (\d+)/300 .*? HP ([\d.]+)',client) if int(t)>=330]
    assert len(samples)>40 and all(s[1]=='ACTIVE 60/60' and s[3]==20 for s in samples)
    assert all(b[2]<=a[2] for a,b in zip(samples,samples[1:])) and samples[0][2]>samples[-1][2]
    trace=[s for s in server.splitlines() if '(voidcraft/transporter)' in s or 'MOVING STAGED' in s]
    trace.extend(s.split('[STDOUT]: ')[-1].split(']]')[0] for s in client.splitlines()
                 if 'PS_TRANSFER ' in s or 'PS_PRESS ' in s or 'WEARER ' in s and re.search(r'WEARER \d+0 ',s))
    (run/'transfer.txt').write_text('\n'.join(trace)+'\n')
    print("Transport confirmed",decks[0],decks[-1],samples[0],samples[-1])

def check(run,aboard,eva,reverse,battery=None):
    log=(run/'server.log').read_text(errors='replace')
    assert 'Encountered an unexpected exception' not in log,run
    if battery:
        mount = {'array':'weapon/phaser_array','launcher':'launcher/mount'}.get(battery,'weapon/'+battery+'_mount')
        assert 'PS_MOUNT ' in log and 'type=voidcraft:'+mount+' ' in log
        assert 'was APPLIED' in log and 'PS01 absorbed=' in log
        assert re.search(r'PS01 absorbed=60 .*remaining=0 .*state=(COLLAPSED|OVERHEATED)',log)
        assert 'WEARER 320 ACTIVE 60/60' in (run/'client.log').read_text(errors='replace')
        wearer = 'PERSONNEL minecraft:player bbda0715-b243-325d-afa6-2da54fc4f11b took '
        if battery == 'flak':
            assert wearer+'19 EU (LETHAL, ship beam): health 20.0 -> 9.2' in log, "Missing flak residual"
        else:
            assert re.search(wearer+r".*health 20\.0 -> 0\.0 killed",log), "Missing wearer damage"
        print('Mounted weapon collapse',battery,run)
        return
    assert log.count('PS01 absorbed=')>=3,run
    assert re.search(r'PS01 absorbed=.*state=(?:COLLAPSED|OVERHEATED)',log),run
    if reverse:
        assert "RETURN SHOT true" in (run/'client.log').read_text(errors='replace')
        # A moving ship may own the ray before the body. Require a real debit on the
        # other player before their first attack, regardless of which ledger resolved it.
        first=log.split('PHASER shot #2')[0]
        assert "PHASER shot #1 PISTOL STANDARD 6 EU" in first
        assert re.search(r'PERSONNEL minecraft:player d847e950-327a-3e02-a4ee-6e52f927c100 took 6 EU'
                         r' .*health 20.0 -> 1[0-9]\.',first), "Missing AegisLens damage"
    if aboard or eva:
        if aboard:
            if re.search(r'PS_RACK .* last=',log): rack(log)
            else: print("Legacy take without the six-slot rack check")
            speeds=re.findall(r'kinematicsOf: ([0-9.]+) m/s',log)
            assert len(speeds)>=2 and min(map(float,speeds))>0.5, speeds
            for name in ('client','observer'):
                text=(run/(name+'.log')).read_text(errors='replace')
                ticks=[int(t) for t in re.findall(r'DECK true (\d+) ',text)]
                assert ticks and max(ticks)>=600 and min(ticks)<50 and 'DECK false' not in text
                user = 'AegisPilot' if name=='client' else 'AegisLens'
                initial = re.search(r'MOVING STAGED '+user+r' at ModelPoint\[x=([^,]+), y=([^,]+), z=([^\]]+)',log)
                anchor = tuple(map(float,initial.groups()))
                for t,x,y,z in re.findall(r'DECK true (\d+) .*?feetX=([^,]+), feetY=([^,]+), feetZ=([^,]+),',text):
                    # Check staging through the last pre-fire sample. Tick 428's
                    # penetrating hit can physically knock the wearer out of position.
                    if 100<=int(t)<428:
                        assert math.dist(anchor,tuple(map(float,(x,y,z))))<1.0,(name,t,anchor,x,y,z)
                assert 'PS DONE' in text
            assert re.search(r'WEARER 6\d+ RECHARGING', (run/'client.log').read_text(errors='replace'))
        print('Confirmed shield contacts in space',run)
        return
    assert 'Summoned new Arrow' in log
    arrow = log.split("Summoned new Arrow")[-1]
    assert "PS01 absorbed=" in arrow.split("Summoned new Primed TNT")[0], "Missing arrow contact"
    assert "Summoned new Primed TNT" in arrow and "PS01 absorbed=" in arrow.split("Summoned new Primed TNT")[-1], "Missing TNT contact"
    assert log.count("PS01 absorbed=8 ")>=3 and "PS01 absorbed=44 " in log, "Missing beam or torpedo"
    print('Confirmed field contacts and collapse',run)

if __name__=='__main__':
    import sys
    scene=sys.argv[2]
    if scene=='warp':
        crossing(Path(sys.argv[1]))
        sys.exit(0)
    if scene=='course':
        movement(Path(sys.argv[1]))
        sys.exit(0)
    if scene=='cloak':
        concealment(Path(sys.argv[1]))
        sys.exit(0)
    if scene=='transport':
        transfer(Path(sys.argv[1]))
        sys.exit(0)
    check(Path(sys.argv[1]),scene in ('endeavour','endeavour5','turn'),scene=='eva',scene in ('endeavour5','reverse'),
          scene if scene in ('beam','nullstar','array','spinal','flak','launcher') else None)
    if scene=='turn': turning(Path(sys.argv[1]))
