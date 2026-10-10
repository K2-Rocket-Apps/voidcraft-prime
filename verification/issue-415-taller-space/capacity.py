#!/usr/bin/env python3
"""What a taller voidcraft:space buys, as arithmetic over the framework's own constants (Issue #415).

Nothing here is measured: it is the largest block-built object each height can hold, how much of the placement
window a big object leaves, and how many chunk columns such an object needs resident against ADR-0109 D12's
ticket caps. Constants are quoted from the code: EDGE_MARGIN_METRES = 4 (SlabBand), ContentType.MAX_RADIUS_METRES
= 128 today, ticketedChunks default 512 and ceiling 2,048 (ADR-0109 D12), a chunk is 16 m.
"""
import math
import sys
import atexit

class _NoTrailingBlanks:
    """stdout without trailing blanks: the repository's whitespace check refuses them in a committed summary."""

    def __init__(self, out):
        self.out = out
        self.pending = ""

    def write(self, text):
        self.pending += text
        while "\n" in self.pending:
            line, self.pending = self.pending.split("\n", 1)
            self.out.write(line.rstrip() + "\n")
        return len(text)

    def flush(self):
        self.out.flush()

    def close(self):
        if self.pending:
            self.out.write(self.pending.rstrip() + "\n")
            self.pending = ""
        self.out.flush()


sys.stdout = _NoTrailingBlanks(sys.stdout)
atexit.register(sys.stdout.close)

MARGIN = 4
TICKETS_DEFAULT, TICKETS_CEILING = 512, 2048


def columns_for_radius(radius):
    """Chunk columns a ticket region covering an object's bounding square needs (the footprint it must keep)."""
    edge = math.ceil(2 * radius / 16) + 1  # the square of chunks that contains the sphere's bounding square
    return edge * edge


def radius_for_columns(columns):
    edge = int(math.isqrt(columns))
    return ((edge - 1) * 16) // 2


def row(label, height):
    sections = height // 16
    max_radius = (height - 2 * MARGIN) // 2
    return (label, height, sections, max_radius, height - (2 * 128 + 2 * MARGIN), height - (2 * 256 + 2 * MARGIN))


def main():
    print("bounding-square footprint, in chunk columns, of a block-built object of radius R:")
    for radius in (64, 128, 176, 188, 256, 352, 508):
        columns = columns_for_radius(radius)
        print("  R=%4d m: %5d columns  (%s the default 512, %s the ceiling 2,048)" % (
            radius, columns, "within" if columns <= TICKETS_DEFAULT else "over",
            "within" if columns <= TICKETS_CEILING else "over"))
    print("largest R whose footprint fits: default cap %d m, ceiling %d m" % (
        radius_for_columns(TICKETS_DEFAULT), radius_for_columns(TICKETS_CEILING)))
    print()
    print("%-12s %7s %9s %20s %26s %26s" % ("height", "m", "sections", "largest R it holds", "window left at R=128 (m)",
                                           "window left at R=256 (m)"))
    for label, height in (("384 (today)", 384), ("768", 768), ("1,024", 1024), ("2,096", 2096), ("4,064", 4064)):
        l, h, sections, max_radius, w128, w256 = row(label, height)
        print("%-12s %7d %9d %20d %26s %26s" % (l, h, sections, max_radius, w128 if w128 > 0 else "does not fit",
                                                w256 if w256 > 0 else "does not fit"))
    print()
    print("heightmap packing for each height (256 columns of ceil(log2(height + 1)) bits, values never span a long):")
    for height in (384, 448, 512, 768, 1024, 1536, 2047, 2048, 2096, 4064):
        bits = math.ceil(math.log2(height + 1))
        per_long = 64 // bits
        longs = -(-256 // per_long)
        print("  height %4d: %2d bits, %d per long, %2d longs" % (height, bits, per_long, longs))


if __name__ == "__main__":
    main()
