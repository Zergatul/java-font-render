package com.zergatul.font.ttf;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Reads the names and the pitch of all faces in a file with as few and small reads as practical.
 *
 * <p>The first block usually has all table directories. Read nearby names and pitches together, even when they
 * belong to different faces of a collection. Decode shared tables only once.
 */
final class FontInspector {

    /** Size of the first block, and the least to read for a directory elsewhere. */
    static final int BLOCK_SIZE = 4096;
    /** More bytes than this between two tables are not worth saving a read. */
    static final int MAX_GAP = 4096;
    /** Bound each allocation even if a collection has thousands of neighboring tables. */
    private static final int MAX_BATCH = 256 * 1024;
    static final int MAX_FACES = 4096;
    /** For directories, names and every decoded string of the whole file. Overlapping data counts on every use. */
    private static final int MAX_BYTES = 64 * 1024 * 1024;

    /** The header, records, storage offset and string ranges only have 16-bit numbers, so nothing is beyond this. */
    private static final int MAX_NAME_LENGTH = 3 * 0xFFFF;
    private static final String POST_TAG = "post";
    private static final int FIXED_PITCH_OFFSET = 12;
    private static final int FIXED_PITCH_LENGTH = 4;

    private record Block(long offset, byte[] data) {
        boolean contains(long start, int length) {
            return start >= offset && start + length <= offset + data.length;
        }
    }

    private record Range(long offset, int length) {
        long end() {
            return offset + length;
        }
    }

    private record Face(int index, Optional<Range> names, Optional<Range> pitch) {}

    private record Names(
            Optional<String> fullName, List<String> alternatives, Optional<String> family, Optional<String> style) {
        static final Names NONE = new Names(Optional.empty(), List.of(), Optional.empty(), Optional.empty());
    }

    private final SeekableByteChannel channel;
    private final long size;
    private final Block first;
    private Block last;
    private long usedBytes;
    private final Map<Range, Names> names = new HashMap<>();
    private final Map<Range, Boolean> pitches = new HashMap<>();

    private FontInspector(SeekableByteChannel channel) throws IOException {
        this.channel = channel;
        size = channel.size();
        first = load(0, (int) Math.min(size, BLOCK_SIZE));
        last = first;
    }

    /** Does not close the channel. */
    static List<FontInfo> inspect(SeekableByteChannel channel) throws IOException {
        return new FontInspector(channel).inspect();
    }

    private List<FontInfo> inspect() throws IOException {
        long count = FontFile.readCollectionSize(new FontReader(first.data));
        if (count > MAX_FACES) {
            throw new FontFormatException("font file: more than " + MAX_FACES + " faces are not supported");
        }
        // Only for its header, which is at most this long.
        FontFile file = new FontFile(read(0, 24 + 4 * (int) count, 0));
        List<Face> faces = new ArrayList<>();
        for (int i = 0; i < file.faceCount(); i++) {
            long offset = file.directoryOffset(i);
            try {
                int length = TableDirectory.length(read(offset, TableDirectory.HEADER_SIZE, BLOCK_SIZE));
                faces.add(face(i, TableDirectory.read(read(offset, length, 0), 0)));
            } catch (FontFormatException e) {
                if (count == 0) {
                    throw e;
                }
            }
            checkLimit();
        }
        if (faces.isEmpty()) {
            throw new FontFormatException("font file: collection has no face with a usable table directory");
        }
        readMetadata(faces);
        List<FontInfo> result = new ArrayList<>(faces.size());
        for (Face face : faces) {
            Names data = face.names.map(names::get).orElse(Names.NONE);
            boolean monospace = face.pitch.map(pitches::get).orElse(false);
            result.add(new FontInfo(
                    face.index, data.fullName, data.alternatives, data.family, data.style, monospace));
        }
        return List.copyOf(result);
    }

