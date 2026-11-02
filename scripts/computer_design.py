#!/usr/bin/env python3
"""The ship computer's two blocks and the Automation Console (ADR-0147), as a box model: the one source of truth for
their shipped block models.

`scripts/render-computer-blocks.py` builds the Blockbench sources under art/blockbench/computer_core/,
art/blockbench/computer_station/ and art/blockbench/automation_console/ from these boxes, paints every face from the materials and decals named here, and
`scripts/asset_pipeline.py export` turns those sources into the game's models. Change the hardware here, never in the
generated .bbmodel or .png.

Block-local model pixels, 16 to a block: x from west (0) to east (16), y up from the floor, z from the front (0, the
north face, which looks at whoever placed the block) to the back (16). Every model here is authored facing north, as
every block model is; the blockstate turns it to its `facing`. Every coordinate is on the half-pixel grid, because the
textures carry two texels to a model pixel and a face edge must fall on a texel edge.

A box is (x0, y0, z0, x1, y1, z1, material, faces, decals): `faces` maps a direction to the material that face wears
instead of the box's own, and `decals` maps a direction to the features painted on that face. A decal's rectangle is
in the face's own pixels as a viewer outside the block sees it: s from the viewer's left edge of the face, t from its
top edge (for an `up` face, the top edge is the north one).
"""
from collections import namedtuple

# ------------------------------------------------------------------------------------------------- materials

# The palette is the command chairs' (scripts/chair_design.py) and the bridge consoles' (art/bridge-kit): gunmetal
# structure, brushed titanium trim, the consoles' light panel metal, near-black recesses, and the hologram cyan.
FRAME = "frame"        # brushed gunmetal structure: posts, rails, desk
TRIM = "trim"          # brushed titanium: handles, bezels, louvres, collars
PANEL = "panel"        # the consoles' light panel metal: side and rear panels
RECESS = "recess"      # near-black interior seen through the bay and the vents
BLADE = "blade"        # black anodised faceplate of a server blade
RUBBER = "rubber"      # cable jacket and connector bodies
SCREEN = "screen"      # smoked display glass
KEYCAP = "keycap"      # a row of keys, seen from above
GLOW = "glow"          # the emissive accent: cyan on the core; on the station the alert level's colour

# Lamp colours a decal may name. "glow" is the emissive accent above; the others are fixed status colours.
GREEN, AMBER, RED, WHITE = "green", "amber", "red", "white"

Box = namedtuple("Box", "x0 y0 z0 x1 y1 z1 material faces decals")
Decal = namedtuple("Decal", "kind s0 t0 s1 t1 colour")


def box(x0, y0, z0, x1, y1, z1, material, faces=None, decals=None):
    return Box(min(x0, x1), min(y0, y1), min(z0, z1), max(x0, x1), max(y0, y1), max(z0, z1), material,
               dict(faces or {}), {direction: tuple(items) for direction, items in (decals or {}).items()})


def decal(kind, s0, t0, s1, t1, colour=None):
    return Decal(kind, s0, t0, s1, t1, colour)


# Decal kinds, painted by scripts/render-computer-blocks.py:
#   led        a status lamp: a lit dot in `colour` with a dark rim
#   slot       a narrow dark cut with a lit lower lip (a drive slot, a vent slot)
#   holes      a column of square rack-unit holes
#   grille     a perforated mesh
#   caddy      a drive caddy: a faceplate with a grip line and an activity lamp (`colour`) at its foot
#   seam       a one-texel panel line
#   screws     four screw heads at the rectangle's corners
#   fan        a round fan grille with its hub
#   port       a socket: a dark hole in a titanium ring
#   rod        a data rod: a bright core line with darker cells along it, in `colour`
#   halo       the light a glowing part throws on the wall behind it, in `colour`, brightest at its middle
#   vent       an intake: lit slats and dark slits across the rectangle's longer side
#   gland      a cable gland seen from above: a nut round a black cable
#   holo       a hologram: Lumen's ring on a faint scanned field, in `colour`
#   terminal   the station's display: a frame, a title bar, lines of text and Lumen's ring, in `colour`
#   keys       a row of keycaps with a legend in `colour`
#   stripe     a solid band in `colour`

