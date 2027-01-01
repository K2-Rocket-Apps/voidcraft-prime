package dev.voidcraft.contract.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.BodyPresentation;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.celestial.SurfaceCategory;
import dev.voidcraft.model.content.ContentLimits;
import dev.voidcraft.model.space.WorldVector;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #37's sky wire format: directions and apparent sizes, bounded, and nothing positional. */
class SkyProjectionCodecTest {

    private final SkyProjectionCodec codec = new SkyProjectionCodec();

    private static CelestialProjection body(String path, double x, double y, double z, double angle) {
        double length = Math.sqrt(x * x + y * y + z * z);
        return new CelestialProjection(new CelestialKey("voidcraft", path), CelestialKind.PLANET,
                new WorldVector(x / length, y / length, z / length), angle, SpaceLod.SHELL);
    }

    private static void assertSameSky(SkyProjection expected, SkyProjection actual) {
        assertEquals(expected.available(), actual.available());
        assertEquals(expected.revision(), actual.revision());
        assertEquals(expected.truncated(), actual.truncated());
        assertEquals(expected.bodies().size(), actual.bodies().size());
        for (int i = 0; i < expected.bodies().size(); i++) {
            CelestialProjection want = expected.bodies().get(i);
            CelestialProjection got = actual.bodies().get(i);
            assertEquals(want.key(), got.key());
            assertEquals(want.kind(), got.kind());
            assertEquals(want.lod(), got.lod());
            assertEquals(want.appearance(), got.appearance());
            // Apparent size travels as a float, like the direction: an exact double plus a body
            // radius the client knows is an exact distance, which ADR-0025 D8 keeps server-side.
            assertEquals((float) want.angularRadiusRadians(), (float) got.angularRadiusRadians());
            // Directions travel as floats: a float unit vector is good to ~6e-8 rad, a thousandth of
            // a pixel on any screen, and it is what keeps a 64-body sky inside a few kilobytes.
            assertEquals(want.direction().x(), got.direction().x(), 1.0e-6);
            assertEquals(want.direction().y(), got.direction().y(), 1.0e-6);
            assertEquals(want.direction().z(), got.direction().z(), 1.0e-6);
        }
    }

    @Test
    @DisplayName("a sky round-trips: keys, kinds and levels exactly, directions and angles to float precision")
    void roundTrip() {
        SkyProjection sky = new SkyProjection(true, 7L, List.of(
                new CelestialProjection(new CelestialKey("voidcraft", "sol"), CelestialKind.STAR,
                        new WorldVector(0, 0, 1), 4.6e-3, SpaceLod.SHELL),
                body("sol/earth", 0.3, -0.2, 0.9, 4.2e-5)), 3);
        SkyProjection decoded = codec.decode(codec.encode(sky));
        assertSameSky(sky, decoded);
        decoded.bodies().forEach(projection -> assertEquals(1.0, projection.direction().length(),
                CelestialProjection.UNIT_TOLERANCE, "a decoded direction is renormalised to unit"));
    }

