#!/usr/bin/env python3
"""The transporter's machinery (ADR-0152) as box models: the one source of truth for the shipped block models of
`voidcraft:transporter_core` (and `_light`, `_capital`), `voidcraft:transporter_pad`, `voidcraft:transporter_emitter`,
`voidcraft:pattern_buffer` (and `_capital`), `voidcraft:brig_receiver`, `voidcraft:transporter_inhibitor` (and
`_light`, `_capital`), `voidcraft:holo_projector` (and `_capital`) and `voidcraft:transport_beacon`.

`scripts/render-transporter-blocks.py` builds the Blockbench sources under art/blockbench/<block>/ from these boxes,
painting them with the computer blocks' materials and decals (`scripts/computer_design.py` documents both, and the
block-local pixel grid every box here is on), and `scripts/asset_pipeline.py export` turns them into the game's
models. Change the hardware here, never in the generated .bbmodel or .png.

Every model is authored facing north: the core's and buffer's front (the status lens strip, the state bar) is the
north face, and the emitter's lens looks north with its mounting plate against the south face; the blockstates turn
each to its `facing` (the emitter's `facing=down` puts the plate against the ceiling). The pad has no facing. The
inhibitor is wall-mounted: authored with its back plate against the south face and its grille looking north into the
room it protects.
"""
from computer_design import (AMBER, FRAME, GLOW, PANEL, RECESS, RUBBER, SCREEN, TRIM, box, decal)

# Quad budgets, between the bridge consoles' 96 and the computer core's 224. The renderer fails above them.
CORE_BUDGET = 224
PAD_BUDGET = 96
EMITTER_BUDGET = 160
BUFFER_BUDGET = 192


# ------------------------------------------------------------------------------------------------ the core

def _core(columns, plinth):
    """A waist-high cabinet: an armoured housing between two posts, a recessed glass column (or two) with its
    focusing coil, cable bundles at the base, the status lens strip on the front and heat-sink fins at the back."""
    floor = plinth + 2
    parts = [
        box(0, 0, 0, 16, plinth, 16, FRAME, decals={"north": [decal("slot", 2, 0.5, 14, plinth - 0.5)]}),
        box(0, plinth, 0, 2, 14, 16, FRAME, decals={"west": [decal("vent", 3, 2, 13, 14 - plinth - 2)]}),
        box(14, plinth, 0, 16, 14, 16, FRAME, decals={"east": [decal("vent", 3, 2, 13, 14 - plinth - 2)]}),
        box(0, 14, 0, 16, 16, 16, TRIM, decals={"up": [decal("grille", 2, 9, 14, 15)],
                                                "north": [decal("seam", 1, 1.5, 15, 2)]}),
        box(2, plinth, 10, 14, 14, 16, PANEL, faces={"north": RECESS},
            decals={"south": [decal("vent", 2, 2, 10, 14 - plinth - 3),
                              decal("screws", 0.5, 0.5, 11.5, 14 - plinth - 0.5)]}),
        box(2, plinth, 0, 14, floor, 10, PANEL,
            decals={"north": [decal("stripe", 2, 0.5, 9, 1.5), decal("led", 10, 0.5, 11, 1.5)],
                    "up": [decal("seam", 0, 9, 12, 10)]}),
        box(2, 12.5, 0, 14, 14, 2, TRIM),
        box(3, floor, 7, 5, floor + 2, 10, RUBBER),
        box(11, floor, 7, 13, floor + 2, 10, RUBBER),
    ]
    for x0, x1 in columns:
        parts.append(box(x0, floor, 4, x1, 12.5, 8, GLOW))
    low, high = columns[0][0] - 1, columns[-1][1] + 1
    for y in (floor + 2, 10):
        parts.append(box(low, y, 3, high, y + 1, 9, TRIM))
    return parts


def transporter_core_light():
    """The LIGHT core: one slim column."""
    return _core([(7, 9)], 2)


def transporter_core():
    """The STANDARD core: one column."""
    return _core([(6, 10)], 2)


def transporter_core_capital():
    """The CAPITAL core: twin columns on a heavier plinth."""
    return _core([(4, 7), (9, 12)], 3)


# ------------------------------------------------------------------------------------------------- the pad

def transporter_pad():
    """A full cube set flush into the deck: hull plate with a lit conduit band on its sides, and on top the emitter
    plate of petals round a central lens inside a thin raised lip."""
    band = [decal("stripe", 0, 10, 16, 11), decal("seam", 0, 4, 16, 5)]
    return [
        box(0, 0, 0, 16, 15, 16, PANEL, decals={"north": band, "east": band, "south": band, "west": band,
                                                "up": [decal("holo", 2, 2, 14, 14)]}),
        box(0, 15, 0, 16, 16, 1, TRIM),
        box(0, 15, 15, 16, 16, 16, TRIM),
        box(0, 15, 1, 1, 16, 15, TRIM),
        box(15, 15, 1, 16, 16, 15, TRIM),
    ]