# The pipeline's own limit is 512 quads a model; these are the budgets the blocks are drawn to, between the bridge
# consoles' 96 and a command chair's 303. The renderer fails when culling leaves more than this.
CORE_BUDGET = 224
STATION_BUDGET = 192


# -------------------------------------------------------------------------------------------- the computer core

def _blade_handles(parts, y0, y1):
    """Two ejector handles standing proud of a unit's faceplate, one at each end."""
    for x in (3.0, 12.5):
        parts.append(box(x, y0 + 0.5, 0.0, x + 0.5, y1 - 0.5, 0.5, TRIM))


def _side_panel(parts, x0, x1):
    """One side of the rack: a panel standing half a pixel behind the posts, with a louvred vent window."""
    outer = "west" if x0 < 8 else "east"
    parts.append(box(x0, 2.5, 2, x1, 4.5, 14, PANEL, decals={outer: [decal("screws", 0.5, 0.5, 11.5, 1.5)]}))
    parts.append(box(x0, 12, 2, x1, 14, 14, PANEL, decals={outer: [decal("seam", 0.5, 1, 11.5, 1.5),
                                                                    decal("screws", 0.5, 0.25, 11.5, 0.75)]}))
    parts.append(box(x0, 4.5, 2, x1, 12, 4, PANEL))
    parts.append(box(x0, 4.5, 12, x1, 12, 14, PANEL))
    for y in (5, 6, 7, 8, 9, 10, 11):
        parts.append(box(x0, y, 4, x1, y + 0.5, 12, TRIM))


# The bay, from the floor of the rack up: (y0, y1) of the storage array, the compute node and the core window.
STORAGE = (3.0, 6.0)
NODE = (6.5, 8.5)
CORE_WINDOW = (9.0, 14.0)
RODS = (4.5, 6.5, 8.5, 10.5)   # the west edge of each data rod in the core window, one pixel wide


def _bay_wall():
    """The chassis face behind the bay, in its own face pixels (s = 15 - x, t = 14 - y): the core's light behind
    the window, and the light that leaks out between the units."""
    low, high = CORE_WINDOW
    items = [decal("halo", 15 - 12.5, 14 - (high - 0.5), 15 - 3.5, 14 - (low + 0.5), GLOW)]
    for low, high in ((2.5, STORAGE[0]), (STORAGE[1], NODE[0]), (NODE[1], CORE_WINDOW[0])):
        items.append(decal("stripe", 15 - 13.5, 14 - high, 15 - 2.5, 14 - low, GLOW))
    return items


