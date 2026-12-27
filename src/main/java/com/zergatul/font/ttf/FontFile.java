package com.zergatul.font.ttf;

import java.util.Objects;

/** A standalone sfnt or a collection. Every face shares the same file-relative table offsets. */
final class FontFile {

    private final FontReader file;
    private final FontReader offsets;

    FontFile(FontReader file) throws FontFormatException {
        this.file = file;
        FontReader header = file.slice(0, file.length(), "font file");
        if (!header.readTag().equals("ttcf")) {
            offsets = null;
            return;
        }
        int major = header.readUInt16();
        int minor = header.readUInt16();
        if ((major != 1 && major != 2) || minor != 0) {
            throw header.error(4, "unsupported collection version " + major + "." + minor);
        }
        long count = header.readUInt32();
        if (count == 0) {
            throw header.error(8, "collection has no faces");
        }
        offsets = header.slice(12, count * 4, "collection offsets");
        if (major == 2) {
            header.slice(12L + offsets.length(), 12, "collection signature fields");
        }
    }

    int faceCount() {
        return offsets == null ? 1 : offsets.length() / 4;
    }

    TableDirectory directory(int index) throws FontFormatException {
        Objects.checkIndex(index, faceCount());
        long offset = offsets == null ? 0 : offsets.slice(4L * index, 4, "face offset").readUInt32();
        return TableDirectory.read(file, offset);
    }

    /** Reads a face. A malformed one does not affect the others. */
    FontFace face(int index) throws FontFormatException {
        return FontFace.read(directory(index));
    }
}
