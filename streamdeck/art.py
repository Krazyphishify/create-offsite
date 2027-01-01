"""Draws the Stream Deck key art: python3 streamdeck/art.py (needs Pillow). 72x72 pixels, and doubled for the @2x versions."""
import math
import random
from pathlib import Path
from PIL import Image

N = 72
OUT = Path(__file__).parent / "com.krazyphish.offsite.sdPlugin" / "imgs" / "keys"
BRASS = ["#5a3a1c", "#84592a", "#b27c36", "#d9a64c", "#f0cd78", "#fff0b8"]
STONE = ["#3b3e3c", "#555955", "#70756f", "#8d928a", "#a9aea4", "#c8ccc0"]
WOOD = ["#2c1e14", "#3a281a", "#4a3422", "#57402a", "#644b32"]
IRON = ["#1a1c20", "#2b2f35", "#40464e", "#5a626c", "#7c8690", "#a8b2ba"]
CARD = ["#6d4a2a", "#916539", "#b4854f", "#cda068", "#e0ba84", "#f0d3a2"]
GLOW = ["#5c1f0c", "#a8400f", "#f2741f", "#ffab4a", "#ffe2a0"]
RED = ["#3a0f0f", "#7a1a16", "#d8362a", "#ff7a60", "#ffd0b8"]
GREEN = ["#12300f", "#256b25", "#4cc04a", "#9af07c", "#e2ffc8"]
AMBER = ["#3d2708", "#8a5a10", "#f0a820", "#ffd45c", "#fff3bc"]
SCREEN = "#17130f"
# Stands for see-through.
CLEAR = (1, 2, 3)


def rgb(c):
    return tuple(int(c[i:i + 2], 16) for i in (1, 3, 5)) if isinstance(c, str) else c


