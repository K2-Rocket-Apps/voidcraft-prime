#!/usr/bin/env python3
"""Whether a ship still flies as she was recorded: MATCH, or everything that differs beyond the measured scatter.

    python3 scripts/ship-flight-compare.py <baseline.json> <recording.json>
    python3 scripts/ship-flight-compare.py <baseline folder> <recording folder>

Exits 0 when every ship matches, 1 when any differs, and 2 when a recording cannot be read or is missing, or when the
baseline has a ship in only one dimension.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import ship_flight as flight  # noqa: E402


def pairs(base, other):
    if not base.is_dir():
        return [(base, other)]
    names = sorted({path.name for folder in (base, other) for path in folder.glob("*.json")})
    if not names:
        raise flight.BadRecording(f"no recordings in {base} or {other}")
    return [(base / name, other / name) for name in names]


def main(arguments):
    if len(arguments) != 2:
        print(__doc__, file=sys.stderr)
        return 2
    worst = 0
    try:
        for base, other in pairs(*map(pathlib.Path, arguments)):
            try:
                ours = flight.load(base)
                for env in flight.ENVIRONMENTS.values():
                    if env not in ours["environments"]:
                        raise flight.BadRecording(f"{ours['ship']} was not recorded in {env}, so she cannot be judged")
                theirs = flight.load(other)
                found = flight.compare(ours, theirs)
            except flight.BadRecording as bad:
                print(f"UNUSABLE {bad}")
                worst = 2
                continue
            once = ", and the baseline flew her once" if flight.flown_once(ours) else ""
            apart = [" ".join(each) for each in flight.apart(ours, theirs)]
            unsaid = [" ".join(each) for each in flight.unsaid(ours)]
            once += f"; the baseline's own flights do not agree on: {', '.join(unsaid)}" if unsaid else ""
            once += f"; begun differently, so not compared: {', '.join(apart)}" if apart else ""
            if found:
                print(f"DIFFERS {ours['ship']}: {len(found)} beyond the measured scatter{once}")
                for difference in found:
                    print(f"  {difference}")
                worst = max(worst, 1)
            else:
                count = sum(1 for _ in flight.judged(ours, theirs))
                vague = [" ".join(each) for each in flight.too_scattered(ours)]
                print(f"MATCH {ours['ship']}: {count} measurements"
                      + (f", {len(vague)} too scattered to tell: {', '.join(vague)}" if vague else "") + once)
    except flight.BadRecording as bad:
        print(f"UNUSABLE {bad}")
        return 2
    return worst


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
