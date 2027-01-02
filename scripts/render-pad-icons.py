#!/usr/bin/env python3
"""Draws the controller's button glyphs and command icons. Needs Pillow; run from the repository root.

Writes, next to the other interface textures:
  font/pad.png          each layout's 17 buttons at 20 px, for the font that shows them inside any line of text
  gui/pad/buttons.png   the same at 64 px, for the controller's own pages
  gui/pad/icons.png     the command wheel's icons at 64 px, white, in the order of ICONS
"""
import math
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

OUT = Path("modules/voidcraft-adapter-fabric-client/src/main/resources/assets/voidcraft/textures")
BIG = 8  # drawn so many times larger, then reduced
INK = (8, 24, 36, 255)
FACE = (222, 244, 252, 255)
GREEN, RED, BLUE, AMBER, PINK = ((96, 232, 128, 255), (255, 96, 104, 255), (92, 164, 255, 255), (255, 208, 84, 255),
                                 (255, 140, 214, 255))

# The order of Pad.Layout's labels: south east west north, bumpers, two centre keys, home, sticks, pad, triggers.
XBOX = [("disc", "A", GREEN), ("disc", "B", RED), ("disc", "X", BLUE), ("disc", "Y", AMBER), ("left", "LB", FACE),
        ("right", "RB", FACE), ("view",), ("menu",), ("home",), ("stick", "L"), ("stick", "R"), ("pad", 0), ("pad", 1),
        ("pad", 2), ("pad", 3), ("triggerl", "LT", FACE), ("triggerr", "RT", FACE)]
PS = [("shape", "cross", (124, 178, 255, 255)), ("shape", "circle", RED), ("shape", "square", PINK),
      ("shape", "triangle", (84, 226, 190, 255)), ("left", "L1", FACE), ("right", "R1", FACE), ("share",),
      ("menu",), ("home",), ("stick", "L"), ("stick", "R"), ("pad", 0), ("pad", 1), ("pad", 2), ("pad", 3),
      ("triggerl", "L2", FACE), ("triggerr", "R2", FACE)]
SWITCH = [("disc", "B", FACE), ("disc", "A", FACE), ("disc", "Y", FACE), ("disc", "X", FACE), ("left", "L", FACE),
          ("right", "R", FACE), ("minus",), ("plus",), ("home",), ("stick", "L"), ("stick", "R"), ("pad", 0),
          ("pad", 1), ("pad", 2), ("pad", 3), ("triggerl", "ZL", FACE), ("triggerr", "ZR", FACE)]


def lettering(size):
    for name in ("segoeuib.ttf", "arialbd.ttf", "DejaVuSans-Bold.ttf"):
        try:
            return ImageFont.truetype(name, size)
        except OSError:
            continue
    raise SystemExit("no bold font to letter the buttons with")