# --------------------------------------------------------------------------------------------- the brig receiver

BRIG_BUDGET = 128


def brig_receiver():
    """Plan section 5.12: a floor pad with a raised frame round its lens and four corner posts, the anchors of the
    cage it raises over its prisoner. Hazard-striped sides set it apart from a transporter pad."""
    band = [decal("stripe", 0, 9, 16, 10, AMBER), decal("stripe", 0, 11, 16, 12, AMBER)]
    return [
        box(0, 0, 0, 16, 13, 16, PANEL, decals={"north": band, "east": band, "south": band, "west": band,
                                                "up": [decal("holo", 4, 4, 12, 12)]}),
        box(1, 13, 1, 15, 14, 3, TRIM),
        box(1, 13, 13, 15, 14, 15, TRIM),
        box(1, 13, 3, 3, 14, 13, TRIM),
        box(13, 13, 3, 15, 14, 13, TRIM),
        box(6, 13, 6, 10, 14, 10, GLOW),
        box(0, 13, 0, 1, 16, 1, FRAME),
        box(15, 13, 0, 16, 16, 1, FRAME),
        box(0, 13, 15, 1, 16, 16, FRAME),
        box(15, 13, 15, 16, 16, 16, FRAME),
    ]


# --------------------------------------------------------------------------------------------- the emitter

def transporter_emitter():
    """A plate hung from the ceiling: a mounting plate, a ring of eight focusing vanes and a dome lens looking down
    at the pad. Authored looking north; the plate and ring are the 6 px the block collides with."""
    parts = [
        box(0, 0, 12, 16, 16, 16, FRAME, decals={"north": [decal("screws", 1, 1, 15, 15)]}),
        box(3, 3, 10, 13, 13, 12, TRIM),
        box(5, 5, 7, 11, 11, 10, GLOW),
    ]
    for x0, y0, x1, y1 in ((7.5, 0.5, 8.5, 3), (7.5, 13, 8.5, 15.5), (0.5, 7.5, 3, 8.5), (13, 7.5, 15.5, 8.5),
                           (1.5, 1.5, 3, 3), (13, 1.5, 14.5, 3), (1.5, 13, 3, 14.5), (13, 13, 14.5, 14.5)):
        parts.append(box(x0, y0, 9, x1, y1, 12, TRIM))
    return parts


# --------------------------------------------------------------------------------------- the pattern buffer

def _buffer(tank, rods):
    """A vertical tank in a cage frame: smoked glass with light motes rising through it, banded, with coolant pipes
    and the state bar on the base's front."""
    low, high = tank
    rod_decals = [decal("rod", s, 1, s + 2, 11) for s in rods]
    return [
        box(0, 0, 0, 16, 2, 16, FRAME, decals={"north": [decal("stripe", 3, 0.5, 13, 1.5)]}),
        box(0, 14, 0, 16, 16, 16, FRAME, decals={"up": [decal("gland", 6, 6, 10, 10)],
                                                 "north": [decal("seam", 1, 0.5, 15, 1)]}),
        box(0, 2, 0, 2, 14, 2, FRAME),
        box(14, 2, 0, 16, 14, 2, FRAME),
        box(0, 2, 14, 2, 14, 16, FRAME),
        box(14, 2, 14, 16, 14, 16, FRAME),
        box(low, 2, low, high, 14, high, SCREEN,
            decals={side: rod_decals for side in ("north", "east", "south", "west")}),
        box(low - 0.5, 4, low - 0.5, high + 0.5, 5, high + 0.5, TRIM),
        box(low - 0.5, 11, low - 0.5, high + 0.5, 12, high + 0.5, TRIM),
        box(high + 0.5, 3, 7, 15, 4.5, 9, TRIM),
        box(1, 11.5, 7, low - 0.5, 13, 9, TRIM),
    ]


def pattern_buffer():
    """The STANDARD buffer: one rod of motes a face."""
    return _buffer((4, 12), (3,))


def pattern_buffer_capital():
    """The CAPITAL buffer: a wider tank, two rods of motes a face."""
    return _buffer((3, 13), (2.5, 5.5))


# ------------------------------------------------------------------------------------------- the inhibitor

INHIBITOR_BUDGET = 160


