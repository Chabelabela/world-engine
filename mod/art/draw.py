#!/usr/bin/env python3
"""Draws World Engine's textures: blocks, items, the Space Suit and the mod's icon.

draw.py [--check]    needs Pillow and numpy; with --check it only tells whether the files are what this draws.

All is drawn here, pixel by pixel, from one set of colours. Light comes from the upper left. Edges are drawn with the
next step of a colour, not with noise, so that large walls stay calm. What glows is a picture of its own ("_glow"), which
the models lay over the block with a light of its own.
"""
import io
import json
import math
import pathlib
import sys

import numpy as np
from PIL import Image

OUT = pathlib.Path(__file__).resolve().parent.parent / "src/main/resources/assets/worldengine"


def ramp(text):
    """Colours from dark to light."""
    return [tuple(int(c[i:i + 2], 16) for i in (0, 2, 4)) for c in text.split()]


WHITE = ramp("566173 7d899a a1adbb c0c9d4 d6dde5 e6ebf0 f4f7f9 ffffff")
STEEL = ramp("1b2029 2a313d 3c4553 525d6d 6c788a 8995a7 a8b3c3 c8d1dc e6ecf2")
HULL = ramp("22303f 33465a 475d74 5e7690 7790aa 93abc2 b1c5d7 d3e0eb")
DARK = ramp("08090d 10131a 191d26 242a35 323947 434c5c 5a6577")
ORANGE = ramp("55200a 86340c b84d10 e06f19 f69433 ffbd62 ffe3a8")
BLUE = ramp("0d2149 15387a 1f55ad 3479d8 5fa4f4 9ccdff dcefff")
VIOLET = ramp("210f45 381d72 5631a4 7a4dd6 a57cf6 d0b4ff f0e6ff")
CYAN = ramp("05222a 0a414c 116c7a 1ea2b1 4ed9df a4f5f1 eafffd")
GREEN = ramp("0a2b1c 11502f 1c8047 35b565 74e393 c4ffd2")
RED = ramp("3d0c12 6e141b a3222a d53c3a f26d5c ffb09a")
BRASS = ramp("38200e 5f3917 8d5a23 b98234 dcab4e f3d27d fff1bd")
COPPER = ramp("35150f 5c281a 8a4026 b56038 d6865a eeb18c ffdcc4")
GOLD = ramp("4b2b08 7b4d10 a9751b d5a02f f0c652 ffe48b fff8cf")
CHAR = ramp("100c0b 1c1512 2b201a 3d2e24 523f31 6b5442 8a6f59")
MOON = ramp("505157 63646a 77777b 8a898c 9c9b9b afadab c3c0bc")
MARE = ramp("26272d 32333a 404148 4e4f55 5d5d62 6d6d70 818082")
CLOTH = ramp("16202f 1f2d42 2a3d58 385070 4a678c 6484ab 8aa8c9")

PICTURES = {}


def mix(one, other, share):
    return tuple(round(a + (b - a) * share) for a, b in zip(one, other))