def button(spec, size):
    n = size * BIG
    image = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    d = ImageDraw.Draw(image)
    kind = spec[0]

    def at(*v):
        return [x * n for x in v]

    def word(text, height, fill, y=0.5):
        face = lettering(int(height * n))
        box = d.textbbox((0, 0), text, font=face)
        d.text((n / 2 - (box[0] + box[2]) / 2, y * n - (box[1] + box[3]) / 2), text, font=face, fill=fill)

    if kind == "disc":
        d.ellipse(at(.03, .03, .97, .97), fill=spec[2])
        word(spec[1], .74, INK)
    elif kind == "shape":
        d.ellipse(at(.03, .03, .97, .97), fill=(20, 42, 60, 255), outline=spec[2], width=int(.05 * n))
        w = int(.11 * n)
        if spec[1] == "cross":
            d.line(at(.31, .31, .69, .69), fill=spec[2], width=w)
            d.line(at(.31, .69, .69, .31), fill=spec[2], width=w)
        elif spec[1] == "circle":
            d.ellipse(at(.27, .27, .73, .73), outline=spec[2], width=w)
        elif spec[1] == "square":
            d.rectangle(at(.29, .29, .71, .71), outline=spec[2], width=w)
        else:
            d.polygon(at(.5, .2, .79, .69, .21, .69), fill=spec[2])
            d.polygon(at(.5, .41, .61, .59, .39, .59), fill=(20, 42, 60, 255))
    elif kind in ("left", "right"):
        d.rounded_rectangle(at(0, .2, 1, .8), radius=.16 * n, fill=spec[2])
        corner = at(.0, .2, .3, .5) if kind == "left" else at(.7, .2, 1, .5)
        d.rectangle(corner, fill=(0, 0, 0, 0))
        d.pieslice(at(0, .2, .6, .8) if kind == "left" else at(.4, .2, 1, .8), 180 if kind == "left" else 270,
                   270 if kind == "left" else 360, fill=spec[2])
        word(spec[1], .50, INK)
    elif kind in ("triggerl", "triggerr"):
        d.rounded_rectangle(at(.06, .02, .94, .98), radius=.30 * n, fill=spec[2])
        d.rectangle(at(.06, .62, .94, .98), fill=spec[2])
        word(spec[1], .50, INK, .54)
    elif kind == "stick":
        d.ellipse(at(.03, .03, .97, .97), fill=(20, 42, 60, 255), outline=FACE, width=int(.09 * n))
        word(spec[1], .60, FACE)
    elif kind == "pad":
        cross = at(.36, .05, .64, .95), at(.05, .36, .95, .64)
        for box in cross:
            d.rounded_rectangle(box, radius=.05 * n, fill=(128, 158, 174, 255))
        for box in (at(.41, .10, .59, .90), at(.10, .41, .90, .59)):
            d.rectangle(box, fill=(24, 48, 66, 255))
        arm = (at(.36, .05, .64, .42), at(.58, .36, .95, .64), at(.36, .58, .64, .95), at(.05, .36, .42, .64))[spec[1]]
        d.rounded_rectangle(arm, radius=.05 * n, fill=(255, 255, 255, 255))
    else:
        d.rounded_rectangle(at(.03, .14, .97, .86), radius=.34 * n, fill=(20, 42, 60, 255), outline=FACE,
                            width=int(.07 * n))
        w = int(.075 * n)
        if kind == "menu":
            for y in (.36, .5, .64):
                d.line(at(.28, y, .72, y), fill=FACE, width=w)
        elif kind == "view":
            d.rectangle(at(.27, .32, .58, .57), outline=FACE, width=w)
            d.rectangle(at(.42, .43, .73, .68), fill=(20, 42, 60, 255), outline=FACE, width=w)
        elif kind == "share":
            for x in (.34, .5, .66):
                d.line(at(.5, .66, x, .34), fill=FACE, width=w)
        elif kind == "home":
            d.ellipse(at(.36, .36, .64, .64), fill=FACE)
        else:
            d.line(at(.3, .5, .7, .5), fill=FACE, width=int(.1 * n))
            if kind == "plus":
                d.line(at(.5, .3, .5, .7), fill=FACE, width=int(.1 * n))
    return image.resize((size, size), Image.LANCZOS)


class Pen:
    """Draws one icon on a square of 1 by 1, in white."""

    def __init__(self, n):
        self.n = n
        self.image = Image.new("L", (n, n), 0)
        self.d = ImageDraw.Draw(self.image)
        self.w = int(.07 * n)

    def line(self, *points, w=None, fill=255):
        xy = [(x * self.n, y * self.n) for x, y in zip(points[::2], points[1::2])]
        width = int((w or .07) * self.n)
        self.d.line(xy, fill=fill, width=width, joint="curve")
        for x, y in (xy[0], xy[-1]):
            self.d.ellipse([x - width / 2, y - width / 2, x + width / 2, y + width / 2], fill=fill)

    def ring(self, x, y, r, a=0, b=360, w=.07):
        n = self.n
        self.d.arc([(x - r) * n, (y - r) * n, (x + r) * n, (y + r) * n], a, b, fill=255, width=int(w * n))

    def dot(self, x, y, r, fill=255):
        n = self.n
        self.d.ellipse([(x - r) * n, (y - r) * n, (x + r) * n, (y + r) * n], fill=fill)

    def shape(self, *points, fill=255):
        self.d.polygon([(x * self.n, y * self.n) for x, y in zip(points[::2], points[1::2])], fill=fill)

    def arrow(self, x0, y0, x1, y1, head=.15, w=.07):
        a = math.atan2(y1 - y0, x1 - x0)
        self.line(x0, y0, x1 - math.cos(a) * head * .6, y1 - math.sin(a) * head * .6, w=w)
        self.shape(x1, y1, x1 - head * math.cos(a - .55), y1 - head * math.sin(a - .55),
                   x1 - head * math.cos(a + .55), y1 - head * math.sin(a + .55))

    def shield(self, fill=None):
        edge = [.5, .12, .82, .24, .80, .56, .68, .75, .5, .88, .32, .75, .20, .56, .18, .24]
        if fill is None:
            self.line(*edge, .5, .12)
        else:
            self.shape(*edge, fill=fill)

    def bolt(self, x=0., y=0., s=1.):
        pts = [.58, .10, .26, .56, .47, .56, .40, .90, .74, .42, .53, .42]
        self.shape(*[v * s + (x if i % 2 == 0 else y) for i, v in enumerate(pts)])