def computer_core():
    """A one-block starship mainframe: a rack on levelling feet, posts at its corners, louvred side panels, a storage
    array and a compute node racked in a recessed bay between two light rails, the core window above them with its
    glowing data rods, cable glands on its roof, and fans and cable runs at its back."""
    parts = []
    # Levelling feet under the posts and a dark plinth between them: the rack stands on the deck.
    for x in (0.5, 13.0):
        for z in (0.5, 13.0):
            parts.append(box(x, 0, z, x + 2.5, 1, z + 2.5, FRAME))
    parts.append(box(3, 0, 3, 13, 1, 13, RECESS))
    # The rack floor, with an intake slot row across its front.
    parts.append(box(0, 1, 0, 16, 2.5, 16, FRAME, decals={
        "north": [decal("slot", 3, 0.5, 6.5, 1), decal("slot", 9.5, 0.5, 13, 1), decal("led", 7.5, 0.5, 8.5, 1, GREEN)],
    }))
    # Four corner posts with their outer corner chamfered, standing half a pixel proud of the roof; the front pair
    # carries the rack-unit holes beside the bay.
    for x0, x1, cx0, cx1, holes in ((0.5, 2, 0, 0.5, (0, 1)), (14, 15.5, 15.5, 16, (0.5, 1.5))):
        parts.append(box(x0, 2.5, 0, x1, 15.5, 2, FRAME, decals={"north": [decal("holes", holes[0], 1, holes[1], 12)]}))
        parts.append(box(cx0, 2.5, 0.5, cx1, 15.5, 2, FRAME))
        parts.append(box(x0, 2.5, 14, x1, 15.5, 16, FRAME))
        parts.append(box(cx0, 2.5, 14, cx1, 15.5, 15.5, FRAME))
    # The roof frame, set between the posts: a status strip along its front, an exhaust grille on top.
    parts.append(box(0.5, 14, 0.5, 15.5, 15, 15.5, FRAME, decals={
        "north": [decal("led", 2.5, 0.5, 3, 1, GREEN), decal("led", 3.5, 0.5, 4, 1, GLOW), decal("led", 4.5, 0.5, 5, 1, GLOW),
                  decal("seam", 5.5, 0.5, 9.5, 1), decal("led", 12, 0.5, 12.5, 1, AMBER)],
        "up": [decal("grille", 2.5, 1.5, 12.5, 8.5), decal("screws", 2, 2, 13, 13)],
    }))
    # The chassis behind the bay, its vents and its back: the dark interior every opening looks into.
    parts.append(box(1, 2.5, 2, 15, 14, 14.5, RECESS, decals={"north": _bay_wall()}))
    _side_panel(parts, 0.5, 1.0)
    _side_panel(parts, 15.0, 15.5)
    # The back: two fans low down, the I/O row, and two cable runs rising from their sockets into the roof.
    parts.append(box(2, 2.5, 14.5, 14, 14, 15.5, PANEL, decals={"south": [
        decal("fan", 0.5, 6.5, 5.5, 11.5), decal("fan", 6.5, 6.5, 11.5, 11.5),
        decal("port", 2, 5, 4, 6.5), decal("port", 8, 5, 10, 6.5),
        decal("slot", 4.5, 3.5, 7.5, 4), decal("led", 5, 1.5, 5.5, 2, GREEN), decal("led", 6, 1.5, 6.5, 2, GLOW),
        decal("led", 7, 1.5, 7.5, 2, GLOW), decal("seam", 0, 0.5, 12, 1),
    ]}))
    for x in (4.5, 10.5):
        parts.append(box(x, 8.5, 15.5, x + 1, 14, 16, RUBBER))
    # The bay: a light rail down each side, flush with the faceplates.
    parts.append(box(2, 2.5, 0.5, 2.5, 14, 2, GLOW))
    parts.append(box(13.5, 2.5, 0.5, 14, 14, 2, GLOW))
    # A 3U storage array: a row of hot-swap drive caddies, each with its activity lamp.
    caddies = [decal("caddy", 1.0 + 1.5 * i, 0.5, 2.0 + 1.5 * i, 2.5, (GREEN, GLOW, GREEN, GREEN, AMBER, GLOW)[i])
               for i in range(6)]
    parts.append(box(2.5, STORAGE[0], 0.5, 13.5, STORAGE[1], 2, FRAME, faces={"north": BLADE},
                     decals={"north": caddies}))
    _blade_handles(parts, *STORAGE)
    # A 2U compute node: an intake grille, a lamp column and a power key.
    node = [decal("vent", 1, 0.5, 6.5, 1.5), decal("led", 7, 0.5, 7.5, 1, GREEN), decal("led", 7, 1, 7.5, 1.5, GLOW),
            decal("led", 8, 0.5, 8.5, 1, GLOW), decal("led", 8, 1, 8.5, 1.5, AMBER), decal("slot", 9, 0.5, 9.5, 1.5)]
    parts.append(box(2.5, NODE[0], 0.5, 13.5, NODE[1], 2, FRAME, faces={"north": BLADE}, decals={"north": node}))
    _blade_handles(parts, *NODE)
    # The core window: a titanium bezel round the core, whose data rods glow in front of their own light.
    low, high = CORE_WINDOW
    parts.append(box(2.5, low, 0.5, 13.5, low + 0.5, 2, TRIM))
    parts.append(box(2.5, high - 0.5, 0.5, 13.5, high, 2, TRIM))
    parts.append(box(2.5, low + 0.5, 0.5, 3.5, high - 0.5, 2, TRIM))
    parts.append(box(12.5, low + 0.5, 0.5, 13.5, high - 0.5, 2, TRIM))
    for x in RODS:
        parts.append(box(x, low + 0.5, 1.5, x + 1, high - 0.5, 2, GLOW,
                         decals={"north": [decal("rod", 0, 0, 1, high - low - 1, GLOW)]}))
    # The roof's cable glands: a titanium plate and three gland collars with their cables.
    parts.append(box(2.5, 15, 10, 13.5, 15.5, 14.5, TRIM))
    for x in (3.5, 7.0, 10.5):
        parts.append(box(x, 15.5, 10.5, x + 2, 16, 12.5, TRIM, decals={"up": [decal("gland", 0, 0, 2, 2)]}))
    return parts


