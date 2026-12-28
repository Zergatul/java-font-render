"""Describes the axes, instances and normalized coordinates of variable fonts with fontTools, one JSON object per line.

The first argument is the directory with the fontTools package. The second one is "describe" or "compile". The standard
input has a path per line.

- "describe" yields an array for each file with an element for each face, or null for those that are not variable. The
  third argument is the number of positions for which it calculates coordinates.
- For "compile", the paths are those of XML dumps. The tables that matter are written to fonts with nothing else in the
  directory of the third argument, and the output has their paths. Dumps of fonts that are not variable are left out.
"""

import io
import json
import logging
import os
import random
import struct
import sys
from xml.etree import ElementTree

sys.path.insert(0, sys.argv[1])

from fontTools.misc.fixedTools import fixedToFloat, floatToFixed
from fontTools.misc.roundTools import otRound
from fontTools.ttLib import TTFont
from fontTools.ttLib.tables.DefaultTable import DefaultTable
from fontTools.varLib.models import normalizeValue, piecewiseLinearMap

TABLES = ("avar", "fvar", "name")


def segments(font, axis):
    """Returns the map of an axis, which has to be complete to have an effect."""
    if "avar" not in font:
        return {}
    mapping = font["avar"].segments[axis.axisTag]
    return mapping if all(mapping.get(value) == value for value in (-1, 0, 1)) else {}


def coordinate(axis, mapping, value):
    """Uses the formulas of fontTools, but rounds after each step as the specification requires."""
    value = fixedToFloat(floatToFixed(value, 16), 16)
    value = normalizeValue(value, (axis.minValue, axis.defaultValue, axis.maxValue))
    fixed = otRound(abs(value) * 65536) * (-1 if value < 0 else 1)
    return (otRound(piecewiseLinearMap(fixed / 65536, mapping) * 65536) + 2) >> 2


def unrounded(axis, mapping, value):
    """Calculates as fontTools does on its own, which only rounds the result."""
    value = normalizeValue(value, (axis.minValue, axis.defaultValue, axis.maxValue))
    return floatToFixed(piecewiseLinearMap(value, mapping), 14)


def sample(axis, generator):
    """Selects a value, often at a point where something changes, and sometimes out of range."""
    kind = generator.randrange(8)
    if kind < 3:
        value = (axis.minValue, axis.defaultValue, axis.maxValue)[kind]
        return value + generator.choice((0, 0, -1, 1)) * generator.choice((1, 1 / 65536, 1 / 131072))
    margin = (axis.maxValue - axis.minValue) * (0.1 if kind == 3 else 0)
    return generator.uniform(axis.minValue - margin, axis.maxValue + margin)


def describe(font, count, generator):
    if "fvar" not in font:
        return None
    axes = font["fvar"].axes
    version = font["avar"].majorVersion if "avar" in font else 0
    names = font["name"].getDebugName if "name" in font else lambda name_id: None
    maps = [segments(font, axis) for axis in axes]

    def position(values):
        location = list(zip(axes, maps, values))
        return {
            "values": values,
            "coordinates": [coordinate(*item) for item in location] if version < 2 else None,
            "unrounded": [unrounded(*item) for item in location] if version < 2 else None,
        }

    instances = font["fvar"].instances
    return {
        "mappingVersion": version,
        "axes": [
            {
                "tag": axis.axisTag,
                "range": [axis.minValue, axis.defaultValue, axis.maxValue],
                "hidden": axis.flags & 1 != 0,
                "nameId": axis.axisNameID,
                "name": names(axis.axisNameID),
            }
            for axis in axes
        ],
        "instances": [
            {
                "nameId": instance.subfamilyNameID,
                "name": names(instance.subfamilyNameID),
                "postScriptNameId": instance.postscriptNameID,
                "postScriptName": names(instance.postscriptNameID),
                "position": position([instance.coordinates[axis.axisTag] for axis in axes]),
            }
            for instance in instances
        ],
        "samples": [position([sample(axis, generator) for axis in axes]) for _ in range(count)],
    }


def faces(path):
    with open(path, "rb") as file:
        header = file.read(12)
    count = struct.unpack(">L", header[8:])[0] if header[:4] == b"ttcf" else 1
    return [TTFont(path, fontNumber=i, lazy=True) for i in range(count)]


def compile_tables(path, directory, number):
    root = ElementTree.parse(path).getroot()
    if root.find("fvar") is None:
        return
    for element in list(root):
        if element.tag not in TABLES:  # Others can be incomplete, and some of them cannot be read then.
            root.remove(element)
    source = TTFont(recalcTimestamp=False)
    source.importXML(io.BytesIO(ElementTree.tostring(root)))
    font = TTFont()
    for tag in TABLES:
        if tag in source:
            table = DefaultTable(tag)
            table.data = source[tag].compile(source)
            font[tag] = table
    output = os.path.join(directory, "%s-%d.ttf" % (os.path.basename(path), number))
    font.save(output)
    print(json.dumps(output))


logging.disable()
mode = sys.argv[2]
for number, line in enumerate(io.TextIOWrapper(sys.stdin.buffer, encoding="utf-8")):
    path = line.rstrip("\r\n")
    if mode == "compile":
        compile_tables(path, sys.argv[3], number)
    else:
        generator = random.Random(number)
        print(json.dumps([describe(font, int(sys.argv[3]), generator) for font in faces(path)]))