class Art:
    """A picture, with (0, 0) at the upper left."""

    def __init__(self, name, width=16, height=16, moves=None):
        self.a = np.zeros((height, width, 4), np.uint8)
        PICTURES[name] = self
        self.moves = moves

    def px(self, x, y, colour, alpha=255):
        if 0 <= x < self.a.shape[1] and 0 <= y < self.a.shape[0]:
            self.a[y, x] = (*colour, alpha)

    def rect(self, x0, y0, x1, y1, colour):
        for y in range(y0, y1 + 1):
            for x in range(x0, x1 + 1):
                self.px(x, y, colour)

    def plate(self, x0, y0, x1, y1, ramp, step):
        """A plate that stands out, lit at its upper and left edge."""
        self.rect(x0, y0, x1, y1, ramp[step])
        self.rect(x0, y1, x1, y1, ramp[step - 1])
        self.rect(x1, y0, x1, y1, ramp[step - 1])
        self.rect(x0, y0, x1, y0, ramp[step + 1])
        self.rect(x0, y0, x0, y1, ramp[step + 1])
        self.px(x1, y0, ramp[step])
        self.px(x0, y1, ramp[step])

    def hole(self, x0, y0, x1, y1, ramp, step):
        """The same the other way round: something set into a wall."""
        self.rect(x0, y0, x1, y1, ramp[step])
        self.rect(x0, y0, x1, y0, ramp[step - 1])
        self.rect(x0, y0, x0, y1, ramp[step - 1])

    def rivet(self, x, y, ramp, step):
        self.px(x, y, ramp[step + 1])
        self.px(x + 1, y + 1, ramp[step - 1])

    def stamp(self, x, y, rows, /, **colours):
        for j, row in enumerate(rows):
            for i, c in enumerate(row):
                if c not in " .":
                    self.px(x + i, y + j, colours[c])

    def round(self, cx, cy, inner, outer, ramp, low, high, shape="ring"):
        """
        A ring (or, from 0, a disc) about (cx, cy), in steps {low} to {high} of {ramp}: a "ring" as light falls on a
        torus, a "dome" bulges, a "bowl" is hollow, "flat" is all {high}.
        """
        for y in range(self.a.shape[0]):
            for x in range(self.a.shape[1]):
                dx, dy = x + 0.5 - cx, y + 0.5 - cy
                r = math.hypot(dx, dy)
                if not inner <= r < outer:
                    continue
                towards = -(dx + dy) / (math.sqrt(2) * max(r, 1e-6))
                if shape == "ring":
                    middle = (inner + outer) / 2
                    lit = 0.5 + 0.5 * towards * (1 if r >= middle or inner == 0 else -0.6)
                elif shape == "flat":
                    lit = 1
                else:
                    lit = 0.62 + 0.55 * towards * (r / outer) ** 1.3 * (1 if shape == "dome" else -1)
                step = low + (high - low) * min(max(lit, 0), 1)
                self.px(x, y, ramp[int(min(max(round(step), 0), len(ramp) - 1))])

    def tube(self, x0, y0, x1, y1, ramp, low, high):
        """An upright cylinder."""
        for x in range(x0, x1 + 1):
            t = (x + 0.5 - x0) / (x1 + 1 - x0)
            lit = max(0, math.cos((t - 0.33) * math.pi * 0.95))
            self.rect(x, y0, x, y1, ramp[round(low + (high - low) * lit)])

    def patches(self, ramp, step, seed, share=0.35, cell=4, colours=1, strength=0.55):
        """Soft patches of the steps next to {step}, that go on over the edges: for ground."""
        rnd = np.random.default_rng(seed)
        size = self.a.shape[0]
        field = np.zeros((size, size))
        for grid, weight in ((cell, 1.0), (cell // 2, 0.55)):
            n = size // grid
            g = rnd.random((n, n))
            for y in range(size):
                for x in range(size):
                    fx, fy = x / grid, y / grid
                    i, j = int(fx), int(fy)
                    u, v = fx - i, fy - j
                    u, v = u * u * (3 - 2 * u), v * v * (3 - 2 * v)
                    field[y, x] += weight * ((g[j % n, i % n] * (1 - u) + g[j % n, (i + 1) % n] * u) * (1 - v)
                                             + (g[(j + 1) % n, i % n] * (1 - u) + g[(j + 1) % n, (i + 1) % n] * u) * v)
        order = field.argsort(axis=None).argsort().reshape(size, size) / (size * size - 1)
        for y in range(size):
            for x in range(size):
                d = -colours if order[y, x] < share else colours if order[y, x] > 1 - share else 0
                self.px(x, y, mix(ramp[step], ramp[step + d], strength))


def strip(name, frames, time, smooth=False, width=16, height=16):
    """A picture that moves: {frames} of them below each other, each for {time} ticks. Returns them to draw on."""
    whole = Art(name, width, height * frames, {"frametime": time, **({"interpolate": True} if smooth else {})})
    views = []
    for i in range(frames):
        view = Art.__new__(Art)
        view.a = whole.a[i * height:(i + 1) * height]
        views.append(view)
    return views


def casing(name, ramp=STEEL, step=5):
    """The wall of a machine: a frame with a bolt in each corner, round something set in it."""
    art = Art(name)
    art.plate(0, 0, 15, 15, ramp, step)
    for x, y in ((1, 1), (14, 1), (1, 14), (14, 14)):
        art.px(x, y, ramp[step - 3])
    return art


# ---- walls -----------------------------------------------------------------------------------------------------------

def walls():
    a = Art("block/airframe")
    a.plate(0, 0, 15, 15, WHITE, 5)
    a.rect(1, 1, 14, 1, WHITE[6])
    a.rect(1, 1, 1, 14, WHITE[6])
    a.rect(1, 14, 14, 14, WHITE[4])
    a.rect(14, 2, 14, 14, WHITE[4])
    a.rect(0, 15, 15, 15, WHITE[3])
    a.rect(15, 1, 15, 15, WHITE[3])
    for x, y in ((2, 2), (12, 2), (2, 12), (12, 12)):
        a.px(x, y, WHITE[3])
        a.px(x + 1, y + 1, WHITE[7])

    a = Art("block/hull_plating")
    a.plate(0, 0, 15, 15, HULL, 5)
    a.rect(15, 0, 15, 15, HULL[3])
    a.rect(0, 15, 15, 15, HULL[3])
    a.rect(1, 5, 14, 5, HULL[4])
    a.rect(1, 6, 14, 6, HULL[6])
    a.rect(1, 13, 14, 14, HULL[4])
    for x in (2, 6, 10, 13):
        for y in (2, 11):
            a.px(x, y, HULL[7])
            a.px(x, y + 1, HULL[3])

    a = Art("block/heat_shield")
    for row, y in enumerate((0, 8)):
        for x in ((0, 8) if row == 0 else (-4, 4, 12)):
            for yy in range(y, y + 8):
                for xx in range(x, x + 8):
                    dx, dy = xx - x, yy - y
                    step = 3
                    if dy == 7 or dx == 7:
                        step = 0
                    elif dy == 0 or dx == 0:
                        step = 5 if dy == 0 and dx < 6 or dx == 0 and dy < 5 else 4
                    elif dy == 6 or dx == 6:
                        step = 2
                    elif dx + dy < 5:
                        step = 4
                    a.px(xx, yy, CHAR[step])
            a.stamp(x + 2, y + 2, [".aa.", "abba", "abca", ".aa."], a=CHAR[2], b=CHAR[5], c=CHAR[6])

    a = Art("block/wing")
    a.rect(0, 0, 15, 15, WHITE[5])
    a.rect(0, 0, 15, 0, WHITE[6])
    a.rect(0, 15, 15, 15, WHITE[3])
    for x in (0, 8):
        a.rect(x, 0, x, 14, WHITE[6])
        a.rect(x + 7, 0, x + 7, 15, WHITE[4])
        for y in (3, 7, 11):
            a.px(x + 6, y, WHITE[3])
    a.rect(1, 1, 6, 2, WHITE[6])
    a.rect(9, 1, 14, 2, WHITE[6])

    a = Art("block/wing_edge")
    a.rect(0, 0, 15, 15, WHITE[4])
    a.rect(0, 7, 15, 7, WHITE[6])
    a.rect(0, 8, 15, 8, WHITE[2])


# ---- the moon --------------------------------------------------------------------------------------------------------

def level_out(a, wanted):
    """The same mean colour as {wanted}: all variants of a ground look alike from far away."""
    d = np.mean(wanted.a[..., :3].astype(float), (0, 1)) - np.mean(a.a[..., :3].astype(float), (0, 1))
    a.a[..., :3] = np.clip(np.round(a.a[..., :3] + d), 0, 255).astype(np.uint8)


def moon():
    for name, colours, step, seed in (("regolith", MOON, 4, 5), ("dark_regolith", MARE, 3, 11)):
        plain = Art(f"block/{name}")
        plain.patches(colours, step, seed, 0.26, 8)
        for x, y in ((3, 4), (12, 9)):
            plain.px(x, y, colours[step + 2])
            plain.px(x + 1, y + 1, colours[step - 1])
        a = Art(f"block/{name}_pebbles")
        a.patches(colours, step, seed + 1, 0.26, 8)
        for x, y in ((2, 3), (9, 1), (13, 7), (5, 9), (10, 13)):
            a.stamp(x, y, ["ab", "bc"], a=colours[step + 2], b=colours[step + 1], c=colours[step - 2])
        level_out(a, plain)
        a = Art(f"block/{name}_crater")
        a.patches(colours, step, seed + 2, 0.26, 8)
        a.stamp(4, 4, ["..eeee..", ".edddde.", "edbbbbce", "edbbbcce", "edbbccce", "edbcccfe", ".eccffe.", "..eeee.."],
                b=colours[step - 1], c=colours[step], d=colours[step - 2], e=colours[step + 1], f=colours[step + 2])
        level_out(a, plain)

    a = Art("block/moon_rock")
    a.patches(MOON, 2, 21, 0.3, 8)
    cracks = ["....a...........", "....a.....a.....", ".....a...a......", ".....aaaa.......", "....a....a......",
              "aa.a......a.....", "..a.......a...aa", "..a........aaa..", "...a.......a....", "....a.....a.....",
              "....a....a......", ".....aaaa.......", "....a....a......", "...a......aa....", "..a.........a...",
              "...a........a..."]
    a.stamp(0, 0, cracks, a=mix(MOON[2], MOON[0], 0.6))
    for y, row in enumerate(cracks):
        for x, c in enumerate(row):
            if c == "a" and cracks[(y + 1) % 16][x] != "a":
                a.px(x, (y + 1) % 16, mix(MOON[2], MOON[3], 0.7))


# ---- machines --------------------------------------------------------------------------------------------------------

def machines():
    # The Ship Core: a crystal in a dark frame, that breathes.
    for name in ("side", "top"):
        a = casing(f"block/ship_core_{name}", STEEL, 3)
        a.rect(2, 2, 13, 13, DARK[2])
        a.rect(2, 2, 13, 2, DARK[1])
        a.rect(2, 2, 2, 13, DARK[1])
        a.rect(3, 13, 13, 13, DARK[4])
        a.rect(13, 3, 13, 13, DARK[4])
        for x, y, i, j in ((2, 2, 1, 1), (13, 2, -1, 1), (2, 13, 1, -1), (13, 13, -1, -1)):
            for k in range(3):
                a.px(x + i * k, y, STEEL[5])
                a.px(x, y + j * k, STEEL[5])
            a.px(x + i, y + j, STEEL[4])
        glow = strip(f"block/ship_core_{name}_glow", 6, 8, True)
        for i, frame in enumerate(glow):
            up = round(1 - math.cos(i / 6 * 2 * math.pi)) / 2  # 0, 0.5, 1
            c = [CYAN[min(6, max(1, k + (0 if up < 0.5 else 1)))] for k in range(6)]
            if name == "side":
                frame.stamp(5, 3, ["..ab..", ".abcd.", "abcedc", "bceedc", "bcedcb", "abedcb", "abcdcb", ".bccb.", "..bb..",
                                   "..aa.."], a=c[2], b=c[3], c=c[4], d=c[5], e=CYAN[6])
                lamp = c[4] if up > 0 else c[3]
            else:
                frame.stamp(4, 4, ["...bb...", "..acca..", ".accdca.", "bcdeedcb", "bcdeedcb", ".acddca.", "..acca..",
                                   "...bb..."], a=c[2], b=c[3], c=c[3], d=c[4], e=CYAN[6])
                lamp = c[4] if up > 0 else c[3]
            for x, y in ((7, 0), (8, 0), (7, 15), (8, 15), (0, 7), (0, 8), (15, 7), (15, 8)):
                frame.px(x, y, lamp)

    # The Reaction Wheel: a heavy brass wheel, seen from its side through a slit.
    a = casing("block/reaction_wheel_end")
    a.round(8, 8, 0, 6.6, DARK, 1, 3, "bowl")
    a.round(8, 8, 3.9, 6, BRASS, 2, 5)
    for x, y in ((7, 3), (8, 3), (7, 4), (8, 4), (7, 11), (8, 11), (7, 12), (8, 12)):
        pass
    for k in range(3, 13):
        a.px(k, 7, BRASS[4] if k < 8 else BRASS[3])
        a.px(k, 8, BRASS[2])
        a.px(7, k, BRASS[4] if k < 8 else BRASS[3])
        a.px(8, k, BRASS[2])
    a.round(8, 8, 0, 2.3, STEEL, 4, 8, "dome")
    a.px(7, 7, ORANGE[5])
    a.px(8, 7, ORANGE[4])
    a.px(7, 8, ORANGE[4])
    a.px(8, 8, ORANGE[2])
    a = casing("block/reaction_wheel")
    a.hole(2, 4, 13, 11, DARK, 2)
    a.rect(2, 11, 13, 11, STEEL[7])
    for x in range(3, 13):
        t = abs(x - 7) / 6
        k = 5 - round(3 * t)
        a.px(x, 5, BRASS[k])
        a.px(x, 6, BRASS[min(6, k + 1)])
        a.px(x, 7, BRASS[k])
        a.px(x, 8, BRASS[k])
        a.px(x, 9, BRASS[max(0, k - 1)])
        a.px(x, 10, BRASS[max(0, k - 2)])
    for x in (3, 5, 8, 11):
        a.rect(x, 7, x, 8, ORANGE[3] if x in (5, 8) else ORANGE[1])
    a.rect(4, 2, 11, 2, STEEL[3])
    a.rect(4, 13, 11, 13, STEEL[3])

    # Ballast: water behind a round window.
    a = casing("block/ballast_tank", HULL, 4)
    a.round(8, 8, 5, 6.6, HULL, 2, 7)
    a.round(8, 8, 0, 5, BLUE, 1, 1, "flat")
    water = [("..a..a..", 6, 1), ("aabbaabb", 7, 2), ("bbccbbcc", 8, 3)]
    for y in range(3, 13):
        for x in range(3, 13):
            if math.hypot(x + 0.5 - 8, y + 0.5 - 8) < 5:
                wave = 6 if x % 6 < 3 else 7
                a.px(x, y, DARK[3] if y < wave else BLUE[5] if y == wave else BLUE[4] if y == wave + 1 else BLUE[3]
                     if y < 11 else BLUE[2])
    a.px(5, 5, HULL[7])
    a.px(6, 4, HULL[7])
    a.px(9, 10, BLUE[5])
    a.px(6, 11, BLUE[4])
    a = casing("block/ballast_tank_end", HULL, 4)
    a.hole(3, 3, 12, 12, DARK, 1)
    for y in (4, 6, 8, 10):
        a.rect(3, y, 12, y, HULL[5])
        a.rect(3, y + 1, 12, y + 1, HULL[2])
    a.rect(12, 3, 12, 12, HULL[6])
    a.rect(3, 12, 12, 12, HULL[6])

    # The Pump: an impeller, and pipes at its ends.
    a = casing("block/pump", HULL, 4)
    a.round(8, 8, 5.2, 6.8, STEEL, 3, 8)
    a.round(8, 8, 0, 5.2, DARK, 1, 3, "bowl")
    for y in range(16):
        for x in range(16):
            dx, dy = x + 0.5 - 8, y + 0.5 - 8
            r = math.hypot(dx, dy)
            if 1.2 < r < 4.9:
                turn = (math.atan2(dy, dx) + r * 0.32) % (math.pi / 2.5)
                if turn < 0.62:
                    a.px(x, y, BLUE[4] if turn > 0.36 else BLUE[2])
    a.round(8, 8, 0, 1.7, BRASS, 3, 6, "dome")
    a = casing("block/pump_end", HULL, 4)
    a.round(8, 8, 3.2, 6, STEEL, 3, 8)
    a.round(8, 8, 0, 3.2, DARK, 0, 3, "bowl")
    for k in range(8):
        a.px(int(8 + 4.7 * math.cos(k * math.pi / 4 + 0.39)), int(8 + 4.7 * math.sin(k * math.pi / 4 + 0.39)), STEEL[2])

    # Artificial Gravity: rings that sink into the floor.
    a = casing("block/artificial_gravity_top", STEEL, 5)
    a.round(8, 8, 0, 6.8, DARK, 2, 3, "bowl")
    for r in (6, 4, 2):
        a.round(8, 8, r - 0.75, r + 0.1, CYAN, 1, 1, "flat")
    a.round(8, 8, 6.2, 7, STEEL, 3, 7)
    a = casing("block/artificial_gravity_side", STEEL, 5)
    a.hole(2, 3, 13, 12, DARK, 2)
    a.rect(2, 12, 13, 12, STEEL[7])
    arrow = ["a....a", ".a..a.", "..aa.."]
    for y in (4, 8):
        a.stamp(5, y, arrow, a=CYAN[1])
    top = strip("block/artificial_gravity_top_glow", 6, 3)
    side = strip("block/artificial_gravity_side_glow", 6, 3)
    for i in range(6):
        for k, r in enumerate((6, 4, 2)):
            lit = [6, 5, 4, 3, 3, 3][(i - 2 * k) % 6]
            top[i].round(8, 8, r - 0.75, r + 0.1, CYAN, lit, lit, "flat")
        top[i].round(8, 8, 0, 0.8, CYAN, 6, 6, "flat")
        for k, y in enumerate((4, 8)):
            lit = [6, 5, 4, 3, 3, 3][(i - 3 * k) % 6]
            side[i].stamp(5, y, arrow, a=CYAN[lit])

    # Life Support: a fan that turns, and bottles of oxygen behind bars.
    def fan(art, turned, blade, ring):
        art.round(8, 8, 0, 5.4, DARK, 1, 2, "bowl")
        for y in range(16):
            for x in range(16):
                dx, dy = x + 0.5 - 8, y + 0.5 - 8
                r = math.hypot(dx, dy)
                if 1.3 < r < 5:
                    turn = (math.atan2(dy, dx) - r * 0.2 - turned) % (math.pi / 2)
                    if turn < 0.85:
                        art.px(x, y, blade[1] if turn > 0.5 else blade[0])
        art.round(8, 8, 0, 1.5, ring, 3, 6, "dome")
    a = casing("block/life_support_front", WHITE, 5)
    a.round(8, 8, 5.4, 6.8, WHITE, 1, 4)
    fan(a, 0.3, (CYAN[1], CYAN[2]), STEEL)
    frames = strip("block/life_support_front_glow", 8, 1)
    for i, frame in enumerate(frames):
        fan(frame, 0.3 + i * math.pi / 16, (CYAN[3], CYAN[4]), CYAN)
        frame.px(13, 2, GREEN[4])
    a.px(13, 2, GREEN[1])
    a = casing("block/life_support_side", WHITE, 5)
    a.hole(2, 3, 13, 12, DARK, 2)
    a.rect(2, 12, 13, 12, WHITE[7])
    for x in (3, 8):
        a.rect(x + 1, 4, x + 2, 4, STEEL[5])
        a.tube(x, 5, x + 3, 11, CYAN, 1, 5)
        a.px(x, 5, DARK[2])
        a.px(x + 3, 5, DARK[2])
        a.rect(x, 8, x + 3, 8, WHITE[6])
    a = casing("block/life_support_top", WHITE, 5)
    for y in (3, 6, 9, 12):
        a.rect(3, y, 12, y, DARK[2])
        a.rect(3, y + 1, 12, y + 1, WHITE[7])


# ---- tanks -----------------------------------------------------------------------------------------------------------

def tanks():
    for name, band in (("fuel_tank", ORANGE), ("oxidizer_tank", BLUE), ("endless_tank", VIOLET)):
        a = Art(f"block/{name}")
        for y in range(16):
            step = [7, 6, 6, 5, 0, 0, 0, 0, 0, 0, 0, 0, 5, 5, 4, 3][y]
            a.rect(0, y, 15, y, WHITE[step])
        for y in (1, 2, 3, 12, 13, 14):
            a.px(7, y, WHITE[3])
            a.px(8, y, WHITE[7])
        a.rect(0, 4, 15, 4, band[1])
        a.rect(0, 5, 15, 5, band[4])
        a.rect(0, 6, 15, 9, band[3])
        a.rect(0, 10, 15, 10, band[2])
        a.rect(0, 11, 15, 11, band[0])
        a.rect(0, 5, 15, 5, band[5])
        for x in (1, 14):
            a.rect(x, 7, x, 8, band[1])
            a.px(x, 9, band[5])
        a.rect(3, 6, 12, 9, DARK[1])
        a.rect(3, 6, 12, 6, DARK[0])
        a.rect(3, 9, 12, 9, band[5])
        a.rect(12, 6, 12, 9, band[4])
        a.rect(4, 7, 11, 8, DARK[3])
        if name == "endless_tank":
            frames = strip("block/endless_tank_glow", 8, 2)
            for i, frame in enumerate(frames):
                for x in range(8):
                    lit = [6, 5, 4, 3, 2, 3, 4, 5][(x - i) % 8]
                    frame.px(4 + x, 7, band[lit])
                    frame.px(4 + x, 8, band[max(lit - 1, 2)])
        else:
            for level in range(1, 9):
                g = Art(f"block/{name}_gauge_{level}")
                for x in range(level):
                    end = x == level - 1
                    g.px(4 + x, 7, band[6] if end else band[5])
                    g.px(4 + x, 8, band[5] if end else band[4])
    a = Art("block/tank_end")
    a.plate(0, 0, 15, 15, STEEL, 5)
    a.round(8, 8, 0, 7.4, WHITE, 2, 7, "dome")
    a.round(8, 8, 5.3, 6.1, WHITE, 5, 2)
    a.round(8, 8, 2, 3.4, STEEL, 3, 8)
    a.round(8, 8, 0, 2, DARK, 2, 5, "bowl")
    for x, y in ((1, 1), (14, 1), (1, 14), (14, 14)):
        a.px(x, y, STEEL[2])


# ---- engines ---------------------------------------------------------------------------------------------------------

def bell(a, x0, x1, rows, ramp_steps):
    """Rows of an engine's bell, with cooling channels, rounder towards its edges."""
    for y, (ramp, step) in zip(rows, ramp_steps):
        for x in range(x0, x1 + 1):
            t = (x + 0.5 - x0) / (x1 + 1 - x0)
            lit = math.cos((t - 0.36) * math.pi * 0.9)
            k = step + (1 if lit > 0.86 else 0 if lit > 0.45 else -1) - (1 if (x - x0) % 3 == 2 else 0)
            a.px(x, y, ramp[min(max(k, 0), len(ramp) - 1)])


def engines():
    a = Art("block/thruster_side")
    a.rect(0, 0, 15, 3, STEEL[5])
    a.rect(0, 0, 15, 0, STEEL[7])
    a.rect(0, 3, 15, 3, STEEL[2])
    a.rect(15, 0, 15, 3, STEEL[3])
    for x in (2, 6, 9, 13):
        a.px(x, 1, STEEL[8])
        a.px(x, 2, STEEL[2])
    for x in range(2, 14):
        t = (x - 2 + 0.5) / 12
        lit = math.cos((t - 0.36) * math.pi * 0.9)
        k = 1 if lit > 0.86 else 0 if lit > 0.45 else -1
        a.px(x, 4, DARK[2])
        a.px(x, 5, COPPER[4 + k])
        a.px(x, 6, COPPER[3 + k])
        a.px(x, 7, COPPER[4 + k])
        a.px(x, 8, COPPER[2 + k])
    a.rect(4, 4, 5, 8, STEEL[6])
    a.rect(5, 4, 5, 8, STEEL[3])
    a.rect(10, 4, 11, 8, STEEL[5])
    a.rect(11, 4, 11, 8, STEEL[2])
    a.tube(5, 9, 10, 10, STEEL, 1, 5)
    bell(a, 0, 15, (11, 12, 13), ((STEEL, 5), (BRASS, 4), (COPPER, 3)))
    bell(a, 0, 15, (14, 15), ((VIOLET, 2), (STEEL, 5)))

    a = Art("block/thruster_top")
    a.plate(0, 0, 15, 15, STEEL, 5)
    a.round(8, 8, 5.2, 6.8, STEEL, 2, 7)
    a.round(8, 8, 0, 5.2, STEEL, 2, 4, "bowl")
    for k in range(4, 12):
        a.px(k, k, STEEL[7])
        a.px(k, 15 - k, STEEL[6])
        a.px(k, k + 1, STEEL[2])
    a.round(8, 8, 0, 2.2, COPPER, 2, 6, "dome")
    for x, y in ((1, 1), (14, 1), (1, 14), (14, 14)):
        a.px(x, y, STEEL[2])

    def nozzle(name, ramp, rim, plate):
        a = Art(name)
        a.rect(0, 0, 15, 15, rim[5])
        for y in range(16):
            for x in range(16):
                r = max(abs(x - 7.5), abs(y - 7.5))
                lit = 1 if x + y > 16 else 0  # it is hollow
                a.px(x, y, rim[6] if r > 7 else rim[4] if r > 6 else ramp[(4 if r > 5 else 3 if r > 4 else 2) + lit - 1])
        a.round(8, 8, 0, 3.7, plate, 1, 3, "bowl")
        for k in range(6):
            an = k * math.pi / 3 + 0.26
            a.px(int(8 + 2.4 * math.cos(an)), int(8 + 2.4 * math.sin(an)), plate[5])
        a.rect(7, 7, 8, 8, plate[6])
    nozzle("block/thruster_nozzle", CHAR, STEEL, COPPER)
    nozzle("block/vacuum_engine_nozzle", DARK, HULL, VIOLET)

    a = Art("block/vacuum_engine_side")
    a.rect(0, 0, 15, 1, STEEL[5])
    a.rect(0, 0, 15, 0, STEEL[7])
    for x in (2, 6, 9, 13):
        a.px(x, 1, STEEL[2])
    a.rect(0, 2, 15, 5, GOLD[3])
    foil = ["cbabdcbabcabbacb", "babcbabcdbabcabb", "bcbabdbabcbabdba", "abcbbacbbabcbbab"]
    a.stamp(0, 2, foil, a=GOLD[2], b=GOLD[3], c=GOLD[5], d=GOLD[6])
    a.rect(0, 6, 15, 6, STEEL[2])
    bell(a, 0, 15, (7, 8), ((STEEL, 6), (STEEL, 5)))
    bell(a, 0, 15, (9, 10), ((HULL, 5), (HULL, 4)))
    bell(a, 0, 15, (11, 12, 13), ((HULL, 3), (VIOLET, 2), (VIOLET, 2)))
    bell(a, 0, 15, (14, 15), ((HULL, 2), (HULL, 5)))

    a = Art("block/gas_jets")
    a.plate(0, 0, 15, 15, WHITE, 5)
    a.plate(3, 3, 12, 12, WHITE, 5)
    for x, y in ((3, 3), (12, 3), (3, 12), (12, 12)):
        a.px(x, y, WHITE[1])
    a.stamp(4, 4, ["aa....aa", "a......a", "........", "........", "........", "........", "a......a", "aa....aa"],
            a=ORANGE[3])
    a.round(8, 8, 0, 2.3, STEEL, 3, 7, "dome")
    a = Art("block/gas_jets_nozzle")
    a.rect(0, 0, 15, 15, DARK[4])
    for y in range(0, 16):
        for x in range(16):
            a.px(x, y, DARK[5] if (x + y) % 6 in (0, 1) else DARK[4])
    a.round(8, 8, 0, 1.6, DARK, 0, 1, "bowl")
    a.rect(0, 2, 15, 2, STEEL[5])
    a.rect(0, 13, 15, 13, DARK[2])

    a = Art("block/propeller_side")
    a.plate(0, 0, 15, 15, STEEL, 5)
    a.plate(3, 3, 12, 12, STEEL, 5)
    a.rect(0, 1, 15, 1, BRASS[4])
    a.rect(0, 2, 15, 2, BRASS[2])
    for x in (4, 11):
        for y in (4, 11):
            a.px(x, y, STEEL[2])
    a.rect(5, 7, 10, 7, STEEL[2])
    a.rect(5, 8, 10, 8, STEEL[7])
    a.rect(5, 5, 10, 5, STEEL[2])
    a.rect(5, 6, 10, 6, STEEL[7])
    # Four blades of brass as one looks at them from the front: bright where they cut the air, with painted tips.
    a = Art("block/propeller_blade")
    a.rect(0, 0, 15, 15, BRASS[4])
    for along in range(16):
        out = min(along, 15 - along)
        for across, step in zip(range(5, 11), (6, 5, 4, 4, 3, 2)):
            tip = out == 1 or out == 0
            colour = ORANGE[min(step, 5)] if tip else WHITE[step] if out == 2 else BRASS[step - (out == 5 and step > 2)]
            back = 15 - across  # the far blades have their bright edge on the other side
            a.px(along, across if along > 7 else back, colour)
            a.px(across if along < 8 else back, along, colour)
    a = Art("block/propeller_hub")
    a.rect(0, 0, 15, 15, STEEL[4])
    a.stamp(0, 0, ["abbc", "bfgd", "bghd", "cdde"], a=STEEL[7], b=STEEL[6], c=STEEL[5], d=STEEL[4], e=STEEL[3],
            f=ORANGE[5], g=ORANGE[4], h=ORANGE[2])
    for y, k in ((0, 7), (1, 5), (2, 3), (3, 6), (4, 4)):  # its sides, from the tip on
        a.rect(8, y, 11, y, STEEL[k])

    a = Art("block/rudder")
    a.rect(0, 0, 15, 15, HULL[5])
    a.plate(0, 0, 15, 15, HULL, 5)
    for x in (4, 5):
        a.rect(x, 0, x, 15, HULL[2] if x == 4 else HULL[7])
    for y in (3, 8, 13):
        a.rect(1, y, 6, y, STEEL[7])
        a.rect(1, y + 1, 6, y + 1, STEEL[2])
        a.px(4, y, BRASS[5])
        a.px(4, y + 1, BRASS[3])
    for y in (5, 10):
        a.rect(8, y, 14, y, HULL[4])
        a.rect(8, y + 1, 14, y + 1, HULL[6])


# ---- landing, stages, home -------------------------------------------------------------------------------------------

def landing():
    a = Art("block/landing_leg")
    foil = ["abbcbaabcdbaabcb", "bbcdbabbcbbabbcd", "abcbbaabbabcbabb", "babbabcbabbcdbab", "bcbabbcdbabbcbba",
            "cdcbabbcbbabbabb", "bcbbabbabcbabbab", "abbabcbabcdbabcb", "babbcdbabbcbabbc", "bbabbcbabbabbabb",
            "abbabbabcbabbcba", "bcbabbabbcbabcdb", "cdbabcbabbabbbcb", "bcbabcdbabbcbabb", "abbabbcbabbcdbab", "babbabbabcbabcba"]
    a.stamp(0, 0, foil, a=GOLD[2], b=GOLD[3], c=GOLD[4], d=GOLD[6])
    a.rect(0, 0, 15, 0, GOLD[5])
    a.rect(0, 15, 15, 15, GOLD[1])
    for x in (4, 11):
        for y in (2, 8, 13):
            a.px(x, y, STEEL[2])
    a = Art("block/landing_leg_strut")
    a.tube(6, 0, 9, 15, WHITE, 2, 7)
    for x in list(range(0, 6)) + list(range(10, 16)):
        a.rect(x, 0, x, 15, WHITE[[6, 5, 4, 3][x % 4]])
    for y in (0, 6, 12):
        for x in range(16):
            k = [5, 4, 3, 2][(x - 6) % 4]
            a.px(x, y, ORANGE[k])
            a.px(x, y + 1, ORANGE[k - 1])
    a = Art("block/landing_leg_rod")
    for x in range(16):
        a.rect(x, 0, x, 15, STEEL[[8, 6, 3, 5][x % 4]])
    a = Art("block/landing_leg_foot")
    a.plate(0, 0, 15, 15, STEEL, 4)
    a.round(8, 8, 0, 6, STEEL, 3, 6, "bowl")
    a.round(8, 8, 2, 3, STEEL, 2, 5)

    a = Art("block/landing_wheel_tyre")
    a.rect(0, 0, 15, 15, DARK[2])
    a.round(8, 9, 4.4, 7.6, DARK, 1, 5)
    a.round(8, 9, 2.6, 4.4, STEEL, 3, 8)
    a.round(8, 9, 0, 2.6, STEEL, 2, 6, "bowl")
    a.rect(7, 8, 8, 9, ORANGE[3])
    a.px(7, 8, ORANGE[5])
    a = Art("block/landing_wheel_tread")
    a.rect(0, 0, 15, 15, DARK[3])
    for y in range(0, 16, 4):
        a.stamp(0, y, ["aaaaaaabbaaaaaaa", "cccccccbbccccccc", "ddddddebbedddddd", "bbbbbbbbbbbbbbbb"], a=DARK[4], b=DARK[0],
                c=DARK[3], d=DARK[2], e=DARK[3])

    a = Art("block/decoupler_end")
    a.plate(0, 0, 15, 15, STEEL, 5)
    a.round(8, 8, 4.6, 6.9, ORANGE, 1, 5)
    for k in range(8):
        an = k * math.pi / 4 + 0.39
        x, y = int(8 + 5.7 * math.cos(an)), int(8 + 5.7 * math.sin(an))
        a.px(x, y, WHITE[7])
    a.round(8, 8, 0, 4.6, DARK, 1, 3, "bowl")
    a.round(8, 8, 1.6, 2.6, STEEL, 2, 5)
    a = Art("block/decoupler_side")
    a.rect(0, 0, 15, 15, STEEL[5])
    for y, k in ((0, 7), (1, 6), (2, 5), (3, 2), (12, 7), (13, 6), (14, 5), (15, 2)):
        a.rect(0, y, 15, y, STEEL[k])
    for y in range(4, 12):
        for x in range(16):
            on = (x + y) % 8 < 4
            a.px(x, y, (ORANGE[5] if y == 4 else ORANGE[2] if y == 11 else ORANGE[4]) if on
                 else (DARK[4] if y == 4 else DARK[0] if y == 11 else DARK[2]))
    for x in (1, 5, 9, 13):
        a.px(x, 1, STEEL[2])
        a.px(x, 13, STEEL[2])
    a = Art("block/decoupler_fired_end")
    a.plate(0, 0, 15, 15, CHAR, 4)
    a.round(8, 8, 4.6, 6.9, CHAR, 1, 5)
    a.round(8, 8, 0, 4.6, DARK, 0, 2, "bowl")
    for x, y in ((3, 4), (12, 11), (5, 13), (11, 3), (2, 9)):
        a.px(x, y, ORANGE[2])
    a.px(4, 4, ORANGE[4])
    a.px(12, 12, ORANGE[4])
    a = Art("block/decoupler_fired_side")
    a.a[:] = PICTURES["block/decoupler_side"].a
    burnt = "0112112101121011"
    for x in range(16):
        reach = int(burnt[x]) + 5
        for y in range(16):
            if y < reach:
                a.px(x, y, CHAR[min(5, 1 + (y > 1) + (y > 3) + (reach - y < 2))])
    for x in (2, 6, 11, 14):
        a.px(x, int(burnt[x]) + 4, ORANGE[1])

    # Parachutes: a pack of orange and white cloth under two straps.
    def pack(name, body):
        a = casing(name, STEEL, 5)
        body(a)
        return a

    def cloth(a):
        for y in range(16):
            for x in range(16):
                dx, dy = x + 0.5 - 8, y + 0.5 - 8
                r = math.hypot(dx, dy)
                if r < 6.4:
                    k = int((math.atan2(dy, dx) + math.pi) / (math.pi / 4)) % 8
                    c = ORANGE if k % 2 else WHITE
                    step = (4 if k % 2 else 6) + (1 if dx + dy < -3 else -1 if dx + dy > 3 else 0)
                    a.px(x, y, c[min(step, len(c) - 1)])
        a.round(8, 8, 6.2, 7, STEEL, 2, 4)
        a.rect(2, 7, 13, 8, DARK[4])
        a.rect(2, 8, 13, 8, DARK[2])
        a.rect(7, 2, 8, 13, DARK[4])
        a.rect(8, 2, 8, 13, DARK[2])
        a.plate(6, 6, 9, 9, STEEL, 6)

    def bay(a):
        a.round(8, 8, 0, 6.4, DARK, 0, 3, "bowl")
        a.round(8, 8, 6.2, 7, STEEL, 2, 7)
        for k in range(3, 13):
            if k not in (7, 8):
                a.px(k, k, WHITE[4])
                a.px(k, 15 - k, WHITE[3])
        a.round(8, 8, 0, 2.2, STEEL, 3, 7, "dome")
    pack("block/parachute_top", cloth)
    pack("block/parachute_top_open", bay)
    g = Art("block/parachute_glow")
    g.rect(7, 7, 8, 8, GREEN[4])
    g.px(7, 7, GREEN[5])
    a = Art("block/parachute_side")
    a.plate(0, 0, 15, 15, STEEL, 5)
    for y in range(4, 12):
        for x in range(16):
            on = x // 4 % 2 == 0
            c = ORANGE if on else WHITE
            k = (4 if on else 5) + (1 if x % 4 == 0 else -1 if x % 4 == 3 else 0) + (1 if y == 4 else 0) - (1 if y > 9 else 0)
            a.px(x, y, c[min(k, len(c) - 1)])
    a.rect(0, 3, 15, 3, STEEL[2])
    a.rect(0, 12, 15, 12, STEEL[7])
    for x in (2, 13):
        a.px(x, 1, STEEL[2])
        a.px(x, 14, STEEL[2])
    a.rect(6, 6, 9, 9, STEEL[2])
    a.plate(6, 6, 9, 8, STEEL, 6)

    a = Art("block/landing_wheel_strut")
    a.plate(0, 0, 15, 15, WHITE, 5)
    a.rect(0, 4, 15, 4, ORANGE[4])
    a.rect(0, 5, 15, 5, ORANGE[3])
    for x in (5, 10):
        for y in (2, 12):
            a.px(x, y, WHITE[2])

    # The Control Seat: blue cloth, belts, and a panel at the left hand.
    def padded(name):
        a = Art(name)
        for y in range(16):
            for x in range(16):
                dx, dy = (x + 1) % 4, (y + 2) % 5
                a.px(x, y, CLOTH[1] if dx == 0 and dy == 0 else CLOTH[2] if dx == 0 or dy == 0
                     else CLOTH[4] if dx == 1 and dy < 4 or dy == 1 else CLOTH[3])
        return a
    padded("block/control_seat_cushion")
    a = padded("block/control_seat_back")
    for x in (5, 10):
        for y in range(16):
            a.px(x, y, ORANGE[3])
            a.px(x + 1, y, ORANGE[2] if x == 5 else ORANGE[4])
        a.rect(x, 5, x + 1, 5, STEEL[7])
        a.rect(x, 6, x + 1, 6, STEEL[4])
    a.rect(0, 0, 15, 0, CLOTH[5])
    a = Art("block/control_seat_frame")
    a.plate(0, 0, 15, 15, DARK, 4)
    a.rect(1, 1, 14, 1, DARK[5])
    a.rect(1, 14, 14, 14, DARK[2])
    a.rect(0, 8, 15, 8, DARK[2])
    a.rect(0, 9, 15, 9, DARK[5])
    a = Art("block/control_seat_grip")
    a.plate(0, 0, 15, 15, ORANGE, 4)
    a = Art("block/control_seat_panel")
    a.plate(0, 0, 15, 15, DARK, 4)
    g = Art("block/control_seat_panel_glow")
    g.rect(1, 1, 5, 7, CYAN[2])
    g.stamp(1, 1, ["....a", "...ab", "a.ab.", ".ab..", "b....", "ccccc", "aa..a"], a=CYAN[5], b=CYAN[4], c=CYAN[3])
    g.px(1, 9, GREEN[4])
    g.px(3, 9, ORANGE[4])
    g.px(5, 9, RED[4])


# ---- items -----------------------------------------------------------------------------------------------------------

def items():
    # A canister with a grip, a valve and a coloured belly.
    shape = ["................", "......hhhh......", ".....h.vv.h.....", ".....h.vv.h.....", "......kkkk......",
             ".....kllmmk.....", "....kllmmmdk....", "....kabbbcdk....", "....kabbbcdk....", "....kabbbcdk....",
             "....kabbbcdk....", "....kabbbcdk....", "....kllmmmdk....", "....kllmmmdk....", ".....kkkkkk.....",
             "................"]
    for name, c in (("canister", STEEL[3:]), ("fuel_canister", ORANGE[1:]), ("oxygen_canister", BLUE[1:])):
        a = Art("item/" + name)
        empty = name == "canister"
        a.stamp(0, 0, shape, h=STEEL[3], v=BRASS[4], k=STEEL[1], l=WHITE[6], m=WHITE[4], d=WHITE[2],
                a=c[1] if empty else c[4], b=c[1] if empty else c[3], c=c[0] if empty else c[2])
        a.px(7, 2, BRASS[5])
        a.px(6, 1, STEEL[5])
        a.px(7, 1, STEEL[5])
        a.px(5, 5, STEEL[2])
        a.px(6, 5, WHITE[7])
        a.px(5, 6, WHITE[7])
        if empty:
            a.stamp(5, 7, ["dddde", "deeef", "deeef", "deeef", "effff"], d=DARK[2], e=DARK[3], f=DARK[4])
        elif name == "fuel_canister":
            a.stamp(6, 7, [".a..", "aab.", "abca", ".ca.", "...."], a=c[5], b=WHITE[7], c=c[5])
            a.px(8, 7, c[4])
        else:
            a.stamp(6, 8, [".ab.", "a..b", ".bb."], a=WHITE[7], b=c[5])
            a.px(7, 7, c[4])
        a.px(4, 13, STEEL[1])
        a.px(11, 13, STEEL[1])

    k, l = STEEL[1], STEEL[2]
    colours = dict(k=k, l=l, a=WHITE[7], b=WHITE[6], c=WHITE[5], d=WHITE[4], e=WHITE[3], f=WHITE[2], g=WHITE[1],
                   o=ORANGE[4], p=ORANGE[3], q=ORANGE[2], s=STEEL[4], t=STEEL[6], u=STEEL[3], x=CYAN[4], y=CYAN[2],
                   r=RED[3], n=GREEN[4], v=GOLD[6], w=GOLD[5], z=GOLD[4], i=GOLD[3], j=GOLD[2], h=GOLD[1])
    Art("item/space_helmet").stamp(0, 0, [
        "................", "....kkkkkkkk....", "...kabbbbccdk...", "..kabbbbcccdek..", ".kabkkkkkkkkdek.",
        ".kbkwvvwzziihkek", ".kbkvvwzziijhkfk", "kokkvwzziijjhkko", "kpkkwzziijjhhkkp", ".kbkzziijjhhhkfk",
        ".kckhhhhhhhhkkfk", ".kccckkkkkkkeffk", "..kddddeeeeffgk.", "...ksttttttsuk..", "...kussssssuuk..",
        "....kkkkkkkkk..."], **colours)
    Art("item/space_suit").stamp(0, 0, [
        "................", "...kkk....kkk...", "..kabcksskcdek..", ".kabbccttccddek.", ".kabbbbccccddek.",
        "kabkbkkkkkkdkdek", "kabkbkxykrkdkdek", "kookbkyxknkdkppk", "kbckbkkkkkkdkefk", "kbckcccccdddkefk",
        "kstkbbckkcdekstk", "kuskbbcccdeeksuk", ".kk.kstttsuk.kk.", "....kbbccdek....", "....kccddeek....",
        "....kkkkkkkk...."], **colours)
    Art("item/space_trousers").stamp(0, 0, [
        "................", "...kkkkkkkkkk...", "...ksttttttsuk..", "...kabbbbccdek..", "...kabbbccddek..",
        "...kabbckkcdek..", "...kabck.kcdek..", "...koopk.koppk..", "...kabck.kcdek..", "...kstsk.kstuk..",
        "...kabck.kcdek..", "...kbbck.kcdek..", "...kbbck.kcdek..", "...kccdk.kdeek..", "...kkkkk.kkkkk..",
        "................"], **colours)
    Art("item/space_boots").stamp(0, 0, [
        "................", "................", "................", "..kkkkk..kkkkk..", "..kabck..kabdk..",
        "..kabck..kabdk..", "..koopk..koopk..", "..kabck..kabdk..", ".kkabck.kkabdk..", "kabbbck.kabbdek.",
        "kbbbccdkkbbcdek.", "ksttttskksttusk.", "kuuuuuukkuuuuuk.", "kkkkkkkkkkkkkkk.", "................",
        "................"], **colours)


# ---- the suit, worn ---------------------------------------------------------------------------------------------------

def suit():
    def cloth(a, x0, y0, width, height, step=5):
        """One side of an arm, a leg or the body."""
        for y in range(height):
            for x in range(width):
                k = step + (1 if x == 0 or y == 0 else 0) - (1 if x == width - 1 else 0) - (1 if y > height * 0.7 else 0)
                a.px(x0 + x, y0 + y, WHITE[k])

    def round_it(a, x0, width, y, colours):
        for x in range(x0, x0 + width):
            a.px(x, y, colours[1] if (x - x0) % 4 < 3 else colours[0])

    a = Art("entity/equipment/humanoid/space_suit", 64, 32)
    # The helmet: right, front, left, back; its top and its underside.
    for x in (0, 8, 16, 24):
        cloth(a, x, 8, 8, 8, 6)
    cloth(a, 8, 0, 8, 8, 6)
    a.rect(16, 0, 23, 7, DARK[2])
    a.rect(11, 0, 12, 7, ORANGE[4])
    a.rect(12, 0, 12, 7, ORANGE[3])
    a.rect(27, 8, 28, 13, ORANGE[3])
    a.rect(27, 8, 27, 13, ORANGE[4])
    for x in range(0, 32):
        a.px(x, 15, STEEL[5] if x % 2 else STEEL[4])
        a.px(x, 14, STEEL[7])
    a.stamp(8, 8, ["abbbbbbc", "bkkkkkkc", "kvvwzzik", "kvwzziik", "kwzziijk", "kzziijhk", "ckkkkkkd"], a=WHITE[7], b=WHITE[6],
            c=WHITE[4], d=WHITE[3], k=STEEL[1], v=GOLD[6], w=GOLD[5], z=GOLD[4], i=GOLD[3], j=GOLD[2], h=GOLD[1])
    for x0, near in ((0, 7), (16, 0)):  # the visor goes round to its sides, and there are lamps
        for y, k in ((10, 4), (11, 3), (12, 3), (13, 2)):
            a.px(x0 + near, y, GOLD[k])
        a.px(x0 + near, 9, STEEL[1])
        a.px(x0 + near, 14, STEEL[1])
        a.rect(x0 + abs(near - 1), 9, x0 + abs(near - 1), 14, STEEL[1])
        a.stamp(x0 + 2 + (near == 0), 10, ["sst", "sop", "tpu"], s=STEEL[6], t=STEEL[4], u=STEEL[3], o=ORANGE[5], p=ORANGE[3])
    # The body.
    cloth(a, 20, 16, 8, 4, 6)
    cloth(a, 28, 16, 8, 4, 3)
    for x, width in ((16, 4), (20, 8), (28, 4), (32, 8)):
        cloth(a, x, 20, width, 12)
        a.rect(x, 30, x + width - 1, 30, STEEL[6])
        a.rect(x, 31, x + width - 1, 31, STEEL[3])
    a.stamp(20, 20, ["..stts..", "...uu...", ".kkkkkk.", ".kxxyrk.", ".kxyygk.", ".kkkkkk.", "..k..k..", "..l..l.."],
            k=DARK[3], l=STEEL[6], s=STEEL[7], t=STEEL[5], u=STEEL[4], x=CYAN[5], y=CYAN[3], r=RED[4], g=GREEN[4])
    a.stamp(32, 20, [".kkkkkk.", "kabbbbck", "kbwwwwck", "kboooock", "kbkkkkck", "kbdddkck", "kbkkkkck", "kbdddkck", "kbkkkkck",
                     "kccccckk", ".kkkkkk."], k=STEEL[2], a=WHITE[7], b=WHITE[5], c=WHITE[3], w=WHITE[4], o=ORANGE[4], d=CYAN[4])
    # The arms: a joint at the elbow, a band, a glove.
    cloth(a, 44, 16, 4, 4, 6)
    a.rect(48, 16, 51, 19, STEEL[3])
    for x in (40, 44, 48, 52):
        cloth(a, x, 20, 4, 12)
    round_it(a, 40, 16, 23, (ORANGE[3], ORANGE[4]))
    for y, colours in ((25, (STEEL[4], STEEL[6])), (26, (WHITE[3], WHITE[4])), (27, (STEEL[4], STEEL[6])),
                       (29, (STEEL[5], STEEL[7])), (30, (STEEL[2], STEEL[4])), (31, (STEEL[2], STEEL[3]))):
        round_it(a, 40, 16, y, colours)
    # The boots.
    a.rect(8, 16, 11, 19, DARK[3])
    for x in (0, 4, 8, 12):
        cloth(a, x, 25, 4, 5)
    for y, colours in ((25, (ORANGE[3], ORANGE[4])), (29, (WHITE[2], WHITE[4])), (30, (STEEL[4], STEEL[6])),
                       (31, (DARK[2], DARK[4]))):
        round_it(a, 0, 16, y, colours)

    a = Art("entity/equipment/humanoid_leggings/space_suit", 64, 32)
    cloth(a, 4, 16, 4, 4, 6)
    for x in (0, 4, 8, 12):
        cloth(a, x, 20, 4, 12)
    for y, colours in ((22, (ORANGE[3], ORANGE[4])), (25, (STEEL[4], STEEL[6])), (26, (WHITE[3], WHITE[4])),
                       (27, (STEEL[4], STEEL[6]))):
        round_it(a, 0, 16, y, colours)
    for x, width in ((16, 4), (20, 8), (28, 4), (32, 8)):
        cloth(a, x, 26, width, 6)
        a.rect(x, 27, x + width - 1, 27, STEEL[6])
        a.rect(x, 28, x + width - 1, 28, STEEL[3])
    a.rect(23, 27, 24, 28, ORANGE[4])


# ---- cloth and the mod's icon ----------------------------------------------------------------------------------------

def others():
    # A canopy: its colour comes from the game. Four panels of cloth with seams, of threads that don't tear.
    a = Art("misc/canopy")
    for y in range(16):
        for x in range(16):
            k = 246 if (x // 2 + y // 2) % 2 else 238
            if x % 8 == 0 or y % 8 == 0:
                k = 205
            elif x % 8 == 7 or y % 8 == 1:
                k = 255
            a.px(x, y, (k, k, k))

    a = Art("../icon", 128, 128)
    rnd = np.random.default_rng(8)
    lattice = rnd.random((3, 32, 32, 32))

    def noise(p, which):
        """Smooth noise at a point, 0 to 1."""
        total, weight = 0.0, 0.0
        for octave, share in ((1.6, 1.0), (3.3, 0.5), (7.1, 0.25)):
            q = np.asarray(p) * octave + 9
            i = np.floor(q).astype(int)
            f = q - i
            f = f * f * (3 - 2 * f)
            value = 0.0
            for corner in range(8):
                c = [(corner >> k) & 1 for k in range(3)]
                w = math.prod(f[k] if c[k] else 1 - f[k] for k in range(3))
                value += w * lattice[which][tuple((i + c) % 32)]
            total += share * value
            weight += share
        return total / weight

    big = 2  # it is drawn in pixels of two by two
    light = np.array((-0.62, 0.55, 0.56))

    def dot(x, y, colour):
        a.rect(x * big, y * big, x * big + big - 1, y * big + big - 1, colour)
    night = ramp("05060f 080b1a 0c1228 121a38")
    for y in range(64):
        for x in range(64):
            dot(x, y, night[min(3, int(3.2 * max(0, 1 - math.hypot(x - 20, y - 66) / 62)))])
    for x, y, k in ((5, 6, 2), (13, 14, 1), (24, 4, 2), (33, 10, 1), (40, 3, 1), (60, 30, 2), (56, 41, 1), (3, 22, 1), (29, 18, 0),
                    (61, 52, 1), (45, 30, 0), (52, 57, 0), (18, 7, 0), (9, 29, 0)):
        dot(x, y, ((92, 104, 150), (150, 166, 214), (240, 244, 255))[k])

    sea, land = ramp("071a45 0c2c70 1547a4 2468d2 3f8cee"), ramp("12351c 1f5a2b 33833a 56a84a 86c763")
    sand, cloud = ramp("4a3a22 77602f a88c48 d0b569 e8d592"), ramp("5b6b94 93a3c8 c6d2ea eaf1fb ffffff")
    cx, cy, radius = 22, 62, 38
    for y in range(64):
        for x in range(64):
            dx, dy = (x + 0.5 - cx) / radius, -(y + 0.5 - cy) / radius
            r = math.hypot(dx, dy)
            if r < 1:
                n = np.array((dx, dy, math.sqrt(1 - r * r)))
                lit = max(0.0, float(n @ light))
                k = min(4, int(5 * lit ** 0.7))
                ground = noise(n * 1.15, 0)
                colours = land if ground > 0.56 else sand if ground > 0.535 else sea
                if noise(n * np.array((1.6, 4.2, 1.6)), 1) > 0.6:
                    colours = cloud
                dot(x, y, mix(colours[k], (120, 190, 255), 0.55 * max(0, r - 0.86) / 0.14))
            elif r < 1.1:
                k = (1.1 - r) / 0.1 * max(0.15, min(1, 0.45 + 0.8 * (dy * light[1] + dx * light[0])))
                dot(x, y, mix(night[1], (110, 185, 255), 0.75 * k))
    for y in range(64):
        for x in range(64):
            dx, dy = (x + 0.5 - 53) / 6.5, -(y + 0.5 - 10.5) / 6.5
            r = math.hypot(dx, dy)
            if r < 1:
                n = np.array((dx, dy, math.sqrt(1 - r * r)))
                lit = max(0.0, float(n @ light))
                k = min(6, int(1 + 6 * lit))
                if noise(n * 1.7, 2) < 0.44:
                    k = max(0, k - 2)
                dot(x, y, MOON[k])
    # The ship on its way.
    rocket = ["......ww....", ".....wab....", "....waabb...", "....wabbc...", "....abbcc...", "....akkcc...", "....akkcc...",
              "....abbcc...", "....ooopp...", "....abbcc...", "....abbcc...", "...oabbccp..", "..ooabbccpp.", "..oo.ddd.pp.",
              "..o..efe..p.", ".....fgf....", ".....fgf....", "......f.....", "......f....."]
    turned = {}
    for j, row in enumerate(rocket):
        for i, c in enumerate(row):
            if c != ".":
                turned[(i, j)] = c
    colours = dict(w=WHITE[7], a=WHITE[6], b=WHITE[5], c=WHITE[2], k=CYAN[4], o=ORANGE[4], p=ORANGE[2], d=STEEL[3], e=ORANGE[5],
                   f=ORANGE[4], g=GOLD[6])
    angle = math.radians(33)
    for y in range(64):
        for x in range(64):
            dx, dy = (x + 0.5 - 36) / 1.5, (y + 0.5 - 29) / 1.5
            u = dx * math.cos(angle) + dy * math.sin(angle) + 6
            v = -dx * math.sin(angle) + dy * math.cos(angle) + 9.5
            c = turned.get((int(math.floor(u)), int(math.floor(v))))
            if c:
                dot(x, y, colours[c])


GROUPS = [walls, moon, machines, tanks, engines, landing, items, suit, others]


def main():
    for group in GROUPS:
        group()
    check = "--check" in sys.argv
    wrong = []
    for name, art in PICTURES.items():
        file = OUT / ("textures/" + name + ".png")
        data = io.BytesIO()
        Image.fromarray(art.a, "RGBA").save(data, "PNG", optimize=True)
        moves = json.dumps({"animation": art.moves}, indent=2) + "\n" if art.moves else None
        meta = file.with_name(file.name + ".mcmeta")
        if check:
            same = file.exists() and np.array_equal(np.asarray(Image.open(file).convert("RGBA")), art.a)
            if not same or (meta.read_text("utf-8") if meta.exists() else None) != moves:
                wrong.append(name)
            continue
        file.parent.mkdir(parents=True, exist_ok=True)
        if not file.exists() or not np.array_equal(np.asarray(Image.open(file).convert("RGBA")), art.a):
            file.write_bytes(data.getvalue())
        if moves:
            meta.write_text(moves, "utf-8")
        elif meta.exists():
            meta.unlink()
    if wrong:
        sys.exit("not as draw.py draws them: " + ", ".join(wrong))
    print(f"{len(PICTURES)} pictures")


main()