def _inhibitor(width, height, coil):
    """Plan section 5.8: a wall-mounted box with a lit grille and three vertical field coils in front of it. A back
    plate against the wall, the housing, the grille on its face, and three coils standing proud on the face in their
    own collars. `width` and `height` are the housing's, centred; `coil` is a coil's thickness."""
    x0, x1 = 8 - width / 2, 8 + width / 2
    y0, y1 = 8 - height / 2, 8 + height / 2
    parts = [
        box(x0 - 1, y0 - 1, 14, x1 + 1, y1 + 1, 16, FRAME, decals={"north": [decal("screws", 0.5, 0.5, width + 1.5,
                                                                                 height + 1.5)]}),
        box(x0, y0, 10, x1, y1, 14, PANEL, decals={"north": [decal("grille", 1, 2, width - 1, height - 2)],
                                                   "up": [decal("vent", 1, 1, width - 1, 3)],
                                                   "west": [decal("stripe", 0.5, 1, 3.5, 2, AMBER)],
                                                   "east": [decal("stripe", 0.5, 1, 3.5, 2, AMBER)]}),
        box(x0, y1 - 1.5, 9.5, x1, y1, 10, TRIM, decals={"north": [decal("led", width - 2, 0.25, width - 1, 1.25)]}),
    ]
    step = width / 4
    for index in range(3):
        cx = x0 + step * (index + 1)
        parts.append(box(cx - coil / 2, y0 + 1, 10 - coil, cx + coil / 2, y1 - 2, 10, GLOW))
        for y in (y0 + 0.5, y1 - 2.5):
            parts.append(box(cx - coil / 2 - 0.5, y, 10 - coil - 0.5, cx + coil / 2 + 0.5, y + 1, 10, TRIM))
    return parts


def transporter_inhibitor_light():
    """The LIGHT inhibitor: a small box, slim coils. It protects its own room only."""
    return _inhibitor(8, 8, 1)


def transporter_inhibitor():
    """The STANDARD inhibitor: it protects its room and the rooms beside it."""
    return _inhibitor(10, 12, 1)


def transporter_inhibitor_capital():
    """The CAPITAL inhibitor: a tall box with heavy coils; it protects two rooms beyond its own."""
    return _inhibitor(12, 14, 2)


# ---------------------------------------------------------------------------------- the holographic projector

PROJECTOR_BUDGET = 192


def _projector(rim, posts):
    """Plan section 5.7: a round pedestal table (stepped boxes, as near round as a box model goes), a brushed-steel
    rim round a glass top with a lattice of emitter pixels, a light ring under the rim, and four focusing posts at
    the corners. The hologram floats in the three cells above it."""
    inset = 8 - rim
    parts = [
        box(5, 0, 5, 11, 2, 11, FRAME, decals={"north": [decal("slot", 0.5, 0.5, 5.5, 1.5)]}),
        box(6.5, 2, 6.5, 9.5, 9, 9.5, PANEL, decals={"north": [decal("stripe", 0.5, 1, 2.5, 6)]}),
        box(inset + 1, 9, inset + 1, 16 - inset - 1, 10, 16 - inset - 1, GLOW),
        box(inset, 10, inset + 1, 16 - inset, 12, 16 - inset - 1, TRIM),
        box(inset + 1, 10, inset, 16 - inset - 1, 12, inset + 1, TRIM),
        box(inset + 1, 10, 16 - inset - 1, 16 - inset - 1, 12, 16 - inset, TRIM),
        box(inset + 1, 12, inset + 1, 16 - inset - 1, 12.5, 16 - inset - 1, SCREEN,
            decals={"up": [decal("holo", 0.5, 0.5, 14 - 2 * inset - 0.5, 14 - 2 * inset - 0.5)]}),
    ]
    for x, z in ((inset, inset), (16 - inset - posts, inset), (inset, 16 - inset - posts),
                 (16 - inset - posts, 16 - inset - posts)):
        parts.append(box(x, 12, z, x + posts, 15, z + posts, FRAME))
        parts.append(box(x, 15, z, x + posts, 15.5, z + posts, GLOW))
    return parts


def holo_projector():
    """The STANDARD table: a 12 px top, its hologram 3 by 3 by 2 cells."""
    return _projector(6, 1.5)


def holo_projector_capital():
    """The CAPITAL table: the full 16 px top and heavier posts, its hologram 3 by 3 by 3 cells at a finer LOD."""
    return _projector(8, 2)


# ------------------------------------------------------------------------------------------ the transport beacon

BEACON_BUDGET = 160


def transport_beacon():
    """Plan section 5.9: a knee-high tripod of three splayed legs braced to a hub, a mast, and the status light on
    top. The antenna head that turns over it while it transmits is drawn by its renderer, not baked here. Its light is
    the look: grey offline, green transmitting, amber on a low cell, red damaged."""
    parts = [
        box(5, 0, 5, 11, 1, 11, FRAME, decals={"up": [decal("screws", 0.5, 0.5, 5.5, 5.5)]}),
        box(6, 5, 6, 10, 8, 10, PANEL, decals={"north": [decal("stripe", 0.5, 1, 3.5, 2)]}),
        box(7.5, 8, 7.5, 8.5, 11, 8.5, TRIM),
        box(7, 11, 7, 9, 12, 9, GLOW),
    ]
    for x0, z0 in ((2, 2), (13, 2), (7.5, 13)):
        parts.append(box(x0, 0, z0, x0 + 1, 6, z0 + 1, RUBBER if x0 == 7.5 else FRAME))
    parts.append(box(3, 5, 2, 13, 5.5, 3, TRIM))
    parts.append(box(2, 5, 3, 3, 5.5, 13, TRIM))
    parts.append(box(13, 5, 3, 14, 5.5, 13, TRIM))
    return parts
