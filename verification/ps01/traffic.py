"""Summarize per-connection Voidcraft framed packet rates from the PS-01 fixture.

Input rows contain holder count, combat, connection, channel group, elapsed
seconds, packet count, byte count and one byte count per complete second.
The mean includes the partial final second. Percentiles omit that fraction.
"""
import csv
from pathlib import Path
import sys


def summarize(source, target):
    groups = {}
    with source.open(newline='') as data:
        for row in csv.reader(data):
            count, combat, name, channel, elapsed, packets, size, *intervals = row
            elapsed, packets, size = float(elapsed), int(packets), int(size)
            bins = list(map(int, intervals))
            assert len(bins) == int(elapsed) and bins and sum(bins) <= size
            assert combat in ('True', 'False') and channel in ('aegis', 'voidcraft')
            group = groups.setdefault((int(count), combat, channel), {})
            assert name not in group and (combat == 'False' or packets >= 24)
            group[name] = (size / elapsed, packets / elapsed, bins)
    assert len(groups) == 16
    with target.open('w', newline='') as out:
        writer = csv.writer(out)
        writer.writerow(['holders', 'combat', 'channel', 'max_mean_Bps', 'max_p95_Bps',
                         'max_1s_bytes', 'max_mean_packets_per_s'])
        for n in (1, 10, 25, 50):
            for combat in ('False', 'True'):
                for kind in ('aegis', 'voidcraft'):
                    group = groups[n, combat, kind]
                    assert len(group) == n
                    rates, frequencies, bins = zip(*group.values())
                    p95 = max(sorted(b)[int(0.95 * len(b))] for b in bins)
                    peak = max(map(max, bins))
                    writer.writerow([n, combat, kind, round(max(rates), 2), p95, peak,
                                     round(max(frequencies), 2)])


if __name__ == '__main__':
    summarize(Path(sys.argv[1]), Path(sys.argv[2]))
