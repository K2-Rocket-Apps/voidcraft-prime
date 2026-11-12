#!/usr/bin/env python3
"""The command chairs' approved design (master plan section 6.2), as a box model: the one source of truth.

`verification/chair-concepts/concept_sheets.py` draws the concept sheets the owner approved from these boxes, and
`scripts/render-command-chairs.py` builds the shipped block models from the same boxes, so the chair in the game is
the chair that was approved.

Chair-local metres: x to the occupant's right, y up from the deck, z where the occupant looks. The chair's cell is
x and z in [-0.5, 0.5]; the two halves are y in [0, 1] and [1, 2]. A box is
(x0, y0, z0, x1, y1, z1, colour, emissive).
"""
import math

GUNMETAL = (52, 58, 66)
TITANIUM = (150, 158, 168)
CUSHION = (64, 67, 72)
DARK = (26, 28, 32)
STRAP = (36, 38, 44)
CYAN = (56, 225, 255)
AMBER = (255, 179, 71)


def box(x0, y0, z0, x1, y1, z1, colour, emissive=False):
    return (min(x0, x1), min(y0, y1), min(z0, z1), max(x0, x1), max(y0, y1), max(z0, z1), colour, emissive)


def mirrored(x0, y0, z0, x1, y1, z1, colour, emissive=False):
    return [box(x0, y0, z0, x1, y1, z1, colour, emissive), box(-x0, y0, z0, -x1, y1, z1, colour, emissive)]


def shared_chair():
    parts = []
    # Lower half: an octagonal plinth (two crossed slabs) with the projector floor ring.
    parts.append(box(-0.42, 0.00, -0.30, 0.42, 0.06, 0.30, GUNMETAL))
    parts.append(box(-0.30, 0.00, -0.42, 0.30, 0.06, 0.42, GUNMETAL))
    parts.append(box(-0.40, 0.060, -0.02, -0.36, 0.068, 0.02, CYAN, True))
    parts.append(box(0.36, 0.060, -0.02, 0.40, 0.068, 0.02, CYAN, True))
    parts.append(box(-0.02, 0.060, 0.36, 0.02, 0.068, 0.40, CYAN, True))
    parts.append(box(-0.02, 0.060, -0.40, 0.02, 0.068, -0.36, CYAN, True))
    for angle in range(0, 360, 30):
        a = math.radians(angle)
        cx, cz = 0.37 * math.cos(a), 0.37 * math.sin(a)
        parts.append(box(cx - 0.025, 0.060, cz - 0.025, cx + 0.025, 0.066, cz + 0.025, CYAN, True))
    # The swivel column and its hydraulic collar.
    parts.append(box(-0.09, 0.06, -0.09, 0.09, 0.31, 0.09, GUNMETAL))
    parts.append(box(-0.12, 0.17, -0.12, 0.12, 0.22, 0.12, TITANIUM))
    # The seat pan: shell, quilted cushion, side bolsters, and a waterfall front edge.
    parts.append(box(-0.30, 0.31, -0.28, 0.30, 0.38, 0.27, GUNMETAL))
    parts.append(box(-0.25, 0.38, -0.25, 0.25, 0.45, 0.24, CUSHION))
    parts.extend(mirrored(-0.30, 0.38, -0.26, -0.25, 0.49, 0.24, CUSHION))
    parts.append(box(-0.25, 0.33, 0.24, 0.25, 0.44, 0.30, CUSHION))
    # The footrest bar and its struts.
    parts.append(box(-0.22, 0.10, 0.36, 0.22, 0.13, 0.39, TITANIUM))
    parts.extend(mirrored(-0.20, 0.13, 0.27, -0.17, 0.33, 0.37, TITANIUM))
    # Armrests sweeping forward, on struts, ending in pads angled to the sitter.
    parts.extend(mirrored(-0.45, 0.49, -0.20, -0.33, 0.56, 0.30, GUNMETAL))
    parts.extend(mirrored(-0.42, 0.31, -0.12, -0.36, 0.49, -0.04, GUNMETAL))
    parts.extend(mirrored(-0.47, 0.54, 0.22, -0.31, 0.60, 0.42, TITANIUM))
    parts.extend(mirrored(-0.455, 0.56, -0.18, -0.45, 0.58, 0.20, CYAN, True))
    # Upper half: the tall tapered backrest, three lumbar bands, side wings and the trim band.
    parts.append(box(-0.30, 0.45, -0.31, 0.30, 1.40, -0.20, GUNMETAL))
    for y0, y1 in ((0.50, 0.68), (0.72, 0.90), (0.94, 1.12), (1.16, 1.34)):
        parts.append(box(-0.25, y0, -0.20, 0.25, y1, -0.16, CUSHION))
    parts.extend(mirrored(-0.34, 0.70, -0.31, -0.29, 1.32, -0.12, GUNMETAL))
    parts.append(box(-0.31, 1.38, -0.32, 0.31, 1.41, -0.19, TITANIUM))
    parts.extend(mirrored(-0.345, 0.74, -0.15, -0.34, 1.28, -0.13, CYAN, True))
    # Harness straps over the shoulders.
    parts.extend(mirrored(-0.16, 0.80, -0.16, -0.12, 1.36, -0.155, STRAP))
    # The winged headrest and the two emitter crown lenses at its corners.
    parts.append(box(-0.20, 1.42, -0.29, 0.20, 1.60, -0.18, CUSHION))
    parts.extend(mirrored(-0.25, 1.40, -0.31, -0.20, 1.62, -0.14, GUNMETAL))
    parts.extend(mirrored(-0.31, 1.50, -0.20, -0.25, 1.57, -0.13, CYAN, True))
    # The rear spine with cooling vents and a conduit, for the crew behind.
    parts.append(box(-0.07, 0.50, -0.37, 0.07, 1.36, -0.31, TITANIUM))
    for y in (0.62, 0.74, 0.86, 0.98, 1.10):
        parts.append(box(-0.05, y, -0.375, 0.05, y + 0.04, -0.37, DARK))
    parts.append(box(0.10, 0.40, -0.36, 0.14, 1.30, -0.32, DARK))
    return parts


def conn_seat():
    parts = shared_chair()
    # Flight stick on the right pad, throttle grip on the left.
    parts.append(box(0.37, 0.60, 0.30, 0.41, 0.76, 0.34, DARK))
    parts.append(box(0.355, 0.75, 0.28, 0.425, 0.82, 0.36, DARK))
    parts.append(box(0.385, 0.815, 0.31, 0.40, 0.825, 0.33, AMBER, True))
    parts.append(box(-0.43, 0.60, 0.26, -0.35, 0.66, 0.40, DARK))
    parts.append(box(-0.42, 0.66, 0.30, -0.36, 0.73, 0.38, DARK))
    return parts


def command_chair():
    parts = shared_chair()
    # Two keypads and a small status screen on each arm.
    for side in (-1, 1):
        parts.append(box(side * 0.44, 0.600, 0.26, side * 0.34, 0.606, 0.34, AMBER, True))
        parts.append(box(side * 0.44, 0.600, 0.35, side * 0.34, 0.606, 0.40, AMBER, True))
        parts.append(box(side * 0.45, 0.60, 0.20, side * 0.33, 0.68, 0.23, CYAN, True))
    return parts