class Art:
    def __init__(self, seed=1, w=N, h=N, fill="#000000"):
        self.w, self.h = w, h
        self.p = [[rgb(fill)] * w for _ in range(h)]
        self.r = random.Random(seed)

    def set(self, x, y, c, a=1.0):
        x, y = int(x), int(y)
        if 0 <= x < self.w and 0 <= y < self.h:
            c, old = rgb(c), self.p[y][x]
            self.p[y][x] = tuple(round(o + (n - o) * a) for o, n in zip(old, c))

    def rect(self, x0, y0, x1, y1, c, a=1.0):
        for y in range(y0, y1 + 1):
            for x in range(x0, x1 + 1):
                self.set(x, y, c, a)

    def rough(self, x0, y0, x1, y1, ramp, mid, chance=.22):
        for y in range(y0, y1 + 1):
            for x in range(x0, x1 + 1):
                step = self.r.choice((-1, 1)) if self.r.random() < chance else 0
                self.set(x, y, ramp[max(0, min(len(ramp) - 1, mid + step))])

    def box(self, x0, y0, x1, y1, ramp, mid=2, edge=True):
        """A raised block: lit from the top left."""
        self.rough(x0, y0, x1, y1, ramp, mid)
        self.rect(x0, y0, x1, y0, ramp[min(len(ramp) - 1, mid + 2)])
        self.rect(x0, y0, x0, y1, ramp[min(len(ramp) - 1, mid + 1)])
        self.rect(x1, y0, x1, y1, ramp[max(0, mid - 1)])
        self.rect(x0, y1, x1, y1, ramp[max(0, mid - 2)])
        if edge:
            self.outline(x0 - 1, y0 - 1, x1 + 1, y1 + 1, "#120d0a")

    def outline(self, x0, y0, x1, y1, c, a=1.0):
        self.rect(x0, y0, x1, y0, c, a), self.rect(x0, y1, x1, y1, c, a)
        self.rect(x0, y0 + 1, x0, y1 - 1, c, a), self.rect(x1, y0 + 1, x1, y1 - 1, c, a)

    def disc(self, cx, cy, r, c, a=1.0, inner=0.0, when=lambda x, y: True):
        for y in range(int(cy - r) - 1, int(cy + r) + 2):
            for x in range(int(cx - r) - 1, int(cx + r) + 2):
                d = math.hypot(x - cx, y - cy)
                if inner <= d <= r and when(x, y):
                    self.set(x, y, c(x, y) if callable(c) else c, a)

    def light(self, cx, cy, r, c, strength=.6):
        """A soft glow on whatever is already there."""
        for y in range(int(cy - r), int(cy + r) + 1):
            for x in range(int(cx - r), int(cx + r) + 1):
                d = math.hypot(x - cx, y - cy) / r
                if d < 1:
                    self.set(x, y, c, strength * (1 - d) ** 1.5)

    def line(self, x0, y0, x1, y1, width, shade):
        """shade(across from -1 to 1, along from 0 to 1) gives the colour."""
        length = math.hypot(x1 - x0, y1 - y0)
        for y in range(self.h):
            for x in range(self.w):
                t = ((x - x0) * (x1 - x0) + (y - y0) * (y1 - y0)) / length ** 2
                side = ((x - x0) * (y1 - y0) - (y - y0) * (x1 - x0)) / length / (width / 2)
                if 0 <= t <= 1 and abs(side) <= 1:
                    self.set(x, y, shade(side, t))

    def cog(self, cx, cy, r, teeth, ramp, turn=0.0, hub=BRASS):
        def solid(x, y):
            d, angle = math.hypot(x - cx, y - cy), math.atan2(y - cy, x - cx) + turn
            return d <= r - 3 or d <= r and math.cos(angle * teeth) > -.05
        for y in range(int(cy - r) - 2, int(cy + r) + 3):
            for x in range(int(cx - r) - 2, int(cx + r) + 3):
                if solid(x, y):
                    d = math.hypot(x - cx, y - cy)
                    lit = -(x - cx + y - cy) / (r * 1.5)
                    mid = 2 + round(lit * 1.4)
                    if r * .42 < d < r - 5 and math.cos((math.atan2(y - cy, x - cx) + turn) * 4) < .35:
                        self.set(x, y, "#15100c", .82)
                        continue
                    if self.r.random() < .15:
                        mid += self.r.choice((-1, 1))
                    self.set(x, y, ramp[max(0, min(len(ramp) - 1, mid))])
                elif any(solid(x + i, y + j) for i, j in ((1, 0), (-1, 0), (0, 1), (0, -1))):
                    self.set(x, y, "#120d0a")
        self.disc(cx, cy, r * .28, lambda x, y: hub[max(1, min(4, 3 - round((x - cx + y - cy) / 3)))])
        self.disc(cx, cy, 1.2, "#120d0a")

    def casing(self, ramp=BRASS):
        for y in range(N):
            row = (y - 4) // 8
            for x in range(N):
                seam = (y - 4) % 8 == 7 or (x + row * 29) % 43 == 0
                grain = self.r.random() < .18 or math.sin(x * .35 + row * 2.1) * math.sin(y * 1.9) > .8
                self.set(x, y, WOOD[0] if seam else WOOD[2 if grain else 1 + row % 2 * 2])
        for i in range(5):
            shade = (0, 3, 2, 2, 0)[i]
            for k in range(i, N - i):
                wear = self.r.choice((0, 0, 0, 1, -1)) if shade == 2 else 0
                up = 1 if 0 < i < 4 else 0
                self.set(k, i, ramp[shade + up + wear]), self.set(i, k, ramp[shade + up + wear])
                self.set(k, N - 1 - i, ramp[max(0, shade - up + wear)]), self.set(N - 1 - i, k, ramp[max(0, shade - up + wear)])
        for k in range(5, N - 5):
            self.set(k, 5, "#000000", .45), self.set(5, k, "#000000", .3)
        for cx in (0, N - 9):
            for cy in (0, N - 9):
                self.box(cx + 1, cy + 1, cx + 7, cy + 7, ramp, 3)
                self.disc(cx + 4, cy + 4, 1.5, ramp[1])
                self.set(cx + 3, cy + 3, ramp[5]), self.set(cx + 4, cy + 3, ramp[4])

    def plate(self, x0, y0, x1, y1, ramp=BRASS):
        """A dark display let into a metal rim. Text goes on it."""
        self.outline(x0 - 2, y0 - 2, x1 + 2, y1 + 2, "#120d0a")
        self.rect(x0 - 1, y0 - 1, x1 + 1, y0 - 1, ramp[1]), self.rect(x0 - 1, y0 - 1, x0 - 1, y1 + 1, ramp[1])
        self.rect(x0 - 1, y1 + 1, x1 + 1, y1 + 1, ramp[4]), self.rect(x1 + 1, y0 - 1, x1 + 1, y1 + 1, ramp[3])
        for y in range(y0, y1 + 1):
            self.rect(x0, y, x1, y, SCREEN if y % 2 else "#1d1813")
        self.rect(x0, y0, x1, y0, "#0b0907")

    def lamp(self, cx, cy, r, ramp, on):
        if on:
            self.light(cx, cy, r * 4, ramp[2], .65)
        self.disc(cx, cy, r + 2, "#120d0a")
        self.disc(cx, cy, r + 1.3, lambda x, y: BRASS[4 if x + y < cx + cy else 1])
        self.disc(cx, cy, r, lambda x, y: ramp[max(0, min(4, round(4.2 - math.hypot(x - cx + 1, y - cy + 1) * 2.6 / r)))] if on else ramp[1 if x + y < cx + cy - 1 else 0])
        self.set(cx - 1, cy - 1, "#ffffff", .9 if on else .35)

    def save(self, name):
        image = Image.new("RGB", (N, N))
        image.putdata([p for row in self.p for p in row])
        image = image.quantize(128, dither=Image.Dither.NONE)
        image.save(OUT / (name + ".png"), optimize=True)
        image.resize((N * 2, N * 2), Image.NEAREST).save(OUT / (name + "@2x.png"), optimize=True)


