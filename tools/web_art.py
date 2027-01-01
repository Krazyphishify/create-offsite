"""Draws the phone page's art into index.html: python3 tools/web_art.py (needs Pillow). Shares its brushes with streamdeck/art.py."""
import base64
import io
import math
import re
import sys
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).parent.parent
sys.path.insert(0, str(ROOT / "streamdeck"))
from art import AMBER, BRASS, CARD, CLEAR, GREEN, IRON, RED, SCREEN, STONE, WOOD, Art, engine  # noqa: E402

PAGE = ROOT / "src/main/resources/offsite_web/index.html"
pieces = {}


def keep(name, a, box=None):
    image = Image.new("RGBA", (a.w, a.h))
    image.putdata([(0, 0, 0, 0) if p == CLEAR else (*p, 255) for row in a.p for p in row])
    image = image.crop(box or (0, 0, a.w, a.h))
    data = io.BytesIO()
    image.quantize(64, method=Image.Quantize.FASTOCTREE, dither=Image.Dither.NONE).save(data, "PNG", optimize=True)
    pieces[name] = base64.b64encode(data.getvalue()).decode()


def planks():
    a = Art(21, 96, 48)
    for y in range(48):
        row = y // 12
        for x in range(96):
            seam = y % 12 == 11 or (x + row * 41) % 96 == 0
            grain = a.r.random() < .1 or math.sin(x * math.pi / 24 + row * 2) * math.sin(y * 1.9 + math.sin(x * math.pi / 48)) > .8
            a.set(x, y, "#150e0a" if seam else ("#241911" if grain else "#2a1d14" if row % 2 else "#2e2017"))
            if (x + row * 41) % 96 in (3, 93) and y % 12 in (2, 8):
                a.set(x, y, "#4a3a2c")
    keep("planks", a)


def frame(name, ramp, fill):
    """Cut in nine: 7 pixel corners, and sides that repeat."""
    a = Art(22, 30, 30, fill)
    for i, shade in enumerate((None, 4, 3, 1, None)):
        for k in range(i, 30 - i):
            wear = a.r.choice((0, 0, 0, 1, -1)) if shade == 3 else 0
            light, dark = ("#120d0a",) * 2 if shade is None else (ramp[min(5, shade + wear)], ramp[max(0, shade - 1 + wear)])
            a.set(k, i, light), a.set(i, k, light), a.set(k, 29 - i, dark), a.set(29 - i, k, dark)
    for x in (0, 23):
        for y in (0, 23):
            a.box(x + 1, y + 1, x + 5, y + 5, ramp, 3)
            a.set(x + 3, y + 3, ramp[0]), a.set(x + 2, y + 2, ramp[5])
    keep(name, a)


def button(name, ramp, mid, pressed=False):
    a = Art(23, 18, 18, CLEAR)
    a.rect(1, 0, 16, 17, "#120d0a"), a.rect(0, 1, 17, 16, "#120d0a")
    a.rough(1, 1, 16, 16, ramp, mid, .12)
    top, low = (ramp[max(0, mid - 2)], ramp[min(5, mid + 1)]) if pressed else (ramp[min(5, mid + 2)], ramp[max(0, mid - 2)])
    a.rect(1, 1, 16, 1, top), a.rect(1, 1, 1, 16, top), a.rect(1, 16, 16, 16, low), a.rect(16, 1, 16, 16, low)
    if not pressed:
        a.rect(1, 15, 16, 15, ramp[max(0, mid - 1)])
    keep(name, a)


def screen(name, ramp):
    a = Art(24, 18, 18, SCREEN)
    a.outline(0, 0, 17, 17, "#120d0a")
    a.rect(1, 1, 16, 1, ramp[1]), a.rect(1, 1, 1, 16, ramp[1]), a.rect(1, 16, 16, 16, ramp[4]), a.rect(16, 1, 16, 16, ramp[3])
    a.rect(2, 2, 15, 2, "#0b0907")
    keep(name, a)


