package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ViewerFileTest {

    @Test
    void trueTypeOutlinesAlsoWorkWithAnOtfExtension() throws FontFormatException {
        ViewerFile file = new ViewerFile(Path.of("example.otf"), new TestFont().bytes());
        assertTrue(file.faceLabels().isEmpty());
        assertEquals("simple", file.firstReadableFace().glyph(2).kind());
    }

    @Test
    void switchingFacesUsesTheMappingOfEachFace() throws FontFormatException {
        ViewerFile file = collection(new TestFont().map('A', 'A', 2).bytes(), new TestFont().map('B', 'B', 2).bytes());
        assertEquals(List.of("Face 1", "Face 2"), file.faceLabels());
        ViewerFont first = file.firstReadableFace();
        ViewerFont second = file.openFace(1);
        assertEquals(0, first.faceIndex());
        assertEquals(1, second.faceIndex());
        assertEquals(2, first.selectCodePoint('A').glyphId());
        assertTrue(second.selectCodePoint('A').isMissing());
        assertEquals(2, second.selectCodePoint('B').glyphId());
        assertEquals(4, first.glyph(2).outline().pointCount());
    }

    @Test
    void skipsBrokenFacesWithoutRenumbering() throws FontFormatException {
        ViewerFile file = collection(new byte[12], new TestFont().bytes());
        assertEquals(1, file.firstReadableFace().faceIndex());
        assertThrows(FontFormatException.class, () -> file.openFace(0));
        assertEquals(2, file.faceLabels().size());
    }

    private static ViewerFile collection(byte[] first, byte[] second) throws FontFormatException {
        ByteBuffer file = ByteBuffer.allocate(20 + first.length + second.length);
        file.putInt(0x74746366).putInt(0x00010000).putInt(2).putInt(20).putInt(20 + first.length);
        for (byte[] face : List.of(first, second)) {
            int start = file.position();
            file.put(face);
            for (int i = 0; i < file.getShort(start + 4); i++) {
                int field = start + 12 + 16 * i + 8;
                file.putInt(field, start + file.getInt(field));
            }
        }
        return new ViewerFile(Path.of("test.ttc"), file.array());
    }
}