    private Face face(int index, TableDirectory directory) {
        // As in a face, tables that are not completely in the file count as missing.
        return new Face(index,
                directory.find(NameTable.TAG).filter(this::isInFile)
                        .filter(table -> table.length() >= 6) // version, record count and storage offset
                        .map(table -> new Range(table.offset(), (int) Math.min(table.length(), MAX_NAME_LENGTH))),
                directory.find(POST_TAG).filter(this::isInFile)
                        .filter(table -> table.length() >= FIXED_PITCH_OFFSET + FIXED_PITCH_LENGTH)
                        .map(table -> new Range(table.offset() + FIXED_PITCH_OFFSET, FIXED_PITCH_LENGTH)));
    }

    private boolean isInFile(TableRecord table) {
        return table.offset() + table.length() <= size; // both are 32-bit numbers
    }

    private void readMetadata(List<Face> faces) throws IOException {
        for (Face face : faces) {
            face.names.ifPresent(range -> names.put(range, Names.NONE));
            face.pitch.ifPresent(range -> pitches.put(range, false));
        }
        // Consume anything in the directory blocks before another read can evict it.
        List<Range> pending = new ArrayList<>();
        for (var ranges : List.of(names.keySet(), pitches.keySet())) {
            for (Range range : ranges) {
                if (isLoaded(range.offset, range.length)) {
                    decode(range);
                } else {
                    pending.add(range);
                }
            }
        }
        pending.sort(Comparator.comparingLong(Range::offset));
        for (int i = 0; i < pending.size();) {
            Range first = pending.get(i);
            long end = first.end();
            int next = i + 1;
            while (next < pending.size()) {
                Range range = pending.get(next);
                if (range.offset - end > MAX_GAP || range.end() - first.offset > MAX_BATCH) {
                    break;
                }
                end = Math.max(end, range.end());
                next++;
            }
            last = load(first.offset, (int) (end - first.offset));
            while (i < next) {
                decode(pending.get(i++));
            }
        }
    }

    private void decode(Range range) throws IOException {
        if (names.containsKey(range)) {
            names.put(range, readNames(read(range.offset, range.length, 0)));
        }
        if (pitches.containsKey(range)) {
            pitches.put(range, read(range.offset, range.length, 0).readInt32() != 0);
        }
        checkLimit();
    }

    private Names readNames(FontReader reader) {
        try {
            NameTable table = NameTable.read(reader, length -> usedBytes += length);
            Optional<String> fullName = table.fullName();
            return new Names(fullName, fullName.map(table::alternativeFullNames).orElse(List.of()),
                    table.typographicFamily(), table.typographicSubfamily());
        } catch (FontFormatException _) {
            return Names.NONE;
        }
    }

    private boolean isLoaded(long offset, int length) {
        return first.contains(offset, length) || last.contains(offset, length);
    }

    /**
     * Returns a part of the file, which is shorter if the file ends before.
     *
     * @param minRead how much to read if it is not loaded yet, for data that probably follows
     */
    private FontReader read(long offset, int length, int minRead) throws IOException {
        int available = Math.clamp(size - offset, 0, length);
        usedBytes += available;
        if (available == 0) {
            return new FontReader(new byte[0]);
        }
        if (!isLoaded(offset, available)) {
            last = load(offset, (int) Math.min(size - offset, Math.max(length, minRead)));
        }
        Block block = first.contains(offset, available) ? first : last;
        return new FontReader(block.data).slice(offset - block.offset, available, "font file");
    }

    /** Reads a range inside of the file. */
    private Block load(long offset, int length) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(length);
        channel.position(offset);
        while (buffer.hasRemaining()) {
            if (channel.read(buffer) < 0) {
                throw new EOFException("The font file became shorter while reading it");
            }
        }
        return new Block(offset, buffer.array());
    }

    /** Called outside of places that tolerate malformed data. */
    private void checkLimit() throws FontFormatException {
        if (usedBytes > MAX_BYTES) {
            throw new FontFormatException(
                    "font file: table directories and names exceed the limit for their total size");
        }
    }
}