NAME = (7, 7, 64, 25)
STRIP = (7, 56, 64, 65)


def switch(on, loaded):
    a = Art(3)
    a.casing()
    a.cog(23, 48, 16, 11, STONE, .14 if on else 0)
    # The lever, on a stone block with a slot.
    a.box(9, 54, 34, 64, STONE, 3)
    a.rect(14, 56, 29, 58, "#15120f")
    a.rect(14, 59, 29, 59, STONE[5])
    tip = (31, 34) if on else (12, 34)
    a.line(21.5, 57, *tip, 5.5, lambda side, t: "#120d0a")
    a.line(21.5, 57, *tip, 3.6, lambda side, t: CARD[max(0, min(5, round(2.2 - side * 1.8)))] if t < .72 else IRON[max(0, min(5, round(3 - side * 2)))])
    if on:
        a.light(*tip, 13, GLOW[2], .6)
    a.disc(*tip, 4.6, "#120d0a")
    a.disc(*tip, 3.6, lambda x, y: (RED if on else STONE)[max(0 if not on else 1, min(4, round(2.6 - (x - tip[0] + y - tip[1]) * .45)))])
    a.set(tip[0] - 1, tip[1] - 2, "#ffffff", .8)
    # The nixie tube that says so.
    if on:
        a.light(52, 45, 24, GLOW[2], .55)
    for y in range(29, 60):
        half = 11 if y > 35 else math.sqrt(max(0, 121 - ((36 - y) * 1.55) ** 2))
        for x in range(40, 65):
            d = abs(x - 52)
            if d <= half:
                a.set(x, y, "#1a0d08" if on else "#14110f", .86)
                if d > half - 1.2:
                    a.set(x, y, "#ffd9a8" if on else "#9aa4a6", .6)
    if on:
        a.light(52, 46, 13, GLOW[2], .55)
    a.rect(44, 36, 44, 53, "#ffffff", .38), a.rect(45, 34, 45, 36, "#ffffff", .3)
    a.box(41, 59, 63, 64, BRASS, 3)
    a.rect(43, 61, 61, 61, BRASS[1])
    a.plate(*NAME)
    if not loaded:
        a.plate(*STRIP)
    a.save(("switch-on" if on else "switch-off") + ("" if loaded else "-unloaded"))


def sensor():
    a = Art(5)
    a.casing()
    cx, cy, r = 36, 54, 25
    up = lambda x, y: y <= cy
    a.disc(cx, cy, r + 2, "#120d0a", when=up)
    a.disc(cx, cy, r + 1, lambda x, y: BRASS[max(1, min(5, round(3.2 - (x - cx + y - cy + 20) * .07)))], when=up)
    a.disc(cx, cy, r - 2, "#3a2714", when=up)
    a.disc(cx, cy, r - 3, lambda x, y: "#e4d3a6" if a.r.random() > .12 else "#d8c594", when=up)
    def scale(x, y):
        t = 1 - math.atan2(cy - y, x - cx) / math.pi
        return "#5f9a4a" if t < .4 else "#d99a2b" if t < .75 else "#c4402c"
    a.disc(cx, cy, r - 5, scale, inner=r - 8, when=up)
    for i in range(16):
        angle = math.pi * (1 - i / 15)
        for d in range(r - 10 if i % 5 == 0 else r - 8, r - 4):
            a.set(round(cx + math.cos(angle) * d), round(cy - math.sin(angle) * d), "#2c1e14")
    a.disc(cx, cy, r - 3, "#ffffff", .22, when=lambda x, y: y <= cy and x + y < cx + cy - 24)
    for x in (9, 62):
        a.disc(x, 33, 2, lambda px, py: BRASS[4 if px + py < x + 33 else 1])
    a.plate(*NAME)
    a.plate(*STRIP)
    a.save("sensor")