def target(p):
    p.ring(.5, .5, .28)
    for x0, y0, x1, y1 in ((.5, .08, .5, .30), (.5, .70, .5, .92), (.08, .5, .30, .5), (.70, .5, .92, .5)):
        p.line(x0, y0, x1, y1)


def next_target(p):
    p.ring(.42, .5, .25)
    p.dot(.42, .5, .07)
    p.line(.72, .28, .90, .5, .72, .72)


def reticle(p):
    for x, y in ((.2, .2), (.8, .2), (.2, .8), (.8, .8)):
        p.line(x, y + math.copysign(.18, .5 - y), x, y, x + math.copysign(.18, .5 - x), y)
    p.dot(.5, .5, .10)


def release(p):
    target(p)
    p.line(.18, .82, .82, .18, w=.17, fill=0)
    p.line(.18, .82, .82, .18)


def group(p):
    for i, h in enumerate((.30, .48, .66)):
        p.shape(.20 + i * .23, .82, .20 + i * .23, .82 - h, .36 + i * .23, .82 - h, .36 + i * .23, .82)


def engine(p):
    p.shape(.30, .12, .70, .12, .78, .40, .22, .40)
    p.shape(.30, .46, .70, .46, .50, .92)
    p.shape(.42, .46, .58, .46, .50, .68, fill=0)


def weapons(p):
    p.line(.14, .74, .74, .30, w=.12)
    for a in (-.75, -.1, .55):
        p.line(.78 + .05 * math.cos(a), .27 + .05 * math.sin(a) * 2, .80 + .16 * math.cos(a), .25 + .20 * math.sin(a))
    p.line(.20, .56, .36, .78, w=.10)


def shield_power(p):
    p.shield()
    p.bolt(.235, .22, .53)


def balance(p):
    p.line(.5, .14, .5, .84)
    p.line(.30, .86, .70, .86)
    p.line(.18, .28, .82, .28)
    for x in (.20, .80):
        p.line(x - .13, .56, x, .30, x + .13, .56, w=.045)
        p.ring(x, .54, .14, 0, 180)


def pursue(p):
    for x in (.16, .40, .64):
        p.line(x, .24, x + .20, .5, x, .76, w=.09)


def scan(p):
    p.dot(.24, .76, .08)
    for r in (.24, .42, .60):
        p.ring(.24, .76, r, 270, 360)


def point_defence(p):
    p.ring(.5, .84, .30, 180, 360)
    p.line(.5, .62, .70, .34, w=.10)
    for x, y in ((.80, .18), (.24, .28), (.40, .14)):
        p.dot(x, y, .055)


def lower_shields(p):
    p.shield()
    p.arrow(.5, .30, .5, .72)


def stand(p):
    p.dot(.38, .20, .10)
    p.line(.38, .36, .38, .62, .28, .88, w=.09)
    p.line(.38, .62, .50, .88, w=.09)
    p.line(.38, .40, .58, .50, w=.07)
    p.arrow(.80, .80, .80, .24)


def controls(p):
    p.line(.20, .68, .26, .36, .74, .36, .80, .68, .66, .58, .34, .58, .20, .68, w=.08)
    p.dot(.36, .46, .05)
    p.dot(.64, .46, .05)


def hold_fire(p):
    p.ring(.5, .5, .36, w=.09)
    p.line(.26, .26, .74, .74, w=.09)


def engage(p):
    for s in (1, -1):
        p.line(.5 - .30 * s, .18, .5 + .22 * s, .72, w=.08)
        p.line(.5 + .06 * s, .78, .5 + .32 * s, .58, w=.07)
        p.line(.5 + .22 * s, .72, .5 + .32 * s, .84, w=.08)


