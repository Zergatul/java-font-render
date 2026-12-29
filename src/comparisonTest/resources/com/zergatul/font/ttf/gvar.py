"""Describes the variations of TrueType outlines in fonts with fontTools, one JSON object per line.

The first argument is the directory with the fontTools package. The second one is "variations", "instances" or
"compile". The standard input has a path per line.

- For "variations", the third argument is the maximum number of glyphs for each face. If a face has more, they are
  selected at regular intervals. The output has a list with an element for each face, which is null without the table.
  Coordinates are 2.14 numbers. Points without explicit deltas are listed separately with the deltas that iup_delta
  infers for them. It calculates with fractions, so only the conversion to the output rounds.
- For "instances", the third argument is a JSON file with a list for each path. It has an element for each face, which
  is null or a list of positions, each with coordinates as 2.14 numbers for all axes and IDs of glyphs. The output has
  the same structure with the scalars of all variations of the glyph itself and the outline for each glyph. Every glyph
  varies as in the glyph set of fontTools, but before that moves it to its left side bearing. They are not rounded, and
  the metrics are replaced, so neither they nor phantom points can have an influence. Components are combined by
  Glyph.getCoordinates, which gets the varied glyphs. Drawing composite glyphs with the glyph set would not support
  components that are attached to points, and would never scale offsets.
- For "compile", the paths are those of XML dumps. The tables that matter are written to fonts with nothing else in the
  directory of the third argument, and the output has their paths. Dumps without the table or axes are left out.
"""

import io
import json
import logging
import os
import runpy
import struct
import sys
from fractions import Fraction
from xml.etree import ElementTree

sys.path.insert(0, sys.argv[1])

from fontTools.ttLib import TTFont, newTable
from fontTools.ttLib.tables._g_l_y_f import OVERLAP_COMPOUND, USE_MY_METRICS, flagOverlapSimple
from fontTools.varLib.models import supportScalar

TABLES = ("GlyphOrder", "head", "maxp", "loca", "glyf", "fvar", "gvar")


def outline(glyph):
    # Phantom points and components have no influence on other points, so their coordinates do not matter.
    if glyph.isComposite():
        count = len(glyph.components)
        return [(0, 0)] * (count + 4), list(range(count))
    if glyph.numberOfContours <= 0:
        return [(0, 0)] * 4, []
    points = [(Fraction(x), Fraction(y)) for x, y in glyph.coordinates]
    return points + [(0, 0)] * 4, list(glyph.endPtsOfContours)


def rounded(value):
    return value if isinstance(value, int) else float(value)


def variation(source, tags, points, ends):
    # fontTools leaves out axes that do not matter.
    region = [round(value * 16384) for tag in tags for value in source.axes.get(tag, (0, 0, 0))]
    explicit = [i for i, delta in enumerate(source.coordinates) if delta is not None]
    inferred = [i for i, delta in enumerate(source.coordinates) if delta is None]
    deltas = iup_delta(source.coordinates, points, ends) if inferred else source.coordinates
    return {
        "region": region,
        "points": explicit,
        "x": [source.coordinates[i][0] for i in explicit],
        "y": [source.coordinates[i][1] for i in explicit],
        "inferredPoints": inferred,
        "inferredX": [rounded(deltas[i][0]) for i in inferred],
        "inferredY": [rounded(deltas[i][1]) for i in inferred],
    }


