package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class FontInspectorTest {

    private static final int TRUETYPE = 0x00010000;
    private static final int CFF = 0x4F54544F;
    private static final int EN_US = 0x0409;
    private static final int SPANISH = 0x0C0A;
    private static final int GERMAN = 0x0407;
    private static final int BLOCK = FontInspector.BLOCK_SIZE;

    private static final byte[] TAHOMA = names(
            new Name(SPANISH, 4, "Tahoma Negreta"), new Name(EN_US, 1, "Tahoma"), new Name(EN_US, 2, "Bold"),
            new Name(EN_US, 4, "Tahoma Bold"), new Name(GERMAN, 4, "Tahoma Fett"),
            new Name(0x080A, 4, "Tahoma Negreta"), new Name(0x0415, 4, " "));

    @ParameterizedTest
    @ValueSource(ints = { TRUETYPE, CFF, 0x74727565 })
    void describesStandaloneFonts(int version) throws IOException {
        byte[] file = new Builder(1000).table(100, TAHOMA).table(600, post(1))
                .directory(0, version, "name", 100, TAHOMA.length, "post", 600, 32).build();
        assertEquals(List.of(new FontInfo(0, Optional.of("Tahoma Bold"), List.of("Tahoma Negreta", "Tahoma Fett"),
                Optional.of("Tahoma"), Optional.of("Bold"), true)), inspect(file));
    }

    @Test
    void prefersTypographicFamilyAndStyle() throws IOException {
        byte[] names = names(new Name(EN_US, 1, "Font Light"), new Name(EN_US, 2, "Italic"),
                new Name(EN_US, 16, "Font"), new Name(EN_US, 17, "Light Italic"));
        byte[] file = new Builder(1000).table(100, names)
                .directory(0, TRUETYPE, "name", 100, names.length).build();
        assertEquals(List.of(new FontInfo(0, Optional.empty(), List.of(), Optional.of("Font"),
                Optional.of("Light Italic"), false)), inspect(file));
    }

    @Test
    void agreesWithFaces(@TempDir Path temp) throws IOException {
        Map<String, byte[]> first = TextLineTest.tables();
        first.put("name", TAHOMA);
        first.put("post", post(0x01000000));
        Map<String, byte[]> second = TextLineTest.tables();
        second.put("name", names(new Name(GERMAN, 4, "Schrift"), new Name(EN_US, 4, "Font")));
        Path path = Files.write(temp.resolve("fonts.ttc"),
                FontFaceTest.collection(first, second, TextLineTest.tables()));

        List<FontInfo> faces = FontFile.inspect(path);
        assertEquals(List.of(0, 1, 2), faces.stream().map(FontInfo::faceIndex).toList());
        assertEquals(List.of(true, false, false), faces.stream().map(FontInfo::monospace).toList());
        assertEquals(List.of("Schrift"), faces.get(1).alternativeFullNames());
        FontFile file = FontFile.open(path);
        for (FontInfo face : faces) {
            assertEquals(file.face(face.faceIndex()).fullName(), face.fullName());
        }
        assertThrows(UnsupportedOperationException.class, () -> faces.remove(0));
        assertThrows(UnsupportedOperationException.class, () -> faces.get(1).alternativeFullNames().clear());
        Files.delete(path); // It is closed, which matters on Windows.
        assertThrows(NoSuchFileException.class, () -> FontFile.inspect(path));
    }

    // Reads

    @Test
    void readsNamesAndPitchTogetherIfTheyAreClose() throws IOException {
        int names = 5_000_000;
        int post = names + TAHOMA.length;
        Channel channel = new Channel(new Builder(10_000_000).table(names, TAHOMA).table(post, post(1))
                .directory(0, TRUETYPE, "glyf", 10_000, 4_000_000, "name", names, TAHOMA.length, "post", post, 32)
                .build());
        assertEquals("Tahoma Bold", FontInspector.inspect(channel).getFirst().fullName().orElseThrow());
        assertEquals(List.of(new Read(0, BLOCK), new Read(names, TAHOMA.length + 16)), channel.reads);
    }

    @Test
    void readsOnlyThePitchIfPostIsFarAway() throws IOException {
        // In the first font, there is exactly the allowed gap.
        int names = 100_000;
        for (int extra = 0; extra < 2; extra++) {
            int pitch = names + TAHOMA.length + FontInspector.MAX_GAP + extra;
            Channel channel = new Channel(new Builder(1_000_000).table(names, TAHOMA).table(pitch - 12, post(1))
                    .directory(0, TRUETYPE, "name", names, TAHOMA.length, "post", pitch - 12, 50_000).build());
            assertTrue(FontInspector.inspect(channel).getFirst().monospace());
            assertEquals(extra == 0
                    ? List.of(new Read(0, BLOCK), new Read(names, pitch + 4 - names))
                    : List.of(new Read(0, BLOCK), new Read(names, TAHOMA.length), new Read(pitch, 4)), channel.reads);
        }
    }

    @Test
    void readsSmallFilesOnce() throws IOException {
        Channel channel = new Channel(new Builder(700).table(100, TAHOMA).table(660, post(1))
                .directory(0, TRUETYPE, "name", 100, TAHOMA.length, "post", 660, 32).build());
        FontInspector.inspect(channel);
        assertEquals(List.of(new Read(0, 700)), channel.reads);
    }

    @Test
    void continuesAfterShortReads() throws IOException {
        Channel channel = new Channel(new Builder(20_000).table(10_000, TAHOMA).table(15_000, post(1))
                .directory(0, TRUETYPE, "name", 10_000, TAHOMA.length, "post", 15_000, 32).build());
        channel.maxRead = 7;
        FontInfo face = FontInspector.inspect(channel).getFirst();
        assertEquals(Optional.of("Tahoma Bold"), face.fullName());
        assertTrue(face.monospace());
    }

    @Test
    void facesOfCollectionsDoNotReadSharedTablesAgain() throws IOException {
        byte[] other = names(new Name(EN_US, 4, "Other"));
        Builder builder = new Builder(200_000).collection(1, 100, 200, 300)
                .table(50_000, TAHOMA).table(100_000, other).table(150_000, post(1));
        builder.directory(100, TRUETYPE, "name", 50_000, TAHOMA.length, "post", 150_000, 32);
        builder.directory(200, CFF, "name", 100_000, other.length, "post", 150_000, 32);
        builder.directory(300, TRUETYPE, "name", 50_000, TAHOMA.length, "post", 150_000, 32);
        Channel channel = new Channel(builder.build());
        List<FontInfo> faces = FontInspector.inspect(channel);
        assertEquals(List.of("Tahoma Bold", "Other", "Tahoma Bold"),
                faces.stream().map(face -> face.fullName().orElseThrow()).toList());
        assertTrue(faces.stream().allMatch(FontInfo::monospace));
        assertEquals(List.of(new Read(0, BLOCK), new Read(50_000, TAHOMA.length), new Read(100_000, other.length),
                new Read(150_012, 4)), channel.reads);
    }

    @Test
    void readsNearbyTablesAcrossFacesTogetherInFileOrder() throws IOException {
        byte[] other = names(new Name(EN_US, 4, "Other"));
        Builder builder = new Builder(30_000).collection(1, 100, 200)
                .table(10_000, TAHOMA).table(11_000, other).table(12_000, post(1));
        builder.directory(100, TRUETYPE, "name", 11_000, other.length, "post", 12_000, 32);
        builder.directory(200, TRUETYPE, "name", 10_000, TAHOMA.length, "post", 12_000, 32);
        Channel channel = new Channel(builder.build());
        List<FontInfo> faces = FontInspector.inspect(channel);
        assertEquals(List.of("Other", "Tahoma Bold"),
                faces.stream().map(face -> face.fullName().orElseThrow()).toList());
        assertTrue(faces.stream().allMatch(FontInfo::monospace));
        assertEquals(List.of(new Read(0, BLOCK), new Read(10_000, 2_016)), channel.reads);
    }

    @Test
    void directoriesCanBeAnywhere() throws IOException {
        // The second one starts in the first block, the third and fourth are next to each other.
        Builder builder = new Builder(100_000).collection(2, 100, BLOCK - 20, 50_000, 50_100).table(200, TAHOMA);
        for (int offset : new int[] { 100, BLOCK - 20, 50_000, 50_100 }) {
            builder.directory(offset, TRUETYPE, "name", 200, TAHOMA.length);
        }
        Channel channel = new Channel(builder.build());
        assertEquals(List.of(0, 1, 2, 3), FontInspector.inspect(channel).stream().map(FontInfo::faceIndex).toList());
        assertEquals(List.of(new Read(0, BLOCK), new Read(BLOCK - 20, 28), new Read(50_000, BLOCK)), channel.reads);
    }

    @Test
    void readsMoreForLongHeadersAndDirectories() throws IOException {
        int count = 2000;
        int[] offsets = new int[count];
        Arrays.fill(offsets, 10_000);
        byte[] collection = new Builder(20_000).collection(1, offsets).table(11_000, TAHOMA)
                .directory(10_000, TRUETYPE, "name", 11_000, TAHOMA.length).build();
        Channel channel = new Channel(collection);
        List<FontInfo> faces = FontInspector.inspect(channel);
        assertEquals(count, faces.size());
        assertEquals(new FontInfo(count - 1, Optional.of("Tahoma Bold"), List.of("Tahoma Negreta", "Tahoma Fett"),
                Optional.of("Tahoma"), Optional.of("Bold"), false), faces.getLast());
        assertEquals(List.of(new Read(0, BLOCK), new Read(0, 24 + 4 * count), new Read(10_000, BLOCK)), channel.reads);

        Object[] tables = new Object[3 * 300];
        for (int i = 0; i < 300; i++) {
            tables[3 * i] = i == 299 ? "name" : "t%03d".formatted(i);
            tables[3 * i + 1] = 10_000;
            tables[3 * i + 2] = TAHOMA.length;
        }
        channel = new Channel(new Builder(20_000).table(10_000, TAHOMA).directory(0, TRUETYPE, tables).build());
        assertEquals(Optional.of("Tahoma Bold"), FontInspector.inspect(channel).getFirst().fullName());
        assertEquals(List.of(new Read(0, BLOCK), new Read(0, 12 + 16 * 300), new Read(10_000, TAHOMA.length)),
                channel.reads);
    }

    // Missing and malformed data

    @Test
    void missingTablesOnlyMakeTheirDataUnavailable() throws IOException {
        FontInfo none = new FontInfo(0, Optional.empty(), List.of(), Optional.empty(), Optional.empty(), false);
        assertEquals(List.of(none), inspect(new Builder(12).directory(0, TRUETYPE).build()));

        byte[] malformed = TAHOMA.clone();
        malformed[1] = 9; // version
        for (Object[] name : new Object[][] { { "name", 100, TAHOMA.length }, { "name", 200, 5 },
                { "name", -1, -1 }, { "name", 200, 801 }, { "name", 1000, 0 }, { "Name", 200, TAHOMA.length } }) {
            byte[] file = new Builder(1000).table(100, Arrays.copyOf(malformed, 100)).table(200, TAHOMA)
                    .table(900, post(1))
                    .directory(0, TRUETYPE, name[0], name[1], name[2], "post", 900, 32).build();
            assertEquals(List.of(new FontInfo(
                    0, Optional.empty(), List.of(), Optional.empty(), Optional.empty(), true)), inspect(file));
        }
        for (int[] post : new int[][] { { 900, 15 }, { 900, 101 }, { -1, 32 }, { 900, -1 } }) {
            byte[] file = new Builder(1000).table(100, TAHOMA).table(900, post(1))
                    .directory(0, TRUETYPE, "name", 100, TAHOMA.length, "post", post[0], post[1]).build();
            FontInfo face = inspect(file).getFirst();
            assertEquals(Optional.of("Tahoma Bold"), face.fullName());
            assertFalse(face.monospace());
        }
    }

    @Test
    void readsNoMoreThanAUsableNameTable() throws IOException {
        Channel channel = new Channel(new Builder(5_000_000).table(10_000, TAHOMA)
                .directory(0, TRUETYPE, "name", 10_000, 4_000_000).build());
        assertEquals(Optional.of("Tahoma Bold"), FontInspector.inspect(channel).getFirst().fullName());
        assertEquals(List.of(new Read(0, BLOCK), new Read(10_000, 3 * 0xFFFF)), channel.reads);
    }

    @Test
    void leavesOutMalformedFacesOfCollections() throws IOException {
        Builder builder = new Builder(10_000).collection(1, -1, 100, 200, 9_990, 300).table(1000, TAHOMA);
        builder.directory(100, 0xDEADBEEF);
        builder.directory(200, TRUETYPE, "name", 1000, TAHOMA.length);
        builder.directory(300, TRUETYPE, "name", 1000, TAHOMA.length, "name", 1000, TAHOMA.length);
        List<FontInfo> faces = inspect(builder.build());
        assertEquals(1, faces.size());
        assertEquals(2, faces.getFirst().faceIndex());
        assertEquals(Optional.of("Tahoma Bold"), faces.getFirst().fullName());

        assertRejected("no face", new Builder(100).collection(1, -1, 1000).build());
    }

    @Test
    void rejectsOtherFilesAfterOneRead() {
        byte[] text = "This is not a font. ".repeat(1000).getBytes(StandardCharsets.US_ASCII);
        Channel channel = new Channel(text);
        assertThrows(FontFormatException.class, () -> FontInspector.inspect(channel));
        assertEquals(List.of(new Read(0, BLOCK)), channel.reads);

        assertRejected("", new byte[0]);
        assertRejected("", new byte[3]);
        assertRejected("duplicate table", new Builder(1000)
                .directory(0, TRUETYPE, "name", 0, 0, "name", 0, 0).build());
        assertRejected("no faces", new Builder(100).collection(1).build());
        assertRejected("version 3.0", new Builder(100).collection(3, 50).build());
        assertRejected("signature", new Builder(20).collection(2, 0).build());
        assertRejected("collection offsets", ByteBuffer.allocate(100).putInt(0x74746366).putInt(0x00010000)
                .putInt(100).array());
        assertRejected("faces", ByteBuffer.allocate(100).putInt(0x74746366).putInt(0x00010000).putInt(-1).array());
    }

    @Test
    void truncatedFilesNeverFailInAnotherWay() throws IOException {
        byte[] file = new Builder(700).collection(2, 40, 90).table(140, TAHOMA).table(660, post(1))
                .directory(40, TRUETYPE, "name", 140, TAHOMA.length, "post", 660, 32)
                .directory(90, TRUETYPE, "name", 140, TAHOMA.length, "post", 660, 32).build();
        for (int length = 0; length < file.length; length++) {
            byte[] truncated = Arrays.copyOf(file, length);
            if (length < 40 + 44) { // the first directory
                assertThrows(FontFormatException.class, () -> inspect(truncated), "length " + length);
            } else {
                assertEquals(length < 90 + 44 ? 1 : 2, inspect(truncated).size());
            }
        }
    }

    @Test
    void limitsOverlappingNames() {
        // Every face has its own table with up to 16 MiB of strings, but all of them share the storage.
        int faces = 10;
        int records = 200;
        int length = 65534;
        int tableSize = 6 + 12 * records;
        ByteBuffer file = ByteBuffer.allocate(4000 + faces * tableSize + length);
        int[] offsets = new int[faces];
        Builder builder = new Builder(file.capacity());
        for (int i = 0; i < faces; i++) {
            offsets[i] = 100 + 28 * i;
            int start = 4000 + i * tableSize;
            ByteBuffer table = ByteBuffer.allocate(tableSize).putShort((short) 0).putShort((short) records)
                    .putShort((short) ((faces - i) * tableSize));
            for (int j = 0; j < records; j++) {
                table.putShort((short) 3).putShort((short) 1).putShort((short) EN_US).putShort((short) 300)
                        .putShort((short) length).putShort((short) 0);
            }
            builder.table(start, table.array())
                    .directory(offsets[i], TRUETYPE, "name", start, file.capacity() - start);
        }
        assertRejected("limit", builder.collection(1, offsets).build());
    }

    @Test
    void reportsFilesThatBecomeShorter() {
        Channel channel = new Channel(new Builder(20_000)
                .directory(0, TRUETYPE, "name", 10_000, 100).build());
        channel.end = 10_050;
        assertThrows(EOFException.class, () -> FontInspector.inspect(channel));
    }

    private static void assertRejected(String message, byte[] file) {
        FontFormatException e = assertThrows(FontFormatException.class, () -> inspect(file));
        assertTrue(e.getMessage().contains(message), e::getMessage);
    }

    private static List<FontInfo> inspect(byte[] file) throws IOException {
        return FontInspector.inspect(new Channel(file));
    }

    private static byte[] post(int isFixedPitch) {
        return ByteBuffer.allocate(32).putInt(0x00030000).putInt(12, isFixedPitch).array();
    }

    private record Name(int language, int id, String value) {}

    /** Creates a table with Windows names. */
    private static byte[] names(Name... names) {
        int start = 6 + 12 * names.length;
        int size = start + Arrays.stream(names).mapToInt(name -> 2 * name.value.length()).sum();
        ByteBuffer table = ByteBuffer.allocate(size)
                .putShort((short) 0).putShort((short) names.length).putShort((short) start);
        int offset = 0;
        for (Name name : names) {
            byte[] value = name.value.getBytes(StandardCharsets.UTF_16BE);
            table.putShort((short) 3).putShort((short) 1).putShort((short) name.language).putShort((short) name.id)
                    .putShort((short) value.length).putShort((short) offset);
            table.put(start + offset, value);
            offset += value.length;
        }
        return table.array();
    }

    /** Places directories and tables anywhere in a file. */
    private static final class Builder {

        private final ByteBuffer file;

        Builder(int size) {
            file = ByteBuffer.allocate(size);
        }

        Builder table(int offset, byte[] data) {
            file.put(offset, data);
            return this;
        }

        Builder collection(int version, int... offsets) {
            file.position(0).putInt(0x74746366).putInt(version << 16).putInt(offsets.length);
            file.asIntBuffer().put(offsets);
            return this;
        }

        /** Takes the tag, offset and length of every table. */
        Builder directory(int offset, int version, Object... tables) {
            file.position(offset).putInt(version).putShort((short) (tables.length / 3)).putShort((short) 0).putInt(0);
            for (int i = 0; i < tables.length; i += 3) {
                file.put(((String) tables[i]).getBytes(StandardCharsets.US_ASCII)).putInt(0)
                        .putInt((int) tables[i + 1]).putInt((int) tables[i + 2]);
            }
            return this;
        }

        byte[] build() {
            return file.array();
        }
    }

    private record Read(long offset, int length) {}

    /** Records what is requested from a file. */
    private static final class Channel implements SeekableByteChannel {

        final List<Read> reads = new ArrayList<>();
        int maxRead = Integer.MAX_VALUE;
        int end;
        private final byte[] data;
        private int position;

        Channel(byte[] data) {
            this.data = data;
            end = data.length;
        }

        @Override
        public int read(ByteBuffer target) {
            reads.add(new Read(position, target.remaining()));
            if (position >= end) {
                return -1;
            }
            int count = Math.min(Math.min(target.remaining(), maxRead), end - position);
            target.put(data, position, count);
            position += count;
            return count;
        }

        @Override
        public long position() {
            return position;
        }

        @Override
        public SeekableByteChannel position(long position) {
            this.position = Math.toIntExact(position);
            return this;
        }

        @Override
        public long size() {
            return data.length;
        }

        @Override
        public int write(ByteBuffer source) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SeekableByteChannel truncate(long size) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isOpen() {
            return true;
        }

        @Override
        public void close() {
            fail("The caller closes the channel");
        }
    }
}