def ship(p):
    p.shape(.5, .08, .62, .42, .90, .72, .62, .70, .5, .90, .38, .70, .10, .72, .38, .42)
    p.shape(.5, .26, .55, .46, .45, .46, fill=0)


def combat(p):
    p.ring(.5, .5, .36)
    p.shape(.5, .22, .58, .5, .5, .78, .42, .5)
    p.shape(.22, .5, .5, .42, .78, .5, .5, .58)


def power(p):
    p.bolt()


def sensors(p):
    for r in (.14, .28, .42):
        p.ring(.5, .5, r, 205, 335)
        p.ring(.5, .5, r, 25, 155)
    p.dot(.5, .5, .06)


def systems(p):
    for i in range(8):
        a = i * math.pi / 4
        p.line(.5 + .26 * math.cos(a), .5 + .26 * math.sin(a), .5 + .38 * math.cos(a), .5 + .38 * math.sin(a), w=.13)
    p.dot(.5, .5, .30)
    p.dot(.5, .5, .13, fill=0)


def camera(p):
    p.shape(.10, .32, .66, .32, .66, .74, .10, .74)
    p.shape(.70, .48, .92, .34, .92, .72, .70, .58)
    p.dot(.38, .53, .12, fill=0)
    p.dot(.38, .53, .06)


def angle(p):
    p.ring(.5, .5, .36, 30, 300)
    p.shape(.90, .56, .70, .66, .86, .82)
    p.shape(.34, .40, .58, .40, .58, .60, .34, .60)
    p.shape(.60, .48, .70, .42, .70, .58, .60, .52)


def yoke(p):
    p.ring(.5, .44, .32, 20, 160, w=.10)
    p.line(.20, .54, .17, .22, w=.10)
    p.line(.80, .54, .83, .22, w=.10)
    p.line(.5, .76, .5, .92, w=.10)


def helm(p):
    p.ring(.5, .5, .26)
    p.dot(.5, .5, .07)
    for i in range(8):
        a = i * math.pi / 4
        p.line(.5 + .08 * math.cos(a), .5 + .08 * math.sin(a), .5 + .40 * math.cos(a), .5 + .40 * math.sin(a), w=.05)


def wrench(p):
    p.line(.26, .78, .62, .40, w=.13)
    p.ring(.70, .30, .16, 340, 260, w=.10)


def science(p):
    for turn in (0, 60, 120):
        pts = []
        for i in range(41):
            a = i * math.pi / 20
            x, y = .40 * math.cos(a), .15 * math.sin(a)
            t = math.radians(turn)
            pts += [.5 + x * math.cos(t) - y * math.sin(t), .5 + x * math.sin(t) + y * math.cos(t)]
        p.line(*pts, w=.05)
    p.dot(.5, .5, .08)


def hand_back(p):
    p.ring(.52, .54, .30, 250, 160, w=.08)
    p.shape(.34, .10, .34, .42, .12, .26)


def stabilise(p):
    p.ring(.5, .5, .38, w=.05)
    p.line(.18, .5, .82, .5)
    p.shape(.5, .30, .60, .5, .40, .5)


def damping(p):
    pts = []
    for i in range(61):
        t = i / 60
        pts += [.10 + .80 * t, .5 - .34 * math.exp(-3 * t) * math.cos(t * 20)]
    p.line(*pts, w=.07)


def recentre(p):
    reticle(p)
    p.dot(.5, .5, .13, fill=0)
    p.ring(.5, .5, .13)


def face(which):
    def draw(p):
        points = [(.5 + .38 * math.cos(math.radians(a)), .5 + .38 * math.sin(math.radians(a))) for a in
                  range(-120, 240, 60)]
        side = {"fore": 0, "star": 1, "belly": 2, "aft": 3, "port": 4, "back": 5}[which]
        flat = [v for q in points + points[:1] for v in q]
        p.line(*flat, w=.04)
        a, b = points[side], points[(side + 1) % 6]
        p.line(*a, *b, w=.15)
        mx, my = (a[0] + b[0]) / 2, (a[1] + b[1]) / 2
        p.shape(.5, .5, .5 + (a[0] - .5) * .6, .5 + (a[1] - .5) * .6, .5 + (b[0] - .5) * .6, .5 + (b[1] - .5) * .6)
        p.dot(.5 + (mx - .5) * .1, .5 + (my - .5) * .1, .03)
    return draw


