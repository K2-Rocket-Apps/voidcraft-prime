"""Summarize one or more ships.py work directories. No contact is distinct from a zero-damage impact."""
import csv
from pathlib import Path
import re
import sys

out = csv.writer(sys.stdout, lineterminator='\n')
out.writerow('ship mode outcomes damaged removed shield field armor components disconnected max_depth queue_peak '
             'refused ticks tick_mean_ms tick_peak_ms over_50_ms final_fps peak_damaged_s peak_removed_s payload_bytes'.split())
modes = ['Penetrator', 'Scatter', 'HeavyBeam', 'SuperTorpedo']
for folder in sys.argv[1:]:
    log = (Path(folder)/'client.log').read_text(errors='replace')
    log = log.split('AX ABOARD')[0]
    spans = re.findall(r'AXBENCH END (\w+) (\d) ticks=(\d+) ms=([\d.]+) peak=([\d.]+) slow=(\d+) fps=(\d+)', log)
    assert len(spans) == 4, folder
    for ship, mode, n, mean, peak, slow, fps in spans:
        hits = [dict(re.findall(r'(\w+)=(\w+)', row)) for row in re.findall(r'AXSHIP target=\d+ mode='+mode+r' .*', log)]
        section=log.split('AXBENCH START '+ship+' '+mode,1)[1].split('AXBENCH END',1)[0]
        windows=[dict(re.findall(r'(\w+)=(\d+)',row)) for row in re.findall(r'AXMETRIC .*',section)]
        rates=[max((int(w[k]) for w in windows),default=0) for k in ['damaged_s','destroyed_s']]
        payload=sum(int(w['payloadBytes']) for w in windows)
        sums = [sum(int(h[k]) for h in hits) for k in ['damaged','removed','shield','field','armor','components']]
        maxima = [max((int(h[k]) for h in hits),default=0) for k in ['depth','queue']]
        flags = [sum(h[k]=='true' for h in hits) for k in ['split','refused']]
        out.writerow([ship,modes[int(mode)],len(hits),*sums,flags[0],*maxima,flags[1],n,round(float(mean),2),
                      round(float(peak),2),slow,fps,*rates,payload])
