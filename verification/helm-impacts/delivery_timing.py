"""Measure a single Minecraft integrated flight in the shared JVM nanoTime clock.

Client submission is an upper bound on CPU-side draw latency. It cannot
certify display time or measure transit between different machines.
"""
import sys
from typing import NamedTuple


class Sample(NamedTuple):
    step: int
    transit: int
    queue: int
    apply: int
    wait: int
    mesh: int
    scene: int
    draw: int


class Report(NamedTuple):
    sent: int
    received: int
    main: list[Sample]


def timings(lines):
    sent = {}
    received = {}
    main = []
    for line in lines:
        if 'VCSENDTIME ' in line:
            step, start = map(int, line.partition('VCSENDTIME ')[2].split())
            if sent and (step <= next(reversed(sent)) or start < sent[next(reversed(sent))]):
                raise ValueError('out of order send')
            sent[step] = start
        elif 'VCRECEIVE ' in line:
            step, net, begin, end = map(int, line.partition('VCRECEIVE ')[2].split())
            if step not in sent or not sent[step] <= net <= begin <= end:
                raise ValueError('inconsistent receive')
            if received and step <= next(reversed(received)):
                raise ValueError('out of order receive')
            received[step] = (sent[step], net, begin, end)
        elif 'VCRENDERTIME ' in line:
            kind, *fields = line.partition('VCRENDERTIME ')[2].split()
            step, prepare, ready, draw, finish = map(int, fields)
            if (step not in received or step != next(reversed(received))
                    or not received[step][-1] <= prepare <= ready <= draw <= finish):
                raise ValueError('inconsistent render')
            if kind == 'SECONDARY' or main and step == main[-1].step:
                continue
            if kind != 'MAIN':
                raise ValueError('unknown render pass')
            stamps = (*received[step], prepare, ready, draw, finish)
            main.append(Sample(step, *(b-a for a, b in zip(stamps, stamps[1:]))))
    if not main or list(sent)[:len(received)] != list(received):
        raise ValueError('missing packet or main submission')
    return Report(len(sent), len(received), main)


if __name__ == '__main__':
    with open(sys.argv[1]) as trace:
        report = timings(trace)
    print(report.sent, 'sent,', report.received, 'received,', len(report.main), 'unique main submissions')
    print(' '.join(Sample._fields), 'total (ms)')
    for step, *values in report.main:
        print(step, *(round(n / 1e6, 2) for n in [*values, sum(values)]))
