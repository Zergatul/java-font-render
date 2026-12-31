package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;

/** Classes that compare by value, although they are not records because of their internal components. */
class ValueSemanticsTest {

    private static final Rasterizer SAMPLES = new ReferenceSupersamplingRasterizer(4);
    private static final GlyphPosition ORIGIN = new GlyphPosition.Unrestricted(3, -4, 0.25, 0.5);

    private final FontFace face = face();
    private final FontInstance instance = face.defaultInstance();

    @Test
    void scaledFonts() {
        ScaledFont font = new ScaledFont(instance, 12.5);
        assertSame(instance, font.instance());
        assertSame(face, font.face());
        assertEquals(12.5, font.pixelsPerEm());
        assertValue(font, new ScaledFont(face, 12.5),
                new ScaledFont(face, 12.25), new ScaledFont(face(), 12.5));
        assertEquals("ScaledFont[instance=" + instance + ", pixelsPerEm=12.5]", font.toString());
        assertThrows(NullPointerException.class, () -> new ScaledFont((FontInstance) null, 12));
    }

    @Test
    void glyphKeys() throws FontFormatException {
        FontFace.Key token = face.key();
        NormalizedCoordinates coordinates = instance.coordinates();
        FontInstance bold = GlyphCacheTest.variable().instance(VariationSettings.DEFAULT.with("wght", 800));
        GlyphKey key = new GlyphKey(token, coordinates, 1, 0.5, 0.25, 0.75, SAMPLES);
        assertSame(token, key.face());
        assertSame(coordinates, key.coordinates());
        assertEquals(1, key.glyphId());
        assertEquals(0.5, key.scale());
        assertEquals(0.25, key.fractionX());
        assertEquals(0.75, key.fractionY());
        assertSame(SAMPLES, key.rasterizer());
        assertValue(key, new GlyphKey(token, coordinates, 1, 0.5, 0.25, 0.75, new ReferenceSupersamplingRasterizer(4)),
                new GlyphKey(face().key(), coordinates, 1, 0.5, 0.25, 0.75, SAMPLES),
                new GlyphKey(token, bold.coordinates(), 1, 0.5, 0.25, 0.75, SAMPLES),
                new GlyphKey(token, coordinates, 2, 0.5, 0.25, 0.75, SAMPLES),
                new GlyphKey(token, coordinates, 1, 0.75, 0.25, 0.75, SAMPLES),
                new GlyphKey(token, coordinates, 1, 0.5, 0.5, 0.75, SAMPLES),
                new GlyphKey(token, coordinates, 1, 0.5, 0.25, 0.5, SAMPLES),
                new GlyphKey(token, coordinates, 1, 0.5, 0.25, 0.75, SAMPLES.hintedCacheKey()));
        assertEquals("GlyphKey[face=" + token + ", coordinates=" + coordinates + ", glyphId=1, scale=0.5, "
                + "fractionX=0.25, fractionY=0.75, rasterizer=" + SAMPLES + "]", key.toString());
        assertThrows(NullPointerException.class, () -> new GlyphKey(null, coordinates, 1, 1, 0, 0, SAMPLES));
        assertThrows(NullPointerException.class, () -> new GlyphKey(token, null, 1, 1, 0, 0, SAMPLES));
        assertThrows(NullPointerException.class, () -> new GlyphKey(token, coordinates, 1, 1, 0, 0, null));
    }

    @Test
    void glyphRequests() throws FontFormatException {
        GlyphKey key = key(1);
        Outline outline = face.outline(1);
        GlyphRequest request = new GlyphRequest(key, outline, SAMPLES);
        assertSame(key, request.key());
        assertSame(outline, request.outline());
        assertSame(SAMPLES, request.rasterizer());
        assertValue(request, new GlyphRequest(key(1), outline, new ReferenceSupersamplingRasterizer(4)),
                new GlyphRequest(key(2), outline, SAMPLES),
                new GlyphRequest(key, face.outline(2), SAMPLES),
                new GlyphRequest(key, outline, new ReferenceSupersamplingRasterizer(5)));
        assertEquals("GlyphRequest[key=" + key + ", outline=" + outline + ", rasterizer=" + SAMPLES + "]",
                request.toString());
        assertThrows(NullPointerException.class, () -> new GlyphRequest(null, outline, SAMPLES));
        assertThrows(NullPointerException.class, () -> new GlyphRequest(key, null, SAMPLES));
        assertThrows(NullPointerException.class, () -> new GlyphRequest(key, outline, null));
    }