def lever(on):
    a = Art(3, 34, 34, CLEAR)
    a.cog(17, 18, 14, 11, STONE, .14 if on else 0)
    a.box(4, 24, 29, 32, STONE, 3)
    a.rect(9, 26, 24, 28, "#15120f"), a.rect(9, 29, 24, 29, STONE[5])
    tip = (26, 5) if on else (7, 5)
    a.line(16.5, 27, *tip, 5.5, lambda side, t: "#120d0a")
    a.line(16.5, 27, *tip, 3.6, lambda side, t: CARD[max(0, min(5, round(2.2 - side * 1.8)))] if t < .72 else IRON[max(0, min(5, round(3 - side * 2)))])
    a.disc(*tip, 4.6, "#120d0a")
    a.disc(*tip, 3.6, lambda x, y: (RED if on else STONE)[max(1 if on else 0, min(4, round(2.6 - (x - tip[0] + y - tip[1]) * .45)))])
    a.set(tip[0] - 1, tip[1] - 2, "#ffffff")
    keep("lever-" + ("on" if on else "off"), a)


def tube(on):
    a = Art(4, 27, 34, CLEAR)
    for y in range(0, 29):
        half = 11.5 if y > 7 else math.sqrt(max(0, 132 - ((8 - y) * 1.45) ** 2))
        for x in range(27):
            d = abs(x - 13)
            if d <= half:
                heat = max(0, 1 - math.hypot(x - 13, (y - 17) * .9) / 15) if on else 0
                a.set(x, y, "#1a0d08" if on else "#14110f")
                a.set(x, y, "#f2741f", heat * .75)
                if d > half - 1.2:
                    a.set(x, y, "#ffd9a8" if on else "#9aa4a6", .65)
    a.rect(4, 8, 4, 22, "#ffffff", .4), a.rect(5, 5, 5, 7, "#ffffff", .3)
    a.box(2, 28, 24, 32, BRASS, 3)
    a.rect(4, 30, 22, 30, BRASS[1])
    keep("tube-" + ("on" if on else "off"), a)


def gauge():
    a = Art(5, 50, 28, CLEAR)
    cx, cy, r = 24.5, 25, 22
    up = lambda x, y: y <= cy
    a.disc(cx, cy, r + 2, "#120d0a", when=up)
    a.disc(cx, cy, r + 1, lambda x, y: BRASS[max(1, min(5, round(3.2 - (x - cx + y - cy + 18) * .08)))], when=up)
    a.disc(cx, cy, r - 2, "#3a2714", when=up)
    a.disc(cx, cy, r - 3, lambda x, y: "#e4d3a6" if a.r.random() > .12 else "#d8c594", when=up)
    def scale(x, y):
        t = 1 - math.atan2(cy - y, x - cx) / math.pi
        return "#5f9a4a" if t < .4 else "#d99a2b" if t < .75 else "#c4402c"
    a.disc(cx, cy, r - 5, scale, inner=r - 8, when=up)
    for i in range(0, 16, 3):
        angle = math.pi * (1 - i / 15)
        for d in range(r - 9, r - 4):
            a.set(round(cx + math.cos(angle) * d), round(cy - math.sin(angle) * d), "#2c1e14")
    a.box(1, 25, 48, 27, BRASS, 2, False)
    keep("gauge", a)