    @Test
    @DisplayName("ADR-0194: the galaxy the viewer stands in round-trips, and a sky with none costs one byte more")
    void galaxyRoundTrips() {
        List<CelestialProjection> bodies = List.of(body("ilith", 0, 0, 1, 1.0e-3));
        CelestialKey andromeda = new CelestialKey("voidcraft", "andromeda");
        SkyProjection there = new SkyProjection(true, 9L, bodies, 0, Optional.of(andromeda));
        assertEquals(Optional.of(andromeda), codec.decode(codec.encode(there)).galaxy());
        SkyProjection none = new SkyProjection(true, 9L, bodies, 0);
        assertEquals(Optional.empty(), none.galaxy());
        assertEquals(Optional.empty(), codec.decode(codec.encode(none)).galaxy());
        assertEquals(SkyProjectionCodec.encodedBytes(none) + 2 + 9 + 2 + 9, SkyProjectionCodec.encodedBytes(there));
        assertEquals(codec.encode(there).length, SkyProjectionCodec.encodedBytes(there));
        assertEquals(Optional.empty(), SkyProjection.omitted().galaxy());
        assertThrows(IllegalArgumentException.class, () -> new SkyProjection(false, 0L, List.of(), 0,
                Optional.of(andromeda)), "an omitted sky names no galaxy");
        byte[] bad = codec.encode(none);
        bad[SkyProjectionCodec.HEADER_BYTES - 1] = 2;
        assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(bad), "the flag is 0 or 1");
    }

    @Test
    @DisplayName("an omitted sky round-trips as omitted and costs a handful of bytes")
    void omitted() {
        byte[] bytes = codec.encode(SkyProjection.omitted());
        assertEquals(SkyProjection.omitted(), codec.decode(bytes));
        assertTrue(bytes.length <= 8, "omitted sky is " + bytes.length + " bytes");
    }

    @Test
    @DisplayName("the largest sky the LOD policy allows fits the published byte ceiling")
    void largestSkyFitsTheCeiling() {
        List<CelestialProjection> bodies = new ArrayList<>();
        String longPath = "x".repeat(SkyProjectionCodec.MAX_KEY_PART_CHARS);
        for (int i = 0; i < LodPolicy.MAX_PROJECTED_BODIES; i++) {
            String path = (i + "/" + longPath).substring(0, SkyProjectionCodec.MAX_KEY_PART_CHARS);
            bodies.add(new CelestialProjection(
                    new CelestialKey("n".repeat(SkyProjectionCodec.MAX_KEY_PART_CHARS), path),
                    CelestialKind.MOON, new WorldVector(1, 0, 0), 1.0e-4, SpaceLod.NEAR_FIELD));
        }
        byte[] bytes = codec.encode(new SkyProjection(true, Long.MAX_VALUE, bodies, Integer.MAX_VALUE));
        assertTrue(bytes.length <= SkyProjectionCodec.MAX_ENCODED_BYTES,
                bytes.length + " > " + SkyProjectionCodec.MAX_ENCODED_BYTES);
    }

    @Test
    @DisplayName("the standard LOD policy's worst-case sky fits ADR-0003's 16 KiB per-tick ceiling")
    void standardSkyFitsThePerTickCeiling() {
        // ADR-0003 D5's smallest hard per-tick ceiling is 16 KiB for one observer. The codec's own
        // ceiling covers the absolute cap of 256 bodies; what a server actually sends is bounded by
        // the configured policy, and that is the number that has to fit.
        List<CelestialProjection> bodies = new ArrayList<>();
        for (int i = 0; i < LodPolicy.standard().maxProjectedBodies(); i++) {
            bodies.add(new CelestialProjection(
                    new CelestialKey("n".repeat(SkyProjectionCodec.MAX_KEY_PART_CHARS),
                            String.format("%0" + SkyProjectionCodec.MAX_KEY_PART_CHARS + "d", i)),
                    CelestialKind.STATION, new WorldVector(0, 1, 0), 1.0e-4, SpaceLod.IMPOSTOR));
        }
        int bytes = codec.encode(new SkyProjection(true, 1L, bodies, 0)).length;
        assertTrue(bytes <= 16 * 1024, bytes + " bytes");
    }

    @Test
    @DisplayName("encoding refuses a sky over the body cap, or a key part over its length cap")
    void encodingRefusesOversize() {
        List<CelestialProjection> tooMany = new ArrayList<>();
        for (int i = 0; i <= LodPolicy.MAX_PROJECTED_BODIES; i++) {
            tooMany.add(body("b" + i, 1, 0, 0, 1.0e-4));
        }
        assertThrows(IllegalArgumentException.class,
                () -> codec.encode(new SkyProjection(true, 1L, tooMany, 0)));
        SkyProjection longKey = new SkyProjection(true, 1L, List.of(
                body("p".repeat(SkyProjectionCodec.MAX_KEY_PART_CHARS + 1), 1, 0, 0, 1.0e-4)), 0);
        assertThrows(IllegalArgumentException.class, () -> codec.encode(longKey));
    }

    @Test
    @DisplayName("decoding is strict: version, truncation, trailing bytes, counts and ordinals are refused")
    void strictDecoding() {
        byte[] good = codec.encode(new SkyProjection(true, 2L, List.of(body("sol/earth", 0, 1, 0, 1.0e-4)), 0));

        byte[] versioned = good.clone();
        versioned[0] = 9;
        assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(versioned));
        assertThrows(MalformedSkyProjectionException.class,
                () -> codec.decode(Arrays.copyOf(good, good.length - 1)));
        assertThrows(MalformedSkyProjectionException.class,
                () -> codec.decode(Arrays.copyOf(good, good.length + 1)));

        // version(1) available(1) revision(8) truncated(4) count(2) galaxy flag(1): the count is bytes 14-15, and
        // the bodies start at HEADER_BYTES.
        byte[] hugeCount = good.clone();
        hugeCount[14] = (byte) 0x7f;
        assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(hugeCount));

        // The kind ordinal follows the two key strings; corrupt it to one no enum has.
        byte[] badKind = good.clone();
        int kindOffset = SkyProjectionCodec.HEADER_BYTES + 2 + "voidcraft".length() + 2 + "sol/earth".length();
        badKind[kindOffset] = (byte) 99;
        assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(badKind));

        // A direction that is not near unit length is not a direction a server wrote.
        byte[] notUnit = good.clone();
        int directionOffset = kindOffset + 1;
        notUnit[directionOffset] = (byte) 0x41; // x becomes ~8.0f
        assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(notUnit));
    }

    @Test
    @DisplayName("the key cap is CelestialKey's, so the registry refuses at admission what this cannot send")
    void keyCapIsShared() {
        assertEquals(dev.voidcraft.model.celestial.CelestialKey.MAX_REPLICABLE_PART_CHARS,
                SkyProjectionCodec.MAX_KEY_PART_CHARS);
    }

    @Test
    @DisplayName("decoding refuses a key byte above 0x7f, which the encoder can never write")
    void nonAsciiKeyByteIsRefused() {
        byte[] good = codec.encode(new SkyProjection(true, 2L, List.of(body("sol/earth", 0, 1, 0, 1.0e-4)), 0));
        byte[] high = good.clone();
        high[SkyProjectionCodec.HEADER_BYTES + 2] = (byte) 0xc3; // first byte of the namespace
        assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(high));
    }

    @Test
    @DisplayName("an angle that is NaN or not positive is refused on decode")
    void badAngleIsRefused() {
        byte[] good = codec.encode(new SkyProjection(true, 2L, List.of(body("sol/earth", 0, 1, 0, 1.0e-4)), 0));
        int angleOffset = SkyProjectionCodec.HEADER_BYTES + 2 + "voidcraft".length() + 2 + "sol/earth".length()
                + 1 + 12;
        byte[] nan = good.clone();
        nan[angleOffset] = (byte) 0x7f;
        nan[angleOffset + 1] = (byte) 0xc0;
        assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(nan));
        byte[] negative = good.clone();
        negative[angleOffset] = (byte) (negative[angleOffset] | 0x80);
        assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(negative));
    }

    @Test
    @DisplayName("the wire form carries no coordinate: its size does not depend on where the observer is")
    void noCoordinates() {
        // Two skies differing only in revision are byte-for-byte the same length; nothing about the
        // observer's world position exists in the format to make them differ.
        SkyProjection a = new SkyProjection(true, 1L, List.of(body("sol/earth", 0, 0, 1, 1.0e-4)), 0);
        SkyProjection b = new SkyProjection(true, 999_999L, List.of(body("sol/earth", 1, 0, 0, 1.0e-4)), 0);
        assertEquals(codec.encode(a).length, codec.encode(b).length);
        assertEquals(SkyProjectionCodec.HEADER_BYTES + SkyProjectionCodec.bodyBytes(a.bodies().get(0)),
                codec.encode(a).length);
    }

    @Test
    @DisplayName("encodedBytes is exactly the length encode produces, for an omitted, an empty and a full sky")
    void encodedBytesIsTheEncodedLength() {
        List<SkyProjection> skies = List.of(
                SkyProjection.omitted(),
                new SkyProjection(true, 3L, List.of(), 0),
                new SkyProjection(true, 7L, List.of(body("sol/earth", 0.3, -0.2, 0.9, 4.2e-5),
                        body("a_much_longer_path_than_the_first/g1/7031.-1.0", 1, 0, 0, 1.0e-3)), 5));
        for (SkyProjection sky : skies) {
            assertEquals(codec.encode(sky).length, SkyProjectionCodec.encodedBytes(sky), sky.toString());
        }
    }

    @Test
    @DisplayName("the most an operator may set projected_per_observer to fits ADR-0003 D5's 16 KiB per tick")
    void theConfigurableCeilingFitsOneTick() {
        // A review found the ceiling was 256, which is 38,672 bytes at the longest keys: a setting that
        // either did nothing or, had the interest manager's own cap been lifted, threw on encode and left
        // the player with no sky at all.
        int worst = SkyProjectionCodec.HEADER_BYTES
                + ContentLimits.CEILING_PROJECTED_PER_OBSERVER * SkyProjectionCodec.MAX_BODY_BYTES;
        assertTrue(worst <= 16 * 1024, "a sky of the ceiling's size is " + worst + " bytes at the longest keys");
    }

    private static CelestialProjection looking(String path, CelestialKind kind, SkyAppearance appearance) {
        return new CelestialProjection(new CelestialKey("voidcraft", path), kind, new WorldVector(0, 1, 0), 1.0e-3,
                SpaceLod.SHELL, appearance);
    }

    /** What a version 1 sky looked like on the wire: no appearance byte after the level of detail. */
    private static byte[] versionOnePayload() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(1);
            out.writeBoolean(true);
            out.writeLong(2L);
            out.writeInt(0);
            out.writeShort(1);
            out.writeShort("voidcraft".length());
            out.writeBytes("voidcraft");
            out.writeShort("sol/earth".length());
            out.writeBytes("sol/earth");
            out.writeByte(CelestialKind.PLANET.ordinal());
            out.writeFloat(0f);
            out.writeFloat(1f);
            out.writeFloat(0f);
            out.writeFloat(1.0e-4f);
            out.writeByte(SpaceLod.SHELL.ordinal());
        }
        return bytes.toByteArray();
    }

    @Test
    @DisplayName("wire v4: every appearance and the asteroid kind round-trip exactly")
    void appearanceAndAsteroidRoundTrip() {
        List<CelestialProjection> bodies = new ArrayList<>();
        for (SkyAppearance appearance : SkyAppearance.values()) {
            bodies.add(looking("look_" + appearance.id(), CelestialKind.ASTEROID, appearance));
        }
        SkyProjection sky = new SkyProjection(true, 11L, bodies, 0);
        SkyProjection decoded = codec.decode(codec.encode(sky));
        assertSameSky(sky, decoded);
        for (int i = 0; i < bodies.size(); i++) {
            assertEquals(SkyAppearance.values()[i], decoded.bodies().get(i).appearance());
            assertEquals(CelestialKind.ASTEROID, decoded.bodies().get(i).kind());
        }
    }

    @Test
    @DisplayName("the codec is version 7, and a version 1 to 6 sky is refused as a version, not misread")
    void olderVersionsAreRefused() throws IOException {
        assertEquals(7, SkyProjectionCodec.VERSION);
        byte[] v1 = versionOnePayload();
        MalformedSkyProjectionException refusal =
                assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(v1));
        assertTrue(refusal.getMessage().contains("version"), refusal.getMessage());
        byte[] good = codec.encode(new SkyProjection(true, 2L, List.of(body("sol/earth", 0, 1, 0, 1.0e-4)), 0));
        assertEquals(7, good[0]);
        byte[] v2 = good.clone();
        v2[0] = 2;
        assertTrue(assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(v2))
                .getMessage().contains("version"), "a version 2 sky is refused for its version, not for an ordinal");
        byte[] v3 = good.clone();
        v3[0] = 3;
        assertTrue(assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(v3))
                .getMessage().contains("version"), "a version 3 sky is refused for its version, not for an ordinal");
        byte[] v4 = good.clone();
        v4[0] = 4;
        assertTrue(assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(v4))
                .getMessage().contains("version"), "a version 4 sky is refused for its version (ADR-0126)");
        byte[] v5 = good.clone();
        v5[0] = 5;
        assertTrue(assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(v5))
                .getMessage().contains("version"), "a version 5 sky is refused for its version (Issue #40)");
        byte[] v6 = good.clone();
        v6[0] = 6;
        assertTrue(assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(v6))
                .getMessage().contains("version"), "a version 6 sky is refused for its version (ADR-0194)");
        byte[] v8 = good.clone();
        v8[0] = 8;
        assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(v8));
        byte[] v0 = good.clone();
        v0[0] = 0;
        assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(v0));
    }

    @Test
    @DisplayName("wire v3 carries what slice 2 added: SIMULATED, the derelict kind and the station and derelict looks")
    void sliceTwoOrdinals() {
        assertEquals(3, SpaceLod.SIMULATED.ordinal());
        List<CelestialProjection> bodies = new ArrayList<>();
        for (SpaceLod lod : SpaceLod.values()) {
            for (CelestialKind kind : CelestialKind.values()) {
                bodies.add(new CelestialProjection(new CelestialKey("voidcraft", lod + "_" + kind), kind,
                        new WorldVector(0, 0, 1), 1.0e-3, lod, SkyAppearance.values()[kind.ordinal()
                                % SkyAppearance.values().length]));
            }
        }
        List<CelestialProjection> looks = new ArrayList<>();
        looks.add(looking("station_look", CelestialKind.STATION, SkyAppearance.STATION_STEEL));
        looks.add(looking("derelict_look", CelestialKind.DERELICT, SkyAppearance.DERELICT_RUST));
        bodies.addAll(looks);
        SkyProjection sky = new SkyProjection(true, 3L, bodies, 0);
        SkyProjection decoded = codec.decode(codec.encode(sky));
        assertSameSky(sky, decoded);
        assertTrue(decoded.bodies().stream().anyMatch(body -> body.lod() == SpaceLod.SIMULATED));
        assertTrue(decoded.bodies().stream().anyMatch(body -> body.kind() == CelestialKind.DERELICT));
    }

    @Test
    @DisplayName("wire v4 carries what slice 3 added: the anomaly and vessel kinds and the ion current and hull looks")
    void sliceThreeOrdinals() {
        assertEquals(8, CelestialKind.ANOMALY.ordinal());
        assertEquals(9, CelestialKind.VESSEL.ordinal());
        assertEquals(12, SkyAppearance.ION_CURRENT.ordinal());
        assertEquals(13, SkyAppearance.VESSEL_HULL.ordinal());
        List<CelestialProjection> bodies = new ArrayList<>();
        for (SpaceLod lod : SpaceLod.values()) {
            bodies.add(new CelestialProjection(new CelestialKey("voidcraft", "glow_" + lod), CelestialKind.ANOMALY,
                    new WorldVector(0, 0, 1), 0.03, lod, SkyAppearance.ION_CURRENT));
            bodies.add(new CelestialProjection(new CelestialKey("voidcraft", "hull_" + lod), CelestialKind.VESSEL,
                    new WorldVector(0, 1, 0), 3.0e-4, lod, SkyAppearance.VESSEL_HULL));
        }
        SkyProjection sky = new SkyProjection(true, 4L, bodies, 0);
        byte[] bytes = codec.encode(sky);
        assertEquals(SkyProjectionCodec.encodedBytes(sky), bytes.length);
        SkyProjection decoded = codec.decode(bytes);
        assertSameSky(sky, decoded);
        assertTrue(decoded.bodies().stream().anyMatch(body -> body.kind() == CelestialKind.ANOMALY
                && body.appearance() == SkyAppearance.ION_CURRENT));
        assertTrue(decoded.bodies().stream().anyMatch(body -> body.kind() == CelestialKind.VESSEL
                && body.appearance() == SkyAppearance.VESSEL_HULL));
    }

    @Test
    @DisplayName("an appearance ordinal no enum has is refused")
    void unknownAppearanceIsRefused() {
        byte[] good = codec.encode(new SkyProjection(true, 2L, List.of(body("sol/earth", 0, 1, 0, 1.0e-4)), 0));
        byte[] bad = good.clone();
        bad[bad.length - 1] = (byte) SkyAppearance.values().length;
        MalformedSkyProjectionException refusal =
                assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(bad));
        assertTrue(refusal.getMessage().contains("appearance"), refusal.getMessage());
        bad[bad.length - 1] = (byte) 0xff;
        assertTrue(assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(bad))
                .getMessage().contains("appearance"));
    }

    @Test
    @DisplayName("worst case: 64 bodies at the longest keys, seven of them presented, encode exactly and fit 16 KiB")
    void worstCaseIsExact() {
        List<CelestialProjection> bodies = new ArrayList<>();
        for (int i = 0; i < 64; i++) {
            bodies.add(new CelestialProjection(
                    new CelestialKey("n".repeat(SkyProjectionCodec.MAX_KEY_PART_CHARS),
                            String.format("%0" + SkyProjectionCodec.MAX_KEY_PART_CHARS + "d", i)),
                    CelestialKind.MOON, new WorldVector(0, 0, 1), 1.0e-4, SpaceLod.IMPOSTOR,
                    SkyAppearance.DUST_GREY,
                    i < BodyPresentation.MAX_PER_SKY ? Optional.of(presentation()) : Optional.empty()));
        }
        CelestialKey galaxy = new CelestialKey("n".repeat(SkyProjectionCodec.MAX_KEY_PART_CHARS),
                "g".repeat(SkyProjectionCodec.MAX_KEY_PART_CHARS));
        byte[] bytes = codec.encode(new SkyProjection(true, Long.MAX_VALUE, bodies, Integer.MAX_VALUE,
                Optional.of(galaxy)));
        assertEquals(SkyProjectionCodec.HEADER_BYTES + SkyProjectionCodec.MAX_GALAXY_BYTES
                + 64 * SkyProjectionCodec.MAX_BODY_BYTES + SkyProjectionCodec.MAX_PRESENTATIONS_BYTES, bytes.length);
        assertEquals(17 + 132 + 64 * 151 + 7 * 21, bytes.length);
        assertTrue(bytes.length <= 16 * 1024, bytes.length + " bytes is over the 16 KiB per-tick ceiling");
        assertEquals(SkyProjectionCodec.MAX_BODY_BYTES, SkyProjectionCodec.bodyBytes(bodies.get(63)));
    }

    @Test
    @DisplayName("the projection and the contract's sky declare no field that could hold a position or a range")
    void noPositionalFieldAnywhere() {
        for (Class<?> type : List.of(CelestialProjection.class, SkyProjection.class)) {
            for (RecordComponent component : type.getRecordComponents()) {
                String name = component.getName().toLowerCase(java.util.Locale.ROOT);
                for (String forbidden : List.of("position", "distance", "range", "coordinate", "point")) {
                    assertTrue(!name.contains(forbidden), type.getSimpleName() + "." + component.getName());
                }
                assertTrue(component.getType() != double.class
                        || component.getName().equals("angularRadiusRadians"),
                        "a double other than the angular radius: " + component.getName());
            }
        }
    }

    /** A presentation with every field away from its default, so a round trip proves each one. */
    private static BodyPresentation presentation() {
        double tilt = 0.41;
        return new BodyPresentation(SurfaceCategory.GAS_GIANT, new WorldVector(0.0, Math.cos(tilt), Math.sin(tilt)),
                2.5, 0.0026, Optional.of(new WorldVector(0.6, 0.0, -0.8)), 3, 0x6FB4FF, 179, 31, 115, 60, 120,
                0xC8B08A, 9);
    }

    @Test
    @DisplayName("wire v5/v6: a presentation round-trips, and a body without one costs exactly what it did in v4")
    void presentationRoundTrips() {
        CelestialProjection planet = new CelestialProjection(new CelestialKey("voidcraft", "sol/earth"),
                CelestialKind.PLANET, new WorldVector(0, 0, 1), 0.1, SpaceLod.NEAR_FIELD, SkyAppearance.OCEAN_BLUE,
                Optional.of(presentation()));
        CelestialProjection rock = body("rock", 1, 0, 0, 1.0e-3);
        SkyProjection sky = new SkyProjection(true, 9L, List.of(planet, rock), 0);
        SkyProjection decoded = codec.decode(codec.encode(sky));
        assertSameSky(sky, decoded);
        BodyPresentation want = planet.presentation().orElseThrow();
        BodyPresentation got = decoded.bodies().get(0).presentation().orElseThrow();
        assertEquals(want.category(), got.category());
        // Quantised to what a picture needs: the tilt and the star's direction to about 1.4 degrees, the turn to
        // about 0.006 degrees, the spin as a whole number of ticks a turn.
        assertEquals(want.spinAxis().y(), got.spinAxis().y(), 0.02);
        assertEquals(want.spinAxis().z(), got.spinAxis().z(), 0.02);
        assertEquals(want.spinAngleRadians(), got.spinAngleRadians(), 1.0e-4);
        assertEquals(want.spinRadiansPerTick(), got.spinRadiansPerTick(), want.spinRadiansPerTick() * 1.0e-3);
        assertEquals(want.sunward().orElseThrow().x(), got.sunward().orElseThrow().x(), 0.02);
        assertEquals(want.sunward().orElseThrow().z(), got.sunward().orElseThrow().z(), 0.02);
        assertEquals(want.depthRank(), got.depthRank());
        assertEquals(want.atmosphereRgb(), got.atmosphereRgb());
        assertEquals(want.atmosphereDensity(), got.atmosphereDensity());
        assertEquals(want.atmosphereThickness(), got.atmosphereThickness());
        assertEquals(want.cloudCover(), got.cloudCover());
        assertEquals(want.ringInner(), got.ringInner());
        assertEquals(want.ringOuter(), got.ringOuter());
        assertEquals(want.ringRgb(), got.ringRgb());
        assertEquals(9, got.nightLight(), "the night side rides in the surface byte's high nibble");
        assertTrue(decoded.bodies().get(1).presentation().isEmpty());
        assertEquals(SkyProjectionCodec.encodedBytes(sky), codec.encode(sky).length);
        assertEquals(SkyProjectionCodec.HEADER_BYTES + SkyProjectionCodec.bodyBytes(planet)
                + SkyProjectionCodec.bodyBytes(rock), codec.encode(sky).length);
    }

    @Test
    @DisplayName("wire v5: a star's presentation has no sunward direction, and that survives the trip")
    void starHasNoSunward() {
        BodyPresentation star = new BodyPresentation(SurfaceCategory.STELLAR, new WorldVector(0, 1, 0), 0.0, 0.001,
                Optional.empty(), 0, 0xFFB347, 153, 153, 0, 0, 0, 0);
        CelestialProjection sun = new CelestialProjection(new CelestialKey("voidcraft", "sol"), CelestialKind.STAR,
                new WorldVector(1, 0, 0), 0.05, SpaceLod.NEAR_FIELD, SkyAppearance.STAR_YELLOW, Optional.of(star));
        BodyPresentation got = codec.decode(codec.encode(new SkyProjection(true, 1L, List.of(sun), 0)))
                .bodies().get(0).presentation().orElseThrow();
        assertTrue(got.sunward().isEmpty());
        assertEquals(SurfaceCategory.STELLAR, got.category());
    }

    @Test
    @DisplayName("wire v5: an unknown surface category or a presentation direction off unit length is refused")
    void badPresentationIsRefused() {
        CelestialProjection planet = new CelestialProjection(new CelestialKey("voidcraft", "p"), CelestialKind.PLANET,
                new WorldVector(0, 0, 1), 0.1, SpaceLod.SHELL, SkyAppearance.OCEAN_BLUE, Optional.of(presentation()));
        byte[] good = codec.encode(new SkyProjection(true, 1L, List.of(planet), 0));
        int category = good.length - SkyProjectionCodec.PRESENTATION_BYTES;
        byte[] badCategory = good.clone();
        badCategory[category] = (byte) 0x7f;
        assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(badCategory));
        byte[] badPitch = good.clone();
        badPitch[category + 7] = (byte) 0x10;
        badPitch[category + 8] = (byte) 0xFF;
        assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(badPitch));
        byte[] tooFast = good.clone();
        tooFast[category + 4] = 0;
        tooFast[category + 5] = 0;
        tooFast[category + 6] = 2;
        assertThrows(MalformedSkyProjectionException.class, () -> codec.decode(tooFast));
    }

    @Test
    @DisplayName("wire v5: a sky with more presentations than the per-sky cap is refused both ways")
    void presentationCap() {
        List<CelestialProjection> bodies = new ArrayList<>();
        for (int i = 0; i <= BodyPresentation.MAX_PER_SKY; i++) {
            bodies.add(new CelestialProjection(new CelestialKey("voidcraft", "p" + i), CelestialKind.PLANET,
                    new WorldVector(0, 0, 1), 0.1, SpaceLod.SHELL, SkyAppearance.OCEAN_BLUE,
                    Optional.of(presentation())));
        }
        assertThrows(IllegalArgumentException.class, () -> codec.encode(new SkyProjection(true, 1L, bodies, 0)));
        byte[] fits = codec.encode(new SkyProjection(true, 1L, bodies.subList(0, BodyPresentation.MAX_PER_SKY), 0));
        assertEquals(BodyPresentation.MAX_PER_SKY, codec.decode(fits).bodies().size());
    }

    @Test
    @DisplayName("a presentation names no position, distance, range or coordinate, and its only doubles are a turn")
    void presentationIsNotPositional() {
        for (RecordComponent component : BodyPresentation.class.getRecordComponents()) {
            String name = component.getName().toLowerCase(java.util.Locale.ROOT);
            for (String forbidden : List.of("position", "distance", "range", "coordinate", "point")) {
                assertTrue(!name.contains(forbidden), "BodyPresentation." + component.getName());
            }
            assertTrue(component.getType() != double.class || name.startsWith("spin"),
                    "a double other than the spin: " + component.getName());
        }
    }
}