    @Test
    void deferredLayers() {
        ColorLayer source = new ColorLayer(1, 0);
        DeferredMask mask = mask();
        DeferredLayer layer = new DeferredLayer(source, mask, 0xFF102030);
        assertSame(source, layer.layer());
        assertSame(mask, layer.mask());
        assertEquals(0xFF102030, layer.color());
        assertValue(layer, new DeferredLayer(new ColorLayer(1, 0), mask, 0xFF102030),
                new DeferredLayer(new ColorLayer(2, 0), mask, 0xFF102030),
                new DeferredLayer(source, mask(), 0xFF102030), // masks belong to one draw
                new DeferredLayer(source, mask, 0));
        assertEquals("DeferredLayer[layer=" + source + ", mask=" + mask + ", color=" + 0xFF102030 + "]",
                layer.toString());
    }

    @Test
    void variationAxes() {
        Optional<String> name = Optional.of("Weight");
        VariationAxis axis = new VariationAxis("wght", 100, 400, 900, false, 256, name);
        assertValue(axis, new VariationAxis("wght", 100, 400, 900, false, 256, Optional.of("Weight")),
                new VariationAxis("wdth", 100, 400, 900, false, 256, name),
                new VariationAxis("wght", 101, 400, 900, false, 256, name),
                new VariationAxis("wght", 100, 401, 900, false, 256, name),
                new VariationAxis("wght", 100, 400, 901, false, 256, name),
                new VariationAxis("wght", 100, 400, 900, true, 256, name),
                new VariationAxis("wght", 100, 400, 900, false, 257, name),
                new VariationAxis("wght", 100, 400, 900, false, 256, Optional.empty()));
        assertEquals("VariationAxis[tag=wght, minValue=100.0, defaultValue=400.0, maxValue=900.0, hidden=false, "
                + "nameId=256, name=Optional[Weight]]", axis.toString());
        assertThrows(IllegalArgumentException.class,
                () -> new VariationAxis("wght", 100, Double.NaN, 900, false, 256, name));
        assertThrows(NullPointerException.class, () -> new VariationAxis(null, 100, 400, 900, false, 256, name));
        assertThrows(NullPointerException.class, () -> new VariationAxis("wght", 100, 400, 900, false, 256, null));
    }

    @Test
    void namedInstances() {
        Optional<String> name = Optional.of("Bold");
        Optional<String> postScriptName = Optional.of("Test-Bold");
        OptionalInt id = OptionalInt.of(258);
        List<Double> values = new ArrayList<>(List.of(900.0));
        NamedInstance named = new NamedInstance(257, name, id, postScriptName, values);
        values.clear(); // It has a copy.
        assertValue(named, new NamedInstance(257, name, id, postScriptName, List.of(900.0)),
                new NamedInstance(256, name, id, postScriptName, List.of(900.0)),
                new NamedInstance(257, Optional.empty(), id, postScriptName, List.of(900.0)),
                new NamedInstance(257, name, OptionalInt.empty(), postScriptName, List.of(900.0)),
                new NamedInstance(257, name, id, Optional.empty(), List.of(900.0)),
                new NamedInstance(257, name, id, postScriptName, List.of(901.0)));
        assertEquals("NamedInstance[nameId=257, name=Optional[Bold], postScriptNameId=OptionalInt[258], "
                + "postScriptName=Optional[Test-Bold], values=[900.0]]", named.toString());
        assertThrows(NullPointerException.class, () -> new NamedInstance(257, null, id, postScriptName, values));
        assertThrows(NullPointerException.class, () -> new NamedInstance(257, name, null, postScriptName, values));
        assertThrows(NullPointerException.class, () -> new NamedInstance(257, name, id, null, values));
    }

    /** @param others differ from the value in one component each */
    private static void assertValue(Object value, Object equal, Object... others) {
        assertNotSame(value, equal);
        assertEquals(value, equal);
        assertEquals(equal, value);
        assertEquals(value.hashCode(), equal.hashCode());
        assertNotEquals(null, value);
        assertNotEquals("text", value);
        for (Object other : List.of(others)) {
            assertNotEquals(value, other);
            assertNotEquals(other, value);
        }
    }

    private GlyphKey key(int glyphId) {
        return GlyphKey.of(instance, glyphId, 1, ORIGIN, SAMPLES);
    }

    private DeferredMask mask() {
        return new DeferredMask(ORIGIN, key(1), () -> fail(), SAMPLES);
    }

    private static FontFace face() {
        try {
            return FontFaceTest.face(TextLineTest.tables());
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }
}
