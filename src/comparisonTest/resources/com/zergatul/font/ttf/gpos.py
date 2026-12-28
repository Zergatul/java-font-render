"""Applies the variations of glyph positioning in fonts with fontTools, one JSON object per line.

The first argument is the directory with the fontTools package, and the third one is a JSON file. The standard input has
a path per line. For each path, the file has a list with an element for each face, which is null or a list of positions
with 2.14 coordinates for all axes. The output has the paths of new files in the directory of the JSON file, one for
each position. They only have the GDEF and GPOS tables, whose values are those of the position and do not vary.

The second argument selects how. For "merge", the merger that fontTools uses to create static instances does it. It also
combines subtables, for which it needs those that real fonts have. For "visit", the script goes over all values itself,
so the tables can have any structure. In both cases, fontTools reads and writes the tables and calculates the deltas.
"""

import io
import json
import logging
import os
import struct
import sys

sys.path.insert(0, sys.argv[1])

from fontTools.misc.roundTools import otRound
from fontTools.ttLib import TTFont
from fontTools.ttLib.tables import otTables
from fontTools.ttLib.tables.DefaultTable import DefaultTable
from fontTools.ttLib.tables.otBase import BaseTable, ValueRecord
from fontTools.varLib.merger import MutatorMerger
from fontTools.varLib.varStore import VarStoreInstancer


FIELDS = {
    ValueRecord: (("XPlacement", "XPlaDevice"), ("YPlacement", "YPlaDevice"),
                  ("XAdvance", "XAdvDevice"), ("YAdvance", "YAdvDevice")),
    otTables.Anchor: (("XCoordinate", "XDeviceTable"), ("YCoordinate", "YDeviceTable")),
}


def visit(value, instancer, visited):
    if isinstance(value, (list, tuple)):
        for item in value:
            visit(item, instancer, visited)
        return
    if not isinstance(value, (BaseTable, ValueRecord)) or id(value) in visited:
        return
    visited[id(value)] = value
    if isinstance(value, BaseTable):
        value.ensureDecompiled()
    for name, device_name in FIELDS.get(type(value), ()):
        device = getattr(value, device_name, None)
        if device is not None and device.DeltaFormat == 0x8000:
            delta = instancer[(device.StartSize << 16) + device.EndSize]
            setattr(value, name, getattr(value, name, 0) + otRound(delta))
        if hasattr(value, device_name):
            delattr(value, device_name)
    if isinstance(value, otTables.Anchor):
        value.Format = 1
        return
    for name in ("ValueFormat", "ValueFormat1", "ValueFormat2"):
        if getattr(value, name, 0):  # Values that only had an adjustment need a field.
            setattr(value, name, (getattr(value, name) | getattr(value, name) >> 4) & 0xF)
    for item in list(vars(value).values()):
        visit(item, instancer, visited)


def instance(path, index, coordinates, output):
    font = TTFont(path, fontNumber=index, lazy=False)  # Lazy lists have another type.
    axes = font["fvar"].axes
    # Several axes can have the same tag.
    for number, axis in enumerate(axes):
        axis.axisTag = "A%03d" % number
    location = {axis.axisTag: value / 16384 for axis, value in zip(axes, coordinates, strict=True)}
    table = font["GDEF"].table
    # The instancer does not round. The adjustment of each value is rounded once.
    instancer = VarStoreInstancer(table.VarStore, axes, location)
    if sys.argv[2] == "merge":
        MutatorMerger(font, instancer).mergeTables(font, [font], ["GDEF", "GPOS"])
    else:
        visit(font["GPOS"].table, instancer, {})
    table.VarStore = None
    table.Version = 0x00010002
    if not hasattr(table, "MarkGlyphSetsDef"):
        table.MarkGlyphSetsDef = None
    result = TTFont()
    for tag in ("GDEF", "GPOS"):
        data = font[tag].compile(font)
        result[tag] = DefaultTable(tag)
        result[tag].data = data
    result.save(output)


def face_count(path):
    with open(path, "rb") as file:
        header = file.read(12)
    return struct.unpack(">L", header[8:])[0] if header[:4] == b"ttcf" else 1


logging.disable()
with open(sys.argv[3], encoding="utf-8") as file:
    requests = json.load(file)
for number, line in enumerate(io.TextIOWrapper(sys.stdin.buffer, encoding="utf-8")):
    path = line.rstrip("\r\n")
    assert face_count(path) == len(requests[number])
    faces = []
    for index, positions in enumerate(requests[number]):
        outputs = []
        for i, coordinates in enumerate(positions or []):
            outputs.append(os.path.join(os.path.dirname(sys.argv[3]), "instance-%d-%d-%d.ttf" % (number, index, i)))
            instance(path, index, coordinates, outputs[-1])
        faces.append(outputs)
    print(json.dumps(faces))
