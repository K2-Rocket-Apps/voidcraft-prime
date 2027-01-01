"""Verify the recorded server and two rendered clients, including previously captured runs."""
import re,math
from pathlib import Path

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

def check(run,aboard,eva,reverse,battery=None):
    log=(run/'server.log').read_text(errors='replace')
    assert 'Encountered an unexpected exception' not in log,run
    if battery:
        assert 'PS_MOUNT ' in log and 'weapon/'+('nullstar' if battery=='nullstar' else 'beam')+'_mount' in log
        assert 'was APPLIED' in log and 'PS01 absorbed=' in log
        assert re.search(r'PS01 absorbed=60 .*remaining=0 .*state=(COLLAPSED|OVERHEATED)',log)
        assert 'WEARER 320 ACTIVE 60/60' in (run/'client.log').read_text(errors='replace')
        assert re.search(r"PERSONNEL .*health 20.0 -> 0.0 killed",log), "Missing body damage"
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
    check(Path(sys.argv[1]),scene in ('endeavour','endeavour5'),scene=='eva',scene in ('endeavour5','reverse'),
          scene if scene in ('beam','nullstar') else None)
