"""Describes the CFF tables of fonts with fontTools, one JSON object per line.

The first argument is the directory with the fontTools package. The second one is "tables" for the raw data, or
"outlines" for the width, the contours and their bounds of every glyph, both in units of the charstring and in font
units. The standard input has a path per line. Files that end with .cff contain only the table and have 2048 units per
em. All others are fonts or collections, whose faces without the table yield null.
"""

import hashlib
import io
import json
import logging
import struct
import sys

sys.path.insert(0, sys.argv[1])

from fontTools import cffLib
from fontTools.misc.transform import Transform
from fontTools.pens.basePen import AbstractPen
from fontTools.pens.boundsPen import BoundsPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont

DEFAULT_MATRIX = [0.001, 0, 0, 0.001, 0, 0]


def objects(index):
    # Subroutines and charstrings are read directly, because their classes convert the data.
    return [hashlib.sha256(index[i]).hexdigest() for i in range(len(index))]


def index_at(data, offset):
    file = io.BytesIO(data)
    file.seek(offset)
    return objects(cffLib.Index(file, isCFF2=False))


def matrix(font, top=None):
    values = [d.rawDict["FontMatrix"] for d in (top, font) if d is not None and "FontMatrix" in d.rawDict]
    if not values:
        return DEFAULT_MATRIX
    result = Transform(*values[0])
    for value in values[1:]:
        result = result.transform(value)
    return list(result)


def font_dict(data, font, top=None):
    private = font.Private
    size, offset = font.rawDict["Private"]
    subrs = private.rawDict.get("Subrs")
    return {
        "matrix": matrix(font, top),
        "defaultWidthX": private.defaultWidthX,
        "nominalWidthX": private.nominalWidthX,
        "localSubrs": [] if subrs is None else index_at(data, offset + subrs),
    }


def describe(data, _):
    fonts = cffLib.CFFFontSet()
    fonts.decompile(io.BytesIO(data), None, isCFF2=False)
    top = fonts[0]
    # The fourth INDEX after the header contains the global subroutines.
    file = io.BytesIO(data)
    file.seek(fonts.hdrSize)
    for _ in range(4):
        index = cffLib.Index(file, isCFF2=False)
    glyphs = index_at(data, top.rawDict["CharStrings"])
    result = {"globalSubrs": objects(index), "charStrings": glyphs, "cid": hasattr(top, "ROS")}
    if result["cid"]:
        result["fontDicts"] = [font_dict(data, font, top) for font in top.FDArray]
        file.seek(top.rawDict["FDSelect"])
        result["selection"] = cffLib.FDSelect(file, len(glyphs)).gidArray
    else:
        result["fontDicts"] = [font_dict(data, top)]
        result["selection"] = [0] * len(glyphs)
    return result


class Pen(AbstractPen):
    """Records a letter for each call and its coordinates, and calculates the bounds of the contours.

    S stands for the parts of an accented character, which are not included in the bounds.
    """

    def __init__(self):
        self.commands = []
        self.coordinates = []
        self.bounds = BoundsPen(None)

    def add(self, command, *points):
        self.commands.append(command)
        for point in points:
            self.coordinates.extend(point)

    def moveTo(self, point):
        self.add("M", point)
        self.bounds.moveTo(point)

    def lineTo(self, point):
        self.add("L", point)
        self.bounds.lineTo(point)

    def curveTo(self, *points):
        self.add("C", *points)
        self.bounds.curveTo(*points)

    def closePath(self):
        self.add("Z")
        self.bounds.closePath()

    def addComponent(self, name, transformation):
        self.add("S")


def outlines(data, units_per_em):
    fonts = cffLib.CFFFontSet()
    fonts.decompile(io.BytesIO(data), None, isCFF2=False)
    top = fonts[0]
    # Glyphs are accessed by their IDs. Their names would take a charset, which the generated tables do not have.
    file = io.BytesIO(data)
    file.seek(top.rawDict["CharStrings"])
    if hasattr(top, "ROS"):
        charstrings = cffLib.SubrsIndex(file, fonts.GlobalSubrs, None, top.FDSelect, top.FDArray, isCFF2=False)
        matrices = [matrix(font, top) for font in top.FDArray]
    else:
        charstrings = cffLib.SubrsIndex(file, fonts.GlobalSubrs, top.Private, isCFF2=False)
        matrices = [matrix(top)]
    result = []
    for i in range(len(charstrings)):
        pen = Pen()
        charstring = charstrings[i]
        charstring.draw(pen)
        # The outer transformation is the one that applies last.
        values = matrices[top.FDSelect[i] if hasattr(top, "ROS") else 0]
        scaled = Pen()
        charstring.draw(TransformPen(scaled, Transform().scale(units_per_em).transform(values)))
        result.append(
            {
                "width": charstring.width,
                "commands": "".join(pen.commands),
                "coordinates": pen.coordinates,
                "bounds": pen.bounds.bounds,
                "scaledCoordinates": scaled.coordinates,
                "scaledBounds": scaled.bounds.bounds,
            }
        )
    return result


def tables(path):
    with open(path, "rb") as file:
        if path.endswith(".cff"):
            yield file.read(), 2048
            return
        header = file.read(12)
        count = struct.unpack(">L", header[8:])[0] if header[:4] == b"ttcf" else 1
        for i in range(count):
            file.seek(0)
            font = TTFont(file, fontNumber=i, lazy=True)
            has_table = font.sfntVersion == "OTTO" and "CFF " in font
            yield (font.reader["CFF "], struct.unpack(">H", font.reader["head"][18:20])[0]) if has_table else None


logging.disable()
convert = {"tables": describe, "outlines": outlines}[sys.argv[2]]
for line in io.TextIOWrapper(sys.stdin.buffer, encoding="utf-8"):
    faces = [None if table is None else convert(*table) for table in tables(line.rstrip("\r\n"))]
    print(json.dumps(faces))
