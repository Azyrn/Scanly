#!/usr/bin/env python3
"""Cuts STIX Two Math down to the equation font the app ships, and writes its metrics as Kotlin.

    scripts/make_math_font.py STIXTwoMath-Regular.ttf

The source is google/fonts ofl/stixtwomath. Taller brackets, roots and signs have no character of their own, so
they get private ones (U+E000 on); the layout reads every size from the generated table and never asks the phone.
"""
import sys
from pathlib import Path

from fontTools import subset
from fontTools.ttLib import TTFont

ROOT = Path(__file__).resolve().parent.parent
FONT = ROOT / "app/src/main/res/font/stix_two_math.ttf"
TABLE = ROOT / "app/src/main/java/com/skeler/scanely/core/text/math/MathMetricsTable.kt"
PRIVATE = 0xE000

RANGES = [
    (0x20, 0x7E), (0xA0, 0x17F), (0x370, 0x3FF), (0x2010, 0x2027), (0x2030, 0x2037), (0x2044, 0x2044),
    (0x2057, 0x2057), (0x20D0, 0x20EF), (0x2100, 0x214F), (0x2190, 0x21FF), (0x2200, 0x22FF), (0x2308, 0x230B),
    (0x231C, 0x231F), (0x2322, 0x2323), (0x23B0, 0x23B1), (0x23B4, 0x23B5), (0x23DC, 0x23E1), (0x24C8, 0x24C8), (0x2571, 0x2572), (0x25A0, 0x25CF), (0x25EF, 0x25EF),
    (0x2605, 0x2606), (0x2660, 0x2667), (0x266D, 0x266F), (0x2713, 0x2713), (0x2720, 0x2720), (0x27C2, 0x27C2), (0x27E6, 0x27EF),
    (0x27F5, 0x27FF), (0x2983, 0x2984), (0x29B5, 0x29B5), (0x29EB, 0x29EB), (0x2A00, 0x2A1C), (0x2A2F, 0x2A2F), (0x2A3F, 0x2A3F), (0x2A5E, 0x2A5E),
    (0x2A7D, 0x2AAE), (0x2AAF, 0x2ACC), (0x300, 0x30C), (0x338, 0x338), (0x1D400, 0x1D537), (0x1D538, 0x1D56B), (0x1D5A0, 0x1D5D3),
    (0x1D670, 0x1D6A5), (0x1D6A8, 0x1D755), (0x1D7CE, 0x1D7E1), (0x1D7F6, 0x1D7FF),
]
STRETCHED_UP = [ord(c) for c in "()[]{}|/\\"] + [
    0x2016, 0x2191, 0x2193, 0x2195, 0x21D1, 0x21D3, 0x21D5, 0x2223, 0x2225, 0x2308, 0x2309, 0x230A, 0x230B,
    0x27E6, 0x27E7, 0x27E8, 0x27E9, 0x27EA, 0x27EB, 0x23B0, 0x23B1, 0x221A,
    0x220F, 0x2210, 0x2211, 0x22C0, 0x22C1, 0x22C2, 0x22C3, *range(0x222B, 0x2234), *range(0x2A00, 0x2A07), 0x2A09, 0x2A0C,
]
STRETCHED_ACROSS = [
    0x302, 0x303, 0x30C, 0x20D6, 0x20D7, 0x2190, 0x2192, 0x2194, 0x21D0, 0x21D2, 0x21D4, 0x21A6, 0x21A9, 0x21AA,
    0x21BC, 0x21BD, 0x21C0, 0x21C1, 0x23DE, 0x23DF, 0x23DC, 0x23DD,
]