def variations(font, limit):
    if "gvar" not in font or "glyf" not in font or "fvar" not in font:
        return None
    tags = [axis.axisTag for axis in font["fvar"].axes]
    if not tags:
        return None
    table = font["gvar"]
    names = font.getGlyphOrder()
    glyphs = []
    for glyph in range(0, len(names), max(1, -(-len(names) // limit))):
        name = names[glyph]
        sources = table.variations.get(name, [])
        points, ends = outline(font["glyf"][name]) if sources else ([], [])
        glyphs.append({
            "id": glyph,
            "pointCount": table.getNumPoints_(font["glyf"][name]),
            "tuples": [variation(source, tags, points, ends) for source in sources],
        })
    return {
        "axisCount": table.axisCount,
        "glyphCount": table.glyphCount,
        "sharedTupleCount": table.sharedTupleCount,
        "longOffsets": table.flags & 1 != 0,
        "glyphs": glyphs,
    }


class VariedGlyphs(dict):
    """Glyphs at a position by their names, in place of the table that getCoordinates reads components from."""

    def __init__(self, font, location):
        super().__init__()
        self.font = font
        self.glyphs = font.getGlyphSet(preferCFF=False, location=location, normalized=True, recalcBounds=False)

    def __missing__(self, name):
        varies = self.font["gvar"].variations.get(name, [])
        glyph = self.glyphs[name]._getGlyphAndOffset()[0] if varies else self.font["glyf"][name]
        self[name] = glyph
        return glyph

    def overlap(self, name):
        glyph = self[name]
        if glyph.isComposite():
            return glyph.components[0].flags & OVERLAP_COMPOUND != 0 or any(
                self.overlap(component.glyphName) for component in glyph.components)
        return glyph.numberOfContours > 0 and glyph.flags[0] & flagOverlapSimple != 0

    def metrics(self, name):
        glyph = self[name]
        selected = [component.glyphName for component in glyph.components
                    if component.flags & USE_MY_METRICS] if glyph.isComposite() else []
        return self.metrics(selected[-1]) if selected else name


def instance(font, position):
    tags = [axis.axisTag for axis in font["fvar"].axes]
    # Without a location, fontTools does not apply any variations, not even those without a peak.
    location = {tag: value / 16384 for tag, value in zip(tags, position["coordinates"])}
    location = location if any(location.values()) else {}
    names = font.getGlyphOrder()
    glyphs = VariedGlyphs(font, location)
    result = []
    for glyph in position["glyphs"]:
        name = names[glyph]
        sources = font["gvar"].variations.get(name, [])
        coordinates, ends, flags = glyphs[name].getCoordinates(glyphs)
        result.append({
            "scalars": [supportScalar(location, source.axes) for source in sources],
            "contourEnds": list(ends),
            "onCurve": [flag & 1 != 0 for flag in flags],
            "overlap": glyphs.overlap(name),
            "metricsGlyph": font.getGlyphID(glyphs.metrics(name)),
            "coordinates": list(coordinates.array),
        })
    return result


def instances(font, positions):
    if positions is None:
        return None
    # Generated fonts do not have metrics, and those of others are not needed. This includes their variations.
    for tag in ("HVAR", "VVAR", "VARC", "vmtx"):
        if tag in font:
            del font[tag]
    font["hmtx"] = newTable("hmtx")
    font["hmtx"].metrics = dict.fromkeys(font.getGlyphOrder(), (0, 0))
    return [instance(font, position) for position in positions]


def faces(path):
    with open(path, "rb") as file:
        header = file.read(12)
    count = struct.unpack(">L", header[8:])[0] if header[:4] == b"ttcf" else 1
    return [TTFont(path, fontNumber=i, lazy=True) for i in range(count)]


def compile_tables(path, directory, number):
    root = ElementTree.parse(path).getroot()
    if any(root.find(tag) is None for tag in ("glyf", "fvar", "gvar")):
        return
    for element in list(root):
        if element.tag not in TABLES:  # Others can be incomplete.
            root.remove(element)
    font = TTFont(recalcBBoxes=False, recalcTimestamp=False)
    font.importXML(io.BytesIO(ElementTree.tostring(root)))
    # Tables without which no program can read the glyphs. Not all dumps have them.
    head = struct.pack(">LLLLHH", 0x10000, 0, 0, 0x5F0F3CF5, 0, 1000).ljust(54, b"\0")
    maxp = struct.pack(">LH", 0x10000, len(font.getGlyphOrder())).ljust(32, b"\0")
    for tag, data in (("head", head), ("maxp", maxp), ("loca", None)):
        if tag not in font:
            font[tag] = newTable(tag)
            if data:
                font[tag].decompile(data, font)
    output = os.path.join(directory, "%s-%d.ttf" % (os.path.basename(path), number))
    font.save(output)
    print(json.dumps(output))


logging.disable()
mode = sys.argv[2]
if mode == "variations":
    # Use the source even in a checkout with a compiled extension, which would convert fractions to doubles.
    iup_delta = runpy.run_path(os.path.join(sys.argv[1], "fontTools", "varLib", "iup.py"))["iup_delta"]
if mode == "instances":
    with open(sys.argv[3], encoding="utf-8") as file:
        requests = json.load(file)
for number, line in enumerate(io.TextIOWrapper(sys.stdin.buffer, encoding="utf-8")):
    path = line.rstrip("\r\n")
    if mode == "compile":
        compile_tables(path, sys.argv[3], number)
    elif mode == "instances":
        print(json.dumps([instances(*face) for face in zip(faces(path), requests[number])], separators=(",", ":")))
    else:
        print(json.dumps([variations(font, int(sys.argv[3])) for font in faces(path)], separators=(",", ":")))
