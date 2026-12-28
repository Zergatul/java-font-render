"""Describes the CFF tables of fonts with fontTools, one JSON object per line.

The first argument is the directory with the fontTools package. The standard input has a path per line. Files that end
with .cff contain only the table. All others are fonts or collections, whose faces without the table yield null.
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


def describe(data):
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


def tables(path):
    with open(path, "rb") as file:
        if path.endswith(".cff"):
            yield file.read()
            return
        header = file.read(12)
        count = struct.unpack(">L", header[8:])[0] if header[:4] == b"ttcf" else 1
        for i in range(count):
            file.seek(0)
            font = TTFont(file, fontNumber=i, lazy=True)
            yield font.reader["CFF "] if font.sfntVersion == "OTTO" and "CFF " in font else None


logging.disable()
for line in io.TextIOWrapper(sys.stdin.buffer, encoding="utf-8"):
    faces = [None if table is None else describe(table) for table in tables(line.rstrip("\r\n"))]
    print(json.dumps(faces))
