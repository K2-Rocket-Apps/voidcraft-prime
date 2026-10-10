#!/usr/bin/env python3
"""Cut the pre-change world down to a committable fixture (Issue #415).

The world upgrade_experiment.py builds on the shipped 384 m dimension is 12 MB, almost all of it void chunks the
server wrote because it had them loaded (the ring round a force-loaded block, and the overworld's spawn). Those
chunks are empty and are generated identically on demand, so they carry no information. This keeps:

  level.dat, data/vs_ship_data.dat, voidcraft/*                    the world's identity and Valkyrien Skies' ships
  dimensions/voidcraft/space/{data,entities}                       the forced-chunk list and the entities
  dimensions/voidcraft/space/region/*                              only the chunks that hold something, plus the
                                                                   Valkyrien Skies shipyard chunks

and drops the overworld's region files, DIM1, DIM-1, session.lock and level.dat_old. The fixture is then run on
the shipped jar by fixture_check.py, which requires every observation to equal the untrimmed world's.

Usage: trim_fixture.py <pristine world> <destination dir>
"""
import os
import shutil
import struct
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import region  # noqa: E402

KEEP_NEAR = [(x, z) for x in range(-1, 5) for z in range(-1, 5)]


def trim_region(source, destination, keep_all):
    """Rewrite a region file with only the chunks worth keeping, packed from sector 2."""
    entries = {}
    with open(source, "rb") as handle:
        header = handle.read(8192)
        if len(header) < 8192:
            return 0
        rx, rz = region.region_coords(source)
        for index in range(1024):
            entry = struct.unpack_from(">I", header, index * 4)[0]
            offset, sectors = entry >> 8, entry & 0xFF
            if offset == 0:
                continue
            cx, cz = rx * 32 + index % 32, rz * 32 + index // 32
            if not keep_all and (cx, cz) not in KEEP_NEAR:
                continue
            handle.seek(offset * 4096)
            raw = handle.read(sectors * 4096)
            stamp = header[4096 + index * 4:4096 + index * 4 + 4]
            entries[index] = (raw, stamp)
    if not entries:
        return 0
    out_header = bytearray(8192)
    body = bytearray()
    sector = 2
    for index in sorted(entries):
        raw, stamp = entries[index]
        length = struct.unpack_from(">I", raw, 0)[0] + 4
        padded = raw[:length] + b"\0" * (-length % 4096)
        struct.pack_into(">I", out_header, index * 4, (sector << 8) | (len(padded) // 4096))
        out_header[4096 + index * 4:4096 + index * 4 + 4] = stamp
        body += padded
        sector += len(padded) // 4096
    with open(destination, "wb") as handle:
        handle.write(out_header)
        handle.write(body)
    return len(entries)


def main():
    source, destination = sys.argv[1], sys.argv[2]
    shutil.rmtree(destination, ignore_errors=True)
    world = os.path.join(destination, "world")
    for relative in ("level.dat", "data/vs_ship_data.dat", "voidcraft/space.dat", "voidcraft/space-objects.dat",
                     "voidcraft/ship-identity.bin", "voidcraft/shields/ship-1.dat",
                     "dimensions/voidcraft/space/data/chunks.dat", "dimensions/voidcraft/space/data/raids.dat",
                     "dimensions/voidcraft/space/entities/r.0.0.mca", "data/raids.dat"):
        target = os.path.join(world, relative)
        os.makedirs(os.path.dirname(target), exist_ok=True)
        shutil.copy(os.path.join(source, relative), target)
    kept = {}
    region_source = os.path.join(source, "dimensions", "voidcraft", "space", "region")
    region_destination = os.path.join(world, "dimensions", "voidcraft", "space", "region")
    os.makedirs(region_destination)
    for name in sorted(os.listdir(region_source)):
        rx, rz = region.region_coords(name)
        shipyard = abs(rx) > 1000 or abs(rz) > 1000
        kept[name] = trim_region(os.path.join(region_source, name), os.path.join(region_destination, name), shipyard)
        if kept[name] == 0:
            os.remove(os.path.join(region_destination, name))
    total = sum(os.path.getsize(os.path.join(dp, f)) for dp, _, fs in os.walk(destination) for f in fs)
    print("kept chunks per region file:", kept)
    print("fixture size: %d bytes in %d files" % (total, sum(len(fs) for _, _, fs in os.walk(destination))))


if __name__ == "__main__":
    main()