def stock(low, picture):
    a = Art(7)
    a.casing()
    if picture:
        a.box(17, 5, 54, 39, STONE, 3)
        a.outline(18, 6, 53, 38, STONE[1])
        a.rect(19, 7, 52, 37, "#1b1714")
        for y in range(7, 38):
            for x in range(19, 53):
                if (x - 19) % 6 == 0 or (y - 7) % 6 == 0:
                    a.set(x, y, "#2b2420")
        a.light(35.5, 21, 18, RED[2] if low else "#e8b95a", .34)
        a.rect(19, 7, 52, 8, "#000000", .5), a.rect(19, 7, 20, 37, "#000000", .35)
        for x in (11, 60):
            a.lamp(x, 15, 3, RED, low)
            a.box(x - 2, 23, x + 2, 36, IRON, 3)
            for y in range(25, 35, 3):
                a.rect(x - 1, y, x + 1, y, IRON[1])
    else:
        a.cog(36, 34, 11, 9, STONE)
        a.plate(*NAME)
        a.lamp(11, 33, 2.6, RED, low), a.lamp(60, 33, 2.6, RED, low)
    # The flap counter's housing. The flaps are drawn live.
    a.box(5, 40, 66, 54, IRON, 2)
    a.rect(6, 42, 65, 52, "#0d0b0a")
    a.plate(*STRIP)
    a.save("stock" + ("-picture" if picture else "") + ("-low" if low else ""))