def main(source):
    font = TTFont(source)
    cmap = font.getBestCmap()
    wanted = {c for low, high in RANGES for c in range(low, high + 1) if c in cmap}
    math = font["MATH"].table
    private = {}

    def character(glyph):
        """The character that shows [glyph], a private one if the font gives it none."""
        if glyph not in private:
            own = next((c for c in wanted if cmap[c] == glyph), None)
            private[glyph] = own if own is not None else PRIVATE + sum(c >= PRIVATE and c < 0xF900 for c in private.values())
        return private[glyph]

    stretched = []
    for characters, coverage, constructions in (
        (STRETCHED_UP, math.MathVariants.VertGlyphCoverage, math.MathVariants.VertGlyphConstruction),
        (STRETCHED_ACROSS, math.MathVariants.HorizGlyphCoverage, math.MathVariants.HorizGlyphConstruction),
    ):
        for c in characters:
            if cmap[c] not in coverage.glyphs:
                continue
            how = constructions[coverage.glyphs.index(cmap[c])]
            sizes = [
                (character(v.VariantGlyph), v.AdvanceMeasurement)
                for v in how.MathGlyphVariantRecord
                if v.VariantGlyph != cmap[c]
            ]
            parts = [
                (character(p.glyph), p.StartConnectorLength, p.EndConnectorLength, p.FullAdvance, p.PartFlags & 1)
                for p in (how.GlyphAssembly.PartRecords if how.GlyphAssembly else [])
            ]
            stretched.append((c, sizes, parts))

    for table in font["cmap"].tables:
        if table.format == 12:
            table.cmap.update({c: g for g, c in private.items()})
        elif table.isUnicode() and table.format == 4:
            table.cmap.update({c: g for g, c in private.items() if c <= 0xFFFF})

    options = subset.Options()
    options.layout_features = []
    options.hinting = False
    options.name_IDs = [0, 1, 2, 3, 4, 5, 6, 13, 14]
    options.notdef_outline = True
    options.drop_tables += ["DSIG", "GSUB", "GPOS", "GDEF"]
    cut = subset.Subsetter(options)
    every = wanted | set(private.values())
    cut.populate(unicodes=every)
    cut.subset(font)
    font.save(FONT)
    write_table(TTFont(FONT), sorted(every), stretched)
    print(f"{FONT.name}: {FONT.stat().st_size // 1024} KB, {len(every)} characters, {len(private)} stretched glyphs")


def write_table(font, characters, stretched):
    cmap, glyphs, advances = font.getBestCmap(), font["glyf"], font["hmtx"]
    info = font["MATH"].table.MathGlyphInfo
    italic = values(info.MathItalicsCorrectionInfo, "ItalicsCorrection", "Coverage")
    accent = values(info.MathTopAccentAttachment, "TopAccentAttachment", "TopAccentCoverage")
    entries, last = [], None
    for c in characters:
        name = cmap[c]
        glyph = glyphs[name]
        top, bottom = getattr(glyph, "yMax", 0) or 0, getattr(glyph, "yMin", 0) or 0
        fields = [advances[name][0], top, bottom, italic.get(name, 0), accent.get(name, "")]
        while fields[-1] in ("", 0) and len(fields) > 3:
            fields.pop()
        # A character that follows on from the one before leaves out its number.
        entries.append(("" if last == c - 1 else f"{c:x}:") + ",".join(map(str, fields)))
        last = c
    rows = [
        f"{c:x}|{' '.join(f'{s:x},{size}' for s, size in sizes)}|{' '.join(','.join([f'{p[0]:x}', *map(str, p[1:])]) for p in parts)}"
        for c, sizes, parts in stretched
    ]
    TABLE.parent.mkdir(parents=True, exist_ok=True)
    TABLE.write_text(
        "package com.skeler.scanely.core.text.math\n\n"
        "// Written by scripts/make_math_font.py from the font it cuts. Do not edit.\n\n"
        "/** `character:advance,top,bottom,italic correction,accent place`; one without its number follows the last. */\n"
        f'internal const val MATH_GLYPHS = """\n{wrapped(entries)}\n"""\n\n'
        "/** `character|taller or wider ones: character,size|parts: character,start,end,length,repeats`, with `;` between. */\n"
        f'internal const val MATH_STRETCHES = """\n{wrapped("; ".join(rows).split(" "))}\n"""\n'.replace("$", "${'$'}"),
        encoding="utf-8",
    )


def values(info, field, coverage):
    records = getattr(info, field)
    return {g: records[i].Value for i, g in enumerate(getattr(info, coverage).glyphs)}


def wrapped(words, width=118):
    lines, line = [], ""
    for word in words:
        if line and len(line) + 1 + len(word) > width:
            lines.append(line)
            line = word
        else:
            line = f"{line} {word}" if line else word
    return "\n".join([*lines, line])


if __name__ == "__main__":
    main(sys.argv[1])
