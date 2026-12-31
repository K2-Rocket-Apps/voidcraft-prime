#!/usr/bin/env python3
"""Whether a ship still flies as she was recorded: MATCH, or everything that differs beyond the measured scatter.

    python3 scripts/ship-flight-compare.py <baseline.json> <recording.json>
    python3 scripts/ship-flight-compare.py <baseline folder> <recording folder>
    python3 scripts/ship-flight-compare.py <baseline folder> <recording folder> --ships endeavour halcyon

Exits 0 when every ship matches, 1 when any differs, and 2 when a recording cannot be read or is missing, when it was
flown on other code than this checkout's commit, or when the baseline has a ship in only one dimension.
"""
import argparse
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
import ship_flight as flight  # noqa: E402


def pairs(base, other, ships):
    if not base.is_dir():
        return [(base, other)]
    names = [f"{ship}.json" for ship in ships or ()] or sorted(
        {path.name for folder in (base, other) for path in folder.glob("*.json")})
    if not names:
        raise flight.BadRecording(f"no recordings in {base} or {other}")
    return [(base / name, other / name) for name in names]


def main(arguments):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("baseline", type=pathlib.Path)
    parser.add_argument("recording", type=pathlib.Path)
    parser.add_argument("--ships", nargs="+", help="of two folders, only these; without it every ship of either")
    parser.add_argument("--any-code", action="store_true", help="judge a recording of other code than this checkout's")
    options = parser.parse_args(arguments)
    worst = 0
    try:
        here = None if options.any_code else flight.code_of(ROOT)
        for base, other in pairs(options.baseline, options.recording, options.ships):
            try:
                ours = flight.load(base)
                for env in flight.ENVIRONMENTS.values():
                    if env not in ours["environments"]:
                        raise flight.BadRecording(f"{ours['ship']} was not recorded in {env}, so she cannot be judged")
                theirs = flight.load(other)
                if here and not flight.same_code(theirs["modules"], here):
                    raise flight.BadRecording(
                        f"{theirs['ship']} was flown on code {theirs['modules'][:12]}, and this checkout is"
                        f" {here[:12]}: fly her again, or say --any-code")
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
            sides = [f"on commit {made['commit'][:9]}, code {made['modules'][:12]}" for made in (theirs, ours)]
            print(f"  flown {sides[0]}; the baseline {sides[1]}")
    except flight.BadRecording as bad:
        print(f"UNUSABLE {bad}")
        return 2
    return worst


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