def saved(sent):
    a = Art(9)
    a.casing()
    # Belt under the package.
    a.rect(5, 50, 66, 53, "#211d1b")
    for x in range(5, 67):
        if (x + (2 if sent else 0)) % 5 < 2:
            a.set(x, 50, "#4a423c"), a.set(x, 51, "#39322d")
    for x in (10, 62):
        a.disc(x, 51, 3, lambda px, py: STONE[4 if px + py < x + 51 else 1])
    x0, x1 = 21, 51
    for i, y in enumerate(range(27, 34)):
        a.rect(x0 + 3 - i // 2, y, x1 - 3 + i // 2, y, CARD[5 if i == 0 else 4])
    a.rough(x0, 34, x1, 49, CARD, 3, .18)
    a.rect(x0, 34, x1, 34, CARD[1]), a.rect(x1, 35, x1, 49, CARD[1]), a.rect(x0, 49, x1, 49, CARD[0])
    a.rect(x0, 35, x0, 49, CARD[5])
    a.outline(x0 - 1, 33, x1 + 1, 50, "#120d0a")
    a.rect(x0 + 2, 26, x1 - 2, 26, "#120d0a")
    for i, y in enumerate(range(27, 34)):
        a.set(x0 + 2 - i // 2, y, "#120d0a"), a.set(x1 - 2 + i // 2, y, "#120d0a")
    a.rect(34, 27, 37, 49, CARD[2]), a.rect(34, 27, 34, 49, CARD[5]), a.rect(37, 27, 37, 49, CARD[1])
    a.rect(x0 + 1, 41, x1 - 1, 42, "#7b2f22"), a.rect(x0 + 1, 41, x1 - 1, 41, "#b5513c")
    a.rect(35, 28, 36, 49, "#7b2f22"), a.rect(35, 28, 35, 49, "#b5513c")
    a.disc(36, 41, 2, "#b5513c"), a.set(35, 40, "#e58a70")
    a.rect(24, 44, 31, 47, "#efe3c4"), a.rect(25, 45, 29, 45, "#6a5a44"), a.rect(25, 46, 28, 46, "#9a8a70")
    if sent:
        a.light(36, 39, 24, GREEN[2], .5)
        a.disc(36, 39, 10.5, "#0e1f0d"), a.disc(36, 39, 9.5, lambda x, y: GREEN[2 if x + y < 73 else 1])
        a.disc(36, 39, 9.5, GREEN[3], inner=8.4)
        for d in range(3):
            a.line(31, 38 + d, 35, 42 + d, 1.6, lambda s, t: "#f4ffe8"), a.line(35, 42 + d, 42, 34 + d, 1.6, lambda s, t: "#f4ffe8")
    for x in (11, 60):
        a.lamp(x, 36, 3, GREEN if sent else AMBER, sent)
    a.plate(*NAME)
    a.plate(*STRIP)
    a.save("saved-sent" if sent else "saved")


def engine():
    loco = Art(12, fill=CLEAR)
    loco.box(14, 38, 35, 45, IRON, 3), loco.rect(14, 41, 35, 41, BRASS[3]), loco.rect(20, 38, 20, 45, BRASS[2]), loco.rect(27, 38, 27, 45, BRASS[2])
    loco.box(15, 34, 18, 37, IRON, 2), loco.rect(14, 33, 19, 34, IRON[4])
    loco.disc(24, 36.5, 2.4, lambda x, y: BRASS[4 if x + y < 60 else 2], when=lambda x, y: y < 38)
    loco.box(36, 32, 48, 46, ["#3c0f0d", "#5e1a15", "#8a2a20", "#b04030", "#d06a50", "#f09a78"], 2)
    loco.rect(34, 30, 50, 31, IRON[3]), loco.rect(34, 30, 50, 30, IRON[5])
    loco.rect(39, 35, 45, 39, "#ffd98a"), loco.rect(39, 35, 45, 35, "#fff3c8"), loco.rect(42, 35, 42, 39, "#5e1a15")
    loco.rect(12, 46, 49, 47, IRON[1])
    loco.line(8, 49.5, 13, 45, 3, lambda s, t: BRASS[3])
    loco.disc(12.5, 41, 1.6, "#fff0b8")
    for x in (18, 27, 36, 45):
        loco.disc(x, 47, 3.4, "#120d0a"), loco.disc(x, 47, 2.6, lambda px, py: STONE[4 if px + py < x + 46 else 2]), loco.disc(x, 47, 1, "#7b2f22")
    loco.rect(18, 47, 45, 47, BRASS[4])
    return loco


def train(signal):
    a = Art(11)
    a.casing()
    # A window on the railway.
    a.outline(6, 27, 65, 54, "#120d0a")
    for y in range(28, 54):
        a.rect(7, y, 64, y, ["#33454d", "#3d5158", "#4b6066", "#5d7072", "#71807b"][min(4, (y - 28) // 5)])
    for x in range(7, 65):
        hill = 45 - round(3 * math.sin(x * .13) + 2 * math.sin(x * .31 + 1))
        a.rect(x, hill, x, 50, "#33452f" if (x * 7 + hill) % 5 else "#3e5438")
    a.rect(7, 50, 64, 53, "#3b2b1d")
    for x in range(8, 64, 5):
        a.rect(x, 51, x + 2, 53, "#6a4a2b")
    a.rect(7, 50, 64, 50, "#b4bcc0"), a.rect(7, 51, 64, 51, "#5a626c")
    if signal in ("go", "wait"):
        for x, y, r in ((15, 34, 2.6), (20, 31, 3.2), (27, 30.5, 2.6)) if signal == "go" else ((13, 32, 2), ):
            a.disc(x + 1, y + 1, r, "#8b9698", .7), a.disc(x, y, r, "#dfe6e4", .85)
    tilt = (lambda x: round((x - 30) * .16)) if signal == "off" else lambda x: 0
    loco = engine()
    for y in range(N):
        for x in range(N):
            if loco.p[y][x] != CLEAR:
                a.set(x, y + tilt(x), loco.p[y][x])
    a.rect(58, 36, 59, 49, "#24282d")
    ramp = {"go": GREEN, "wait": AMBER, "stop": RED, "off": RED, "idle": STONE}[signal]
    a.lamp(58.5, 33, 3, ramp, signal != "idle")
    a.outline(6, 27, 65, 54, "#120d0a")
    a.plate(*NAME)
    a.plate(*STRIP)
    a.save("train-" + signal)


def blank():
    a = Art(13)
    a.casing(STONE)
    a.cog(25, 47, 18, 13, BRASS)
    a.cog(52, 50, 13, 9, STONE, .3)
    a.plate(7, 9, 64, 29, STONE)
    a.plate(*STRIP, STONE)
    a.save("blank")


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    sensor(), blank()
    for flag in (True, False):
        switch(True, flag), switch(False, flag)
        stock(flag, True), stock(flag, False), saved(flag)
    for s in ("go", "wait", "stop", "off", "idle"):
        train(s)
