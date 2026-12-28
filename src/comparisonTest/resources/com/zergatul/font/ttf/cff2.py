"""Describes the CFF2 tables of fonts with fontTools, one JSON object per line.

The first argument is the directory with the fontTools package. The second one is "tables" for the raw data and the
values of dictionaries, "outlines" for the contours of every glyph in units of the charstring, "counts" for the glyph
counts, "instances" or "compile". Values and contours are those of the default instance unless positions are specified.
The standard input has a path per line.

- Files that end with .cff2 contain only the table. All others are fonts or collections, whose faces without the table
  yield null.
- For "instances", the third argument is a JSON file. For each path, it has a list with an element for each face, which
  is null or a list of positions. A position has 2.14 coordinates for all axes and the glyphs whose contours are
  requested. The output has the scalars, values of dictionaries and contours at each position.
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


def instancer(top, coordinates=()):
    """Applies deltas at a position, by default at 0. fontTools leaves them out if there is no instancer."""
    if "VarStore" not in top.rawDict:
        return None
    store = top.VarStore.otVarStore
    axes = [SimpleNamespace(axisTag=str(i)) for i in range(store.VarRegionList.RegionAxisCount)]
    location = {str(i): coordinate / 16384 for i, coordinate in enumerate(coordinates)}
    return VarStoreInstancer(store, axes, location)


def scalars(top, variations):
    return [variations._getScalar(i) for i in range(top.VarStore.otVarStore.VarRegionList.RegionCount)]


def hint_values(private, variations):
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
    return values


def font_dict(data, font, variations):
    private = font.Private
    size, offset = font.rawDict["Private"]
    subrs = private.rawDict.get("Subrs")
    return {
        "vsindex": private.rawDict.get("vsindex", 0),
        "values": hint_values(private, variations),
        "localSubrs": [] if subrs is None else index_at(data, offset + subrs),
    }


def selection(top):
    return top.FDSelect.gidArray if hasattr(top, "FDSelect") else [0] * top.numGlyphs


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
            "scalars": scalars(top, variations),
            "data": [data.VarRegionIndex for data in table.VarData],
        }
    return {
        "globalSubrs": global_subrs,
        "charStrings": index_at(data, top.rawDict["CharStrings"]),
        "matrix": top.rawDict.get("FontMatrix", [0.001, 0, 0, 0.001, 0, 0]),
        "store": store,
        "fontDicts": [font_dict(data, font, variations) for font in top.FDArray],
        "selection": selection(top),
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


def outline(top, glyph, variations):
    pen = Pen()
    try:
        top.CharStrings.charStringsIndex[glyph].draw(pen, variations.interpolateFromDeltas if variations else None)
    except AssertionError as error:
        # Some dumps contain a width, which was only allowed in version 1.
        if "initial width value" not in str(error):
            raise
        return None
    return {"commands": "".join(pen.commands), "coordinates": pen.coordinates}


def outlines(data, glyph_count):
    _, top = parse(data, glyph_count)
    variations = instancer(top)
    return [outline(top, i, variations) for i in range(len(top.CharStrings.charStringsIndex))]


def instances(data, glyph_count, positions):
    _, top = parse(data, glyph_count)
    indices = selection(top)
    result = []
    for position in positions:
        variations = instancer(top, position["coordinates"])
        result.append({
            "scalars": scalars(top, variations),
            "values": [hint_values(font.Private, variations) for font in top.FDArray],
            "selection": [indices[i] for i in position["glyphs"]],
            "outlines": [outline(top, i, variations) for i in position["glyphs"]],
        })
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
if mode == "instances":
    with open(sys.argv[3], encoding="utf-8") as file:
        requests = json.load(file)
for number, line in enumerate(io.TextIOWrapper(sys.stdin.buffer, encoding="utf-8")):
    path = line.rstrip("\r\n")
    if mode == "compile":
        compile_table(path, sys.argv[3], number)
    elif mode == "counts":
        print(json.dumps([None if table is None else table[1] for table in tables(path)]))
    elif mode == "instances":
        print(json.dumps([
            None if positions is None else instances(*table, positions)
            for table, positions in zip(tables(path), requests[number], strict=True)
        ]))
    else:
        convert = {"tables": describe, "outlines": outlines}[mode]
        print(json.dumps([None if table is None else convert(*table) for table in tables(path)]))
