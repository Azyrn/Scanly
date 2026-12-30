"""Draws the app's own rubber stamps: python3 scripts/make_stamps.py (needs numpy, scipy, Pillow, potrace and Noto Sans).

Each one is drawn large, worn with random specks, and traced to a single outline, so that it is sharp at any size
and the paper shows through wherever there is no ink. The same seed gives the same files again.
"""
import pathlib
import re
import subprocess
import tempfile

import numpy as np
from PIL import Image, ImageDraw, ImageFont
from scipy.ndimage import gaussian_filter

OUT = pathlib.Path(__file__).parent.parent / "app/src/main/assets/stamps"
FONT = "/usr/share/fonts/noto/NotoSans-Black.ttf"
WIDTH = 2400


class Art:
    def __init__(self, height):
        self.height = height
        self.image = Image.new("L", (WIDTH, height), 0)
        self.draw = ImageDraw.Draw(self.image)
        self.letters = np.zeros((height, WIDTH), bool)

    def frame(self, inset, line, radius):
        self.draw.rounded_rectangle(
            (inset, inset, WIDTH - inset, self.height - inset), radius=radius, outline=255, width=line)

    def word(self, text, box, spread=1.0):
        """Letters as tall and wide as the box: their ink, not the font's line, so accents count too."""
        left, top, right, bottom = box
        font = ImageFont.truetype(FONT, 900)
        gap = 900 * 0.03 * spread
        width = sum(font.getlength(c) for c in text) + gap * (len(text) - 1)
        page = Image.new("L", (int(width) + 200, 1500), 0)
        pen, x = ImageDraw.Draw(page), 100
        for letter in text:
            pen.text((x, 100), letter, font=font, fill=255)
            x += font.getlength(letter) + gap
        ink = page.crop(page.getbbox()).resize((right - left, bottom - top), Image.LANCZOS)
        self.image.paste(255, (left, top), ink)
        self.letters[top:bottom, left:right] = True

    def line(self, points, width):
        self.draw.line(points, fill=255, width=width, joint="curve")
        for x, y in (points[0], points[-1]):
            self.draw.ellipse((x - width / 2, y - width / 2, x + width / 2, y + width / 2), fill=255)


def approuve():
    art = Art(1240)
    art.draw.ellipse((40, 40, WIDTH - 40, 1200), outline=255, width=64)
    art.draw.ellipse((140, 140, WIDTH - 140, 1100), outline=255, width=20)
    art.word("APPROUVÉ", (330, 420, WIDTH - 330, 830))
    art.line([(1090, 975), (1175, 1045), (1330, 905)], 46)
    for side in (-1, 1):
        x = WIDTH / 2 + side * 330
        art.line([(x, 960), (x + side * 270, 960)], 22)
        art.draw.ellipse((WIDTH / 2 + side * 170 - 26, 280 - 26, WIDTH / 2 + side * 170 + 26, 280 + 26), fill=255)
    art.draw.ellipse((WIDTH / 2 - 40, 240, WIDTH / 2 + 40, 320), fill=255)
    return art, "#1B7A3D"


def paye():
    art = Art(1100)
    art.draw.rounded_rectangle((40, 40, WIDTH - 40, 1060), radius=510, fill=255)
    art.draw.rounded_rectangle((120, 120, WIDTH - 120, 980), radius=430, fill=0)
    art.draw.rounded_rectangle((165, 165, WIDTH - 165, 935), radius=385, outline=255, width=20)
    art.word("PAYÉ", (560, 235, WIDTH - 560, 845), spread=2)
    for x in (380, WIDTH - 380):
        art.draw.regular_polygon((x, 590, 95), 4, rotation=0, fill=255)
    return art, "#1F4FA3"


def recu():
    art = Art(1180)
    cut = 170
    for inset, line in ((40, 60), (140, 20)):
        edge, foot = WIDTH - inset, art.height - inset
        corners = [(inset + cut, inset), (edge - cut, inset), (edge, inset + cut), (edge, foot - cut),
                   (edge - cut, foot), (inset + cut, foot), (inset, foot - cut), (inset, inset + cut)]
        art.draw.line(corners + corners[:2], fill=255, width=line, joint="curve")
    art.word("REÇU", (520, 270, WIDTH - 520, 890), spread=2)
    for x in range(560, WIDTH - 540, 160):
        art.draw.rounded_rectangle((x - 45, 945, x + 45, 967), radius=11, fill=255)
    return art, "#4A3C95"


def copie():
    art = Art(1100)
    back = (330, 40, WIDTH - 40, 790)
    front = (40, 270, WIDTH - 330, 1060)
    art.draw.rounded_rectangle(back, radius=70, outline=255, width=44)
    art.draw.rounded_rectangle([front[0] - 45, front[1] - 45, front[2] + 45, front[3] + 45], radius=110, fill=0)
    art.draw.rounded_rectangle(front, radius=70, outline=255, width=60)
    art.word("COPIE", (200, 420, WIDTH - 490, 910), spread=1.5)
    return art, "#4E5A66"


def urgent():
    art = Art(1000)
    art.frame(40, 70, 60)
    stripes = Image.new("L", art.image.size, 0)
    pen = ImageDraw.Draw(stripes)
    for x in range(-1190, WIDTH, 170):
        pen.polygon([(x, 1000), (x + 85, 1000), (x + 1085, 0), (x + 1000, 0)], fill=255)
    bars = Image.new("L", art.image.size, 0)
    for top in (150, 765):
        ImageDraw.Draw(bars).rectangle((160, top, WIDTH - 160, top + 85), fill=255)
    art.image.paste(255, (0, 0), Image.fromarray(np.minimum(np.array(stripes), np.array(bars))))
    art.word("URGENT", (190, 300, WIDTH - 190, 700), spread=1.5)
    return art, "#C4212C"


def worn(image, letters, seed):
    """Takes out specks where random noise peaks, larger ones in a few patches the rubber did not touch.

    A large one could turn a letter into another, so the [letters] only lose the small ones.
    """
    noise = np.random.default_rng(seed)
    shape = image.size[1], image.size[0]

    def cloud(size):
        field = gaussian_filter(noise.standard_normal(shape), size)
        return field / field.std()

    patches = cloud(170)
    specks = cloud(7) + np.where(letters, 0, 0.75) * patches > 3.35
    chips = (cloud(16) + 0.9 * patches > 3.5) & ~letters
    ink = np.array(image) > 127
    return ink & ~(specks | chips)


def traced(ink, colour):
    height, width = ink.shape
    with tempfile.TemporaryDirectory() as folder:
        source = pathlib.Path(folder, "ink.pbm")
        Image.fromarray(~ink).convert("1").save(source)
        svg = subprocess.run(
            ["potrace", "-b", "svg", "-u", "1", "--flat", "-t", "60", "-O", "1.2", "-o", "-", source],
            check=True, capture_output=True, text=True).stdout
    path = re.sub(r"\s+", " ", " ".join(re.findall(r'<path d="([^"]+)"', svg)))
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {width} {height}">'
            f'<path fill="{colour}" transform="matrix(1 0 0 -1 0 {height})" d="{path}"/></svg>\n')


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    for seed, make in enumerate((approuve, paye, recu, copie, urgent), start=11):
        drawing, colour = make()
        (OUT / f"{make.__name__}.svg").write_text(traced(worn(drawing.image, drawing.letters, seed), colour))
