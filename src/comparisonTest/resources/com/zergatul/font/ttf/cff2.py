"""Describes the CFF2 tables of fonts with fontTools, one JSON object per line.

The first argument is the directory with the fontTools package. The second one is "tables" for the raw data and the
values of dictionaries, "outlines" for the contours of every glyph in units of the charstring, or "compile". Values and
contours are those of the default instance. The standard input has a path per line.

- Files that end with .cff2 contain only the table. All others are fonts or collections, whose faces without the table
  yield null.
- For "compile", the paths are those of XML dumps. Their tables are written to files with the same names in the
  directory of the third argument, and the output has these paths. Dumps without the table are left out.
"""

import hashlib
import io
import json
import logging
import os
import struct
import sys
from types import SimpleNamespace

sys.path.insert(0, sys.argv[1])

from fontTools import cffLib
from fontTools.pens.basePen import AbstractPen
from fontTools.ttLib import TTFont
from fontTools.varLib.varStore import VarStoreInstancer

# Operators of the Private DICT for hints, whose values can be lists of differences, and all others.
LISTS = ["BlueValues", "OtherBlues", "FamilyBlues", "FamilyOtherBlues", "StemSnapH", "StemSnapV"]
NUMBERS = ["BlueScale", "BlueShift", "BlueFuzz", "StdHW", "StdVW", "LanguageGroup", "ExpansionFactor"]


def objects(index):
    # Subroutines and charstrings are read directly, because their classes convert the data.
    return [hashlib.sha256(index[i]).hexdigest() for i in range(len(index))]


def index_at(data, offset):
    file = io.BytesIO(data)
    file.seek(offset)
    return objects(cffLib.Index(file, isCFF2=True))


def parse(data, glyph_count):
    names = [str(i) for i in range(glyph_count)]
    fonts = cffLib.CFFFontSet()
    fonts.decompile(io.BytesIO(data), SimpleNamespace(getGlyphOrder=lambda: names), isCFF2=True)
    return fonts, fonts[0]


def instancer(top):
    """Applies deltas at the default position. fontTools leaves them out if there is no instancer."""
    if "VarStore" not in top.rawDict:
        return None
    store = top.VarStore.otVarStore
    axes = [SimpleNamespace(axisTag=str(i)) for i in range(store.VarRegionList.RegionAxisCount)]
    return VarStoreInstancer(store, axes)


def font_dict(data, font, variations):
    private = font.Private
    size, offset = font.rawDict["Private"]
    vsindex = private.rawDict.get("vsindex", 0)

    def blend(value):
        # Values that vary are lists of the default value and its deltas.
        return variations.interpolateFromDeltas(vsindex, value[1:]) if isinstance(value, list) else 0

    values = {}
    for name in LISTS + NUMBERS:
        value = private.rawDict.get(name)
        if value is None:
            continue
        if name in NUMBERS:
            values[name] = [value[0] + blend(value) if isinstance(value, list) else value]
            continue
        # fontTools adds up default values, but not deltas.
        total = 0
        values[name] = []
        for item in value:
            total += blend(item)
            values[name].append((item[0] if isinstance(item, list) else item) + total)
    subrs = private.rawDict.get("Subrs")
    return {
        "vsindex": vsindex,
        "values": values,
        "localSubrs": [] if subrs is None else index_at(data, offset + subrs),
    }


def describe(data, glyph_count):
    fonts, top = parse(data, glyph_count)
    file = io.BytesIO(data)
    file.seek(fonts.hdrSize + fonts.topDictSize)
    global_subrs = objects(cffLib.Index(file, isCFF2=True))
    variations = instancer(top)
    store = None
    if variations is not None:
        table = top.VarStore.otVarStore
        store = {
            "axisCount": table.VarRegionList.RegionAxisCount,
            "scalars": [variations._getScalar(i) for i in range(table.VarRegionList.RegionCount)],
            "data": [data.VarRegionIndex for data in table.VarData],
        }
    return {
        "globalSubrs": global_subrs,
        "charStrings": index_at(data, top.rawDict["CharStrings"]),
        "matrix": top.rawDict.get("FontMatrix", [0.001, 0, 0, 0.001, 0, 0]),
        "store": store,
        "fontDicts": [font_dict(data, font, variations) for font in top.FDArray],
        "selection": top.FDSelect.gidArray if hasattr(top, "FDSelect") else [0] * top.numGlyphs,
    }


class Pen(AbstractPen):
    """Records a letter for each call and its coordinates."""

    def __init__(self):
        self.commands = []
        self.coordinates = []

    def add(self, command, *points):
        self.commands.append(command)
        for point in points:
            self.coordinates.extend(point)

    def moveTo(self, point):
        self.add("M", point)

    def lineTo(self, point):
        self.add("L", point)

    def curveTo(self, *points):
        self.add("C", *points)

    def closePath(self):
        self.add("Z")


def outlines(data, glyph_count):
    _, top = parse(data, glyph_count)
    variations = instancer(top)
    blender = variations.interpolateFromDeltas if variations else None
    charstrings = top.CharStrings.charStringsIndex
    result = []
    for i in range(len(charstrings)):
        pen = Pen()
        try:
            charstrings[i].draw(pen, blender)
        except AssertionError as error:
            # Some dumps contain a width, which was only allowed in version 1.
            if "initial width value" not in str(error):
                raise
            result.append(None)
            continue
        result.append({"commands": "".join(pen.commands), "coordinates": pen.coordinates})
    return result


def tables(path):
    with open(path, "rb") as file:
        if path.endswith(".cff2"):
            data = file.read()
            _, top = parse(data, 0xFFFF)
            yield data, top.numGlyphs
            return
        header = file.read(12)
        count = struct.unpack(">L", header[8:])[0] if header[:4] == b"ttcf" else 1
        for i in range(count):
            file.seek(0)
            font = TTFont(file, fontNumber=i, lazy=True)
            has_table = font.sfntVersion == "OTTO" and "CFF2" in font
            yield (font.reader["CFF2"], struct.unpack(">H", font.reader["maxp"][4:6])[0]) if has_table else None


def compile_table(path, directory, number):
    with open(path, "rb") as file:
        if b"<CFF2>" not in file.read():
            return
    font = TTFont(recalcBBoxes=False, recalcTimestamp=False)
    font.importXML(path)
    if not hasattr(font, "glyphOrder"):  # an incomplete dump
        font.setGlyphOrder(list(font["CFF2"].cff[0].CharStrings.keys()))
    output = os.path.join(directory, "%s-%d.cff2" % (os.path.basename(path), number))
    with open(output, "wb") as file:
        file.write(font["CFF2"].compile(font))
    print(json.dumps(output))


logging.disable()
mode = sys.argv[2]
for number, line in enumerate(io.TextIOWrapper(sys.stdin.buffer, encoding="utf-8")):
    path = line.rstrip("\r\n")
    if mode == "compile":
        compile_table(path, sys.argv[3], number)
    else:
        convert = {"tables": describe, "outlines": outlines}[mode]
        print(json.dumps([None if table is None else convert(*table) for table in tables(path)]))