# ------------------------------------------------------------------------------------------ the computer station

def computer_station():
    """The crew's terminal to the ship computer: a cabinet on a foot plate, a desk whose keyboard steps up toward the
    display in a recessed well, a holo-emitter on the operator's right projecting Lumen's ring, and a wide hooded
    display at the back with its lit edge. The operator stands at the north face looking south, so their right hand is
    west (low x)."""
    parts = []
    # The foot plate and the cabinet standing on it, set back under the desk's overhang.
    parts.append(box(1, 0, 2, 15, 1, 15, FRAME, decals={"north": [decal("stripe", 2, 0.5, 12, 1, GLOW)]}))
    parts.append(box(2.5, 1, 4, 13.5, 7.5, 14, PANEL, decals={
        "north": [decal("seam", 0.5, 0.5, 10.5, 1), decal("grille", 1, 1.5, 5, 5.5), decal("grille", 6, 1.5, 10, 5.5),
                  decal("led", 5.25, 1.5, 5.75, 2, GREEN), decal("led", 5.25, 2.5, 5.75, 3, GLOW)],
        "west": [decal("seam", 1, 0.5, 9, 1), decal("grille", 2, 2, 8, 5), decal("screws", 0.5, 0.5, 9.5, 6)],
        "east": [decal("seam", 1, 0.5, 9, 1), decal("grille", 2, 2, 8, 5), decal("screws", 0.5, 0.5, 9.5, 6)],
    }))
    # Light strips up the cabinet's front corners.
    parts.append(box(2.5, 1.5, 3.5, 3, 7, 4, GLOW))
    parts.append(box(13, 1.5, 3.5, 13.5, 7, 4, GLOW))
    # The desk slab, with a light strip under its front edge.
    parts.append(box(0.5, 7.5, 1, 15.5, 8.5, 13.5, FRAME))
    parts.append(box(1, 7, 1, 15, 7.5, 1.5, GLOW))
    # The desk's wings either side of the keyboard well, and the rim in front of it. The left wing carries a keypad
    # and two lamps, the right wing the holo-emitter.
    parts.append(box(12.5, 8.5, 1, 15.5, 9.5, 10, FRAME, decals={"up": [
        decal("led", 1, 1, 1.5, 1.5, GLOW), decal("led", 2, 1, 2.5, 1.5, AMBER),
        decal("keys", 0.5, 2.5, 2.5, 4, GLOW), decal("keys", 0.5, 4, 2.5, 5.5, GLOW), decal("keys", 0.5, 5.5, 2.5, 7, GLOW)]}))
    parts.append(box(0.5, 8.5, 1, 3.5, 9.5, 10, FRAME, decals={"up": [decal("seam", 0.5, 5.5, 2.5, 6),
                                                                       decal("led", 1, 7, 1.5, 7.5, GREEN)]}))
    parts.append(box(3.5, 8.5, 1, 12.5, 9, 1.5, TRIM))
    # The keyboard: four rows of keys stepping up toward the display, the top row the function keys.
    for row, (z0, top) in enumerate(((1.5, 9.0), (3.0, 9.5), (4.5, 10.0), (6.0, 10.5))):
        parts.append(box(4, 8.5, z0, 12, top, z0 + 1.5, RECESS, faces={"up": KEYCAP},
                         decals={"up": [decal("keys", 0, 0, 8, 1.5, AMBER if row == 3 else GLOW)]}))
    # A touch strip between the keys and the display.
    parts.append(box(4, 8.5, 7.5, 12, 9, 9.5, SCREEN, decals={"up": [decal("stripe", 0.5, 0.5, 7.5, 1, GLOW),
                                                                       decal("led", 3.75, 1, 4.25, 1.5, GLOW)]}))
    # The holo-emitter on the right wing: a titanium collar, its lens, and Lumen's ring hanging above it.
    parts.append(box(1, 9.5, 2, 3, 10, 4, TRIM, decals={"up": [decal("screws", 0, 0, 2, 2)]}))
    parts.append(box(1.5, 10, 2.5, 2.5, 10.5, 3.5, GLOW, decals={"up": [decal("led", 0.25, 0.25, 0.75, 0.75, WHITE)]}))
    parts.append(box(1, 11, 3, 3, 13, 3.5, GLOW, decals={"north": [decal("holo", 0, 0, 2, 2, GLOW)],
                                                          "south": [decal("holo", 0, 0, 2, 2, GLOW)]}))
    # The display: a deep housing, a hood over the glass, a thin bezel with a lit inner edge.
    parts.append(box(0.5, 8.5, 10.5, 15.5, 15.5, 13, FRAME, faces={"north": SCREEN},
                     decals={"north": [decal("terminal", 0.5, 0, 14.5, 6.5, GLOW)],
                             "west": [decal("vent", 0.5, 1, 2, 6)], "east": [decal("vent", 0.5, 1, 2, 6)]}))
    parts.append(box(0.5, 15.5, 9.5, 15.5, 16, 13, FRAME))
    parts.append(box(0.5, 8.5, 10, 15.5, 9, 10.5, FRAME, faces={"up": GLOW}))
    parts.append(box(0.5, 9, 10, 1, 15.5, 10.5, FRAME, faces={"east": GLOW}))
    parts.append(box(15, 9, 10, 15.5, 15.5, 10.5, FRAME, faces={"west": GLOW}))
    # The display's back and the cable trunk down into the cabinet.
    parts.append(box(3, 9.5, 13, 13, 15, 15, FRAME, decals={"south": [decal("grille", 1, 1, 9, 4.5),
                                                                       decal("led", 4.75, 5, 5.25, 5.5, GLOW)]}))
    parts.append(box(7, 1, 14, 9, 9.5, 15, RUBBER))
    return parts