def package():
    a = Art(9, 34, 27, CLEAR)
    x0, x1 = 2, 31
    a.rect(x0 + 2, 0, x1 - 2, 0, "#120d0a")
    for i in range(7):
        a.rect(x0 + 2 - i // 2, 1 + i, x1 - 2 + i // 2, 1 + i, "#120d0a")
        a.rect(x0 + 3 - i // 2, 1 + i, x1 - 3 + i // 2, 1 + i, CARD[5 if i == 0 else 4])
    a.outline(x0 - 1, 7, x1 + 1, 25, "#120d0a")
    a.rough(x0, 8, x1, 24, CARD, 3, .18)
    a.rect(x0, 8, x1, 8, CARD[1]), a.rect(x1, 9, x1, 24, CARD[1]), a.rect(x0, 24, x1, 24, CARD[0]), a.rect(x0, 9, x0, 24, CARD[5])
    a.rect(15, 1, 18, 24, CARD[2]), a.rect(15, 1, 15, 24, CARD[5]), a.rect(18, 1, 18, 24, CARD[1])
    a.rect(x0, 15, x1, 16, "#7b2f22"), a.rect(x0, 15, x1, 15, "#b5513c")
    a.rect(16, 2, 17, 24, "#7b2f22"), a.rect(16, 2, 16, 24, "#b5513c")
    a.disc(17, 15, 2, "#b5513c"), a.set(16, 14, "#e58a70")
    a.rect(4, 18, 11, 22, "#efe3c4"), a.rect(5, 19, 9, 19, "#6a5a44"), a.rect(5, 21, 8, 21, "#9a8a70")
    keep("package", a)


def railway():
    a = Art(11, 96, 30)
    for y in range(30):
        a.rect(0, y, 95, y, ["#2c3c44", "#33454d", "#3d5158", "#4b6066", "#5d7072", "#71807b"][min(5, y // 4)])
    for x in range(96):
        turn = x * math.pi / 48
        hill = 19 - round(3 * math.sin(turn * 2) + 2 * math.sin(turn * 5 + 1))
        a.rect(x, hill, x, 24, "#33452f" if (x * 7 + hill) % 5 else "#3e5438")
    a.rect(0, 24, 95, 29, "#3b2b1d")
    for x in range(1, 96, 6):
        a.rect(x, 26, x + 3, 29, "#6a4a2b")
    a.rect(0, 25, 95, 25, "#b4bcc0"), a.rect(0, 26, 95, 26, "#5a626c")
    keep("railway", a)
    keep("engine", engine(), (5, 29, 52, 52))
    for name, ramp in (("go", GREEN), ("wait", AMBER), ("stop", RED), ("idle", STONE)):
        a = Art(1, 11, 23, CLEAR)
        a.rect(5, 9, 6, 22, "#24282d")
        a.disc(5, 5, 5, "#120d0a"), a.disc(5, 5, 4.3, lambda x, y: BRASS[4 if x + y < 10 else 1])
        a.disc(5, 5, 3, lambda x, y: ramp[max(0, min(4, round(4.2 - math.hypot(x - 4, y - 4) * .87)))] if name != "idle" else ramp[1])
        a.set(4, 4, "#ffffff")
        keep("signal-" + name, a)


def cogs():
    for name, r, teeth, ramp, hub in (("cog-brass", 15, 12, BRASS, STONE), ("cog-stone", 10, 8, STONE, BRASS)):
        a = Art(13, r * 2 + 3, r * 2 + 3, CLEAR)
        # Meant to turn, so keep the middle exactly in the middle.
        a.cog(r + 1, r + 1, r, teeth, ramp, 0, hub)
        keep(name, a)


if __name__ == "__main__":
    planks(), cogs(), gauge(), package(), railway()
    frame("frame-brass", BRASS, "#211812"), screen("frame-slot", STONE)
    button("button", STONE, 3), button("button-in", STONE, 1, True), button("gold", BRASS, 3), button("gold-in", BRASS, 2, True)
    screen("screen", BRASS)
    for flag in (True, False):
        lever(flag), tube(flag)
    css = ":root {\n" + "".join(f"\t--{n}: url(data:image/png;base64,{d});\n" for n, d in sorted(pieces.items())) + "}\n"
    page = PAGE.read_text()
    page, count = re.subn(r"(/\* Drawn by tools/web_art\.py\. \*/\n).*?(/\* End of drawings\. \*/)", lambda m: m[1] + css + m[2], page, flags=re.S)
    assert count == 1
    PAGE.write_text(page)
    print(len(pieces), "pieces,", len(css) // 1024, "KB")