def zoom(sign):
    def draw(p):
        p.ring(.42, .42, .28, w=.08)
        p.line(.64, .64, .86, .86, w=.12)
        p.line(.30, .42, .54, .42)
        if sign > 0:
            p.line(.42, .30, .42, .54)
    return draw


def fleet(p):
    for x, y, s in ((.5, .06, .44), (.10, .46, .40), (.50, .46, .40)):
        pts = [.5, 0, .68, .45, 1, .85, .5, .70, 0, .85, .32, .45]
        p.shape(*[(x - .22 * (s == .44)) + v * s if i % 2 == 0 else y + v * s for i, v in enumerate(pts)])


def orders(p):
    for y in (.26, .5, .74):
        p.dot(.20, y, .055)
        p.line(.36, y, .84, y, w=.08)


def torpedo(p):
    p.shape(.84, .16, .62, .22, .26, .58, .42, .74, .78, .38)
    p.line(.24, .76, .12, .88, w=.06)
    p.line(.16, .66, .08, .74, w=.05)
    p.line(.34, .84, .26, .92, w=.05)


def key(p):
    n = p.n
    p.d.rounded_rectangle([.14 * n, .18 * n, .86 * n, .82 * n], radius=.12 * n, outline=255, width=int(.07 * n))
    p.line(.34, .62, .66, .62, w=.08)
    p.dot(.5, .40, .05)


def communicator(p):
    n = p.n
    p.d.rounded_rectangle([.30 * n, .34 * n, .70 * n, .92 * n], radius=.07 * n, fill=255)
    p.dot(.5, .52, .10, fill=0)
    p.line(.40, .74, .60, .74, w=.05, fill=0)
    p.ring(.5, .34, .18, 215, 325, w=.06)
    p.ring(.5, .34, .30, 215, 325, w=.06)


def phaser(p):
    p.shape(.10, .34, .74, .30, .78, .46, .48, .50, .42, .84, .24, .84, .28, .50, .10, .48)
    p.line(.84, .38, .94, .38, w=.05)
    p.line(.84, .26, .92, .20, w=.05)
    p.line(.84, .50, .92, .56, w=.05)


def cell(p):
    n = p.n
    p.d.rounded_rectangle([.28 * n, .20 * n, .72 * n, .90 * n], radius=.07 * n, outline=255, width=int(.07 * n))
    p.shape(.42, .10, .58, .10, .58, .20, .42, .20)
    p.bolt(.27, .34, .46)


def planet(p):
    p.dot(.5, .5, .26)
    pts = []
    for i in range(41):
        a = math.pi * (.12 + 1.0 * i / 40 * .76 + 0)
        pts += [.5 + .46 * math.cos(a) * math.cos(-.4) - .14 * math.sin(a) * math.sin(-.4),
                .5 + .46 * math.cos(a) * math.sin(-.4) + .14 * math.sin(a) * math.cos(-.4)]
    p.line(*pts, w=.13, fill=0)
    p.line(*pts, w=.06)


def eye(p):
    p.line(.06, .5, .26, .30, .5, .22, .74, .30, .94, .5, .74, .70, .5, .78, .26, .70, .06, .5)
    p.dot(.5, .5, .14)


def microphone(p):
    n = p.n
    p.d.rounded_rectangle([.38 * n, .08 * n, .62 * n, .58 * n], radius=.12 * n, fill=255)
    p.ring(.5, .44, .26, 0, 180)
    p.line(.5, .72, .5, .90)
    p.line(.34, .90, .66, .90)


def lumen(p):
    p.ring(.5, .5, .38, w=.05)
    for i, h in enumerate((.10, .22, .30, .16, .24, .10)):
        x = .27 + i * .092
        p.line(x, .5 - h / 1.4, x, .5 + h / 1.4, w=.05)


def plot(p):
    p.ring(.5, .5, .38, w=.05)
    p.ring(.5, .5, .19, w=.04)
    p.line(.5, .5, .77, .24, w=.06)
    p.dot(.34, .36, .05)
    p.dot(.62, .68, .05)


