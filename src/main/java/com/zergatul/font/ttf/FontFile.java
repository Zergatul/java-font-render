package com.zergatul.font.ttf;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;

/**
 * A font file, which is either a single TrueType or OpenType font or a collection with several faces. It has all of the
 * data in memory and does not need to be closed. It is immutable, so several threads can use it at the same time.
 */
public final class FontFile {

    private final FontReader file;
    private final FontReader offsets; // null if this is not a collection. All others are relative to the file.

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

    /**
     * Reads a whole file into memory. The file is closed when this returns, and can change afterward.
     *
     * @param path file to read
     * @return a snapshot of the file
     * @throws FontFormatException if the file is a malformed collection or almost empty. All other problems, also with
     *                             a file that is not a font, are only found by {@link #face}.
     * @throws IOException         if the file cannot be read
     */
    public static FontFile open(Path path) throws IOException {
        return new FontFile(FontReader.open(path));
    }

    /**
     * Uses the bytes of a font file. The array is copied, so it can change afterward.
     *
     * @param data complete font file, including any collection header
     * @return a font file backed by a private copy
     * @throws FontFormatException if the data is a malformed collection or almost empty. All other problems, also with
     *                             data that is not a font, are only found by {@link #face}.
     */
    public static FontFile parse(byte[] data) throws FontFormatException {
        return new FontFile(new FontReader(data.clone()));
    }

    /** {@return the number of faces, which is 1 unless the file is a collection} */
    public int faceCount() {
        return offsets == null ? 1 : offsets.length() / 4;
    }

    TableDirectory directory(int index) throws FontFormatException {
        Objects.checkIndex(index, faceCount());
        long offset = offsets == null ? 0 : offsets.slice(4L * index, 4, "face offset").readUInt32();
        return TableDirectory.read(file, offset);
    }

    /**
     * Reads a face. A malformed one does not affect the others. Every call returns another object, so keep the face to
     * use it again.
     *
     * @param index from 0 up to but not including {@link #faceCount()}
     * @return a newly read face at the given index
     * @throws FontFormatException       if the face is malformed or not supported
     * @throws IndexOutOfBoundsException if there is no such face
     */
    public FontFace face(int index) throws FontFormatException {
        return FontFace.read(directory(index));
    }
}
