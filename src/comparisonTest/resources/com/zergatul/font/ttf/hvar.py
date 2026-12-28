"""Describes the variations of horizontal metrics in fonts with fontTools, one JSON object per line.

The first argument is the directory with the fontTools package. The second one is "metrics" or "compile". The standard
input has a path per line.

- For "metrics", the third argument is a JSON file. For each path, it has a list with an element for each face, which is
  null or a list of positions. A position has 2.14 coordinates for all axes and the requested glyphs. The output has
  the adjustments and the resulting metrics at each position.
- For "compile", the paths are those of XML dumps. The tables that matter are written to fonts with nothing else in the
  directory of the third argument, and the output has their paths. Dumps without the table are left out.
"""

import io
import json
import logging
import math
import os
import struct
import sys
from fractions import Fraction
from types import SimpleNamespace
from xml.etree import ElementTree

sys.path.insert(0, sys.argv[1])

from fontTools.ttLib import TTFont
from fontTools.ttLib.tables.DefaultTable import DefaultTable
from fontTools.varLib.varStore import VarStoreInstancer

MAPS = ("AdvWidthMap", "LsbMap", "RsbMap")


def apply(value, delta, least, greatest):
    # Fractions avoid that adding a half is already rounded.
    return min(max(value + math.floor(Fraction(delta) + Fraction(1, 2)), least), greatest)


def metrics(font, positions):
    table = font["HVAR"].table
    names = font.getGlyphOrder()
    defaults = font["hmtx"].metrics if "hmtx" in font else None
    maps = [getattr(table, name).mapping if getattr(table, name) else None for name in MAPS]
    axes = [SimpleNamespace(axisTag=str(i)) for i in range(table.VarStore.VarRegionList.RegionAxisCount)]
    result = []
    for position in positions:
        location = {str(i): value / 16384 for i, value in enumerate(position["coordinates"])}
        variations = VarStoreInstancer(table.VarStore, axes, location)
        glyphs = []
        for glyph in position["glyphs"]:
            name = names[glyph]
            advance, left, right = [mapping and variations[mapping[name]] for mapping in maps]
            advance = variations[glyph] if maps[0] is None else advance  # The outer index is 0.
            width, bearing = defaults[name] if defaults else (0, 0)
            glyphs.append({
                "deltas": [advance, left, right],
                "advanceWidth": apply(width, advance, 0, 0xFFFF),
                "leftSideBearing": apply(bearing, left or 0, -0x8000, 0x7FFF),
            })
        result.append(glyphs)
    return result


def faces(path):
    with open(path, "rb") as file:
        header = file.read(12)
    count = struct.unpack(">L", header[8:])[0] if header[:4] == b"ttcf" else 1
    return [TTFont(path, fontNumber=i, lazy=True) for i in range(count)]


def compile_table(path, directory, number):
    root = ElementTree.parse(path).getroot()
    if root.find("HVAR") is None:
        return
    for element in list(root):
        if element.tag not in ("GlyphOrder", "HVAR"):  # Others can be incomplete.
            root.remove(element)
    source = TTFont(recalcTimestamp=False)
    source.importXML(io.BytesIO(ElementTree.tostring(root)))
    if not hasattr(source, "glyphOrder"):
        # An incomplete dump. Without a map either, there is a delta set for each glyph.
        table = source["HVAR"].table
        source.setGlyphOrder(sorted(table.AdvWidthMap.mapping) if table.AdvWidthMap
                             else [str(i) for i in range(len(table.VarStore.VarData[0].Item))])
    glyph_count = len(source.getGlyphOrder())
    font = TTFont()
    # Without their names, fontTools numbers the glyphs. It only needs their count.
    for tag, data in (("HVAR", source["HVAR"].compile(source)), ("maxp", struct.pack(">LH", 0x5000, glyph_count))):
        font[tag] = DefaultTable(tag)
        font[tag].data = data
    output = os.path.join(directory, "%s-%d.ttf" % (os.path.basename(path), number))
    font.save(output)
    print(json.dumps(output))


logging.disable()
mode = sys.argv[2]
if mode == "metrics":
    with open(sys.argv[3], encoding="utf-8") as file:
        requests = json.load(file)
for number, line in enumerate(io.TextIOWrapper(sys.stdin.buffer, encoding="utf-8")):
    path = line.rstrip("\r\n")
    if mode == "compile":
        compile_table(path, sys.argv[3], number)
    else:
        print(json.dumps([
            None if positions is None else metrics(font, positions)
            for font, positions in zip(faces(path), requests[number], strict=True)
        ]))