def wrist(p):
    n = p.n
    p.shape(.34, .04, .66, .04, .62, .26, .38, .26)
    p.shape(.34, .96, .66, .96, .62, .74, .38, .74)
    p.d.rounded_rectangle([.24 * n, .24 * n, .76 * n, .76 * n], radius=.10 * n, outline=255, width=int(.07 * n))
    p.line(.36, .56, .46, .44, .54, .54, .64, .42, w=.05)


def drop(p):
    p.arrow(.5, .10, .5, .58, head=.22, w=.10)
    p.line(.18, .62, .18, .86, .82, .86, .82, .62, w=.08)


def shot(p):
    n = p.n
    p.d.rounded_rectangle([.10 * n, .28 * n, .90 * n, .82 * n], radius=.09 * n, fill=255)
    p.shape(.36, .28, .42, .16, .58, .16, .64, .28)
    p.dot(.5, .55, .18, fill=0)
    p.dot(.5, .55, .10)


def crew(p):
    for x, y, s in ((.30, .36, .8), (.70, .36, .8), (.5, .44, 1.)):
        p.dot(x, y - .10 * s, .16 * s, fill=0)
        p.dot(x, y - .10 * s, .11 * s)
        n = p.n
        p.d.pieslice([(x - .24 * s) * n, (y + .06 * s) * n, (x + .24 * s) * n, (y + .58 * s) * n], 180, 360, fill=255,
                     outline=0, width=int(.03 * n))


def star(p):
    pts = []
    for i in range(10):
        r = .42 if i % 2 == 0 else .18
        a = -math.pi / 2 + i * math.pi / 5
        pts += [.5 + r * math.cos(a), .53 + r * math.sin(a)]
    p.shape(*pts)


def bug(p):
    p.dot(.5, .56, .22)
    p.dot(.5, .28, .12)
    for y, k in ((.42, -.14), (.58, 0), (.74, .14)):
        p.line(.26, y, .10, y + k, w=.05)
        p.line(.74, y, .90, y + k, w=.05)
    p.line(.5, .40, .5, .78, w=.04, fill=0)


def flag(p):
    p.line(.26, .10, .26, .92, w=.08)
    p.shape(.30, .12, .84, .30, .30, .50)


def gauge(p):
    p.ring(.5, .60, .38, 180, 360, w=.08)
    p.line(.5, .60, .70, .36, w=.07)
    p.dot(.5, .60, .07)
    p.line(.20, .80, .80, .80, w=.06)


# The order is PadIcon's.
ICONS = [next_target, reticle, release, group, engine, weapons, shield_power, balance,
         pursue, scan, point_defence, lower_shields, stand, controls, hold_fire, engage,
         ship, combat, power, sensors, systems, camera, angle, yoke,
         helm, target, wrench, science, hand_back, stabilise, damping, recentre,
         face("fore"), face("back"), face("star"), face("belly"), face("aft"), zoom(-1), face("port"), zoom(1),
         fleet, orders, torpedo, key, communicator, phaser, cell, planet,
         eye, microphone, lumen, plot, wrist, drop, shot, crew,
         star, bug, flag, gauge]


def icon(draw, size):
    pen = Pen(size * BIG)
    draw(pen)
    alpha = pen.image.resize((size, size), Image.LANCZOS)
    white = Image.new("RGBA", (size, size), (255, 255, 255, 0))
    white.putalpha(alpha)
    return white


def sheet(path, cells, across, size):
    rows = math.ceil(len(cells) / across)
    out = Image.new("RGBA", (across * size, rows * size), (0, 0, 0, 0))
    for i, cell_ in enumerate(cells):
        out.paste(cell_, (i % across * size, i // across * size))
    path.parent.mkdir(parents=True, exist_ok=True)
    out.save(path, optimize=True)
    return path


def smooth(path):
    path.with_name(path.name + ".mcmeta").write_text('{ "texture": { "blur": true, "clamp": true } }\n', newline="\n")


if __name__ == "__main__":
    every = XBOX + PS + SWITCH
    sheet(OUT / "font/pad.png", [button(b, 20) for b in every], 17, 20)
    smooth(sheet(OUT / "gui/pad/buttons.png", [button(b, 64) for b in every], 17, 64))
    smooth(sheet(OUT / "gui/pad/icons.png", [icon(i, 64) for i in ICONS], 8, 64))