# ---------------------------------------------------------------------------------------- the automation console

AUTOMATION_BUDGET = 192


def automation_console():
    """The Automation Console (ADR-0147): where the crew read and write the ship's rules. A cabinet on a foot plate, a
    desk carrying a bank of six rule switches on the operator's left and a keypad on the right, and a tall display at
    the back showing a rule as the console draws it: three cards, WHEN, IF and THEN, joined by lit links, with a
    column of status lamps (armed, waiting, blocked) beside them. The operator stands at the north face looking
    south."""
    parts = []
    # The foot plate and the cabinet, as the Computer Station's, with a ribbed front instead of two grilles.
    parts.append(box(1, 0, 2, 15, 1, 15, FRAME, decals={"north": [decal("stripe", 2, 0.5, 12, 1, GLOW)]}))
    parts.append(box(2.5, 1, 4, 13.5, 7.5, 14, PANEL, decals={
        "north": [decal("seam", 0.5, 0.5, 10.5, 1), decal("vent", 1, 1.5, 10, 4),
                  decal("led", 1, 5, 1.5, 5.5, GREEN), decal("led", 2, 5, 2.5, 5.5, AMBER),
                  decal("led", 3, 5, 3.5, 5.5, GLOW)],
        "west": [decal("seam", 1, 0.5, 9, 1), decal("grille", 2, 2, 8, 5), decal("screws", 0.5, 0.5, 9.5, 6)],
        "east": [decal("seam", 1, 0.5, 9, 1), decal("grille", 2, 2, 8, 5), decal("screws", 0.5, 0.5, 9.5, 6)],
    }))
    parts.append(box(2.5, 1.5, 3.5, 3, 7, 4, GLOW))
    parts.append(box(13, 1.5, 3.5, 13.5, 7, 4, GLOW))
    # The desk slab and its lit front edge.
    parts.append(box(0.5, 7.5, 1, 15.5, 8.5, 13.5, FRAME))
    parts.append(box(1, 7, 1, 15, 7.5, 1.5, GLOW))
    # The rule switches on the left of the desk (east, high x): six titanium toggles, each with its lamp.
    parts.append(box(9, 8.5, 1.5, 15, 9, 6.5, RECESS, decals={"up": [
        decal("led", 0.5, 0.5, 1, 1, GREEN), decal("led", 1.5, 0.5, 2, 1, GREEN), decal("led", 2.5, 0.5, 3, 1, AMBER),
        decal("led", 3.5, 0.5, 4, 1, GLOW), decal("led", 4.5, 0.5, 5, 1, RED), decal("led", 5.25, 0.5, 5.75, 1, GLOW)]}))
    for index in range(6):
        x0 = 9.5 + index
        parts.append(box(x0, 9, 2.5, x0 + 0.5, 10, 3.5, TRIM))
    # The keypad on the right (west, low x), and the rim in front of the well between.
    parts.append(box(1, 8.5, 1.5, 6, 9, 6.5, RECESS, faces={"up": KEYCAP},
                     decals={"up": [decal("keys", 0, 0, 5, 1.5, GLOW), decal("keys", 0, 1.5, 5, 3, GLOW),
                                    decal("keys", 0, 3, 5, 4.5, AMBER)]}))
    parts.append(box(6, 8.5, 1.5, 9, 9, 6.5, SCREEN, decals={"up": [decal("stripe", 0.5, 1, 2.5, 1.5, GLOW),
                                                                      decal("stripe", 0.5, 2.5, 2.5, 3, GLOW),
                                                                      decal("led", 1.25, 4, 1.75, 4.5, WHITE)]}))
    # The display: a deep housing with the rule drawn on its glass, a hood, and lit side bezels.
    parts.append(box(0.5, 8.5, 9.5, 15.5, 15.5, 13, FRAME, faces={"north": SCREEN},
                     decals={"north": [
                         decal("stripe", 1, 0.5, 4.5, 2, GLOW), decal("stripe", 5.5, 0.5, 9, 2, AMBER),
                         decal("stripe", 10, 0.5, 13.5, 2, GLOW),
                         decal("stripe", 4.5, 1, 5.5, 1.5, WHITE), decal("stripe", 9, 1, 10, 1.5, WHITE),
                         decal("seam", 1, 3, 13.5, 3.5),
                         decal("stripe", 1, 4, 10, 4.5, GLOW), decal("stripe", 1, 5, 8, 5.5, GLOW),
                         decal("stripe", 1, 6, 11, 6.5, GLOW),
                         decal("led", 12.5, 4, 13, 4.5, GREEN), decal("led", 12.5, 5, 13, 5.5, AMBER),
                         decal("led", 12.5, 6, 13, 6.5, RED)],
                         "west": [decal("vent", 0.5, 1, 2, 6)], "east": [decal("vent", 0.5, 1, 2, 6)]}))
    parts.append(box(0.5, 15.5, 8.5, 15.5, 16, 13, FRAME))
    parts.append(box(0.5, 9, 9, 1, 15.5, 9.5, FRAME, faces={"east": GLOW}))
    parts.append(box(15, 9, 9, 15.5, 15.5, 9.5, FRAME, faces={"west": GLOW}))
    parts.append(box(0.5, 8.5, 9, 15.5, 9, 9.5, FRAME, faces={"up": GLOW}))
    # The display's back and the cable trunk down into the cabinet.
    parts.append(box(3, 9.5, 13, 13, 15, 15, FRAME, decals={"south": [decal("grille", 1, 1, 9, 4.5),
                                                                       decal("led", 4.75, 5, 5.25, 5.5, GLOW)]}))
    parts.append(box(7, 1, 14, 9, 9.5, 15, RUBBER))
    return parts
