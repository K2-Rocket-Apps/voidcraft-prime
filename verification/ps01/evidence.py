"""Verify the recorded server and two rendered clients, including previously captured runs."""
import re
from pathlib import Path

def check(run,aboard,eva,reverse):
    log=(run/'server.log').read_text(errors='replace')
    assert 'Encountered an unexpected exception' not in log,run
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
            speeds=re.findall(r'kinematicsOf: ([0-9.]+) m/s',log)
            assert len(speeds)>=2 and min(map(float,speeds))>0.5, speeds
            for name in ('client','observer'):
                text=(run/(name+'.log')).read_text(errors='replace')
                ticks=[int(t) for t in re.findall(r'DECK true (\d+) ',text)]
                assert ticks and max(ticks)>=600 and min(ticks)<50 and 'DECK false' not in text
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
    check(Path(sys.argv[1]),scene in ('endeavour','endeavour5'),scene=='eva',scene in ('endeavour5','reverse'))
