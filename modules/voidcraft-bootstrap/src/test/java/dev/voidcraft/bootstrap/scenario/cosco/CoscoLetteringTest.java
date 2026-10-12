package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Her name and registry read correctly from outside: each line is decoded back out of the emitted hull
 * by looking at it the way a viewer does — a ray from open space onto every font pixel, a pixel inked
 * when the first block the ray meets is lettering — and matched glyph by glyph against the font. Each
 * face's viewer frame is right-handed about its outward normal, so what decodes is not mirror-written.
 */
class CoscoLetteringTest {

    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789- ";

    @Test
    void theFontHasEveryGlyphItClaimsAndNoTwoAlike() {
        for (int i = 0; i < ALPHABET.length(); i++) {
            char c = ALPHABET.charAt(i);
            assertTrue(HullLettering.supports(c), "the font has '" + c + "'");
            for (int j = i + 1; j < ALPHABET.length(); j++) {
                assertFalse(bitmap(ALPHABET.charAt(j)).equals(bitmap(c)),
                        "'" + c + "' and '" + ALPHABET.charAt(j) + "' look the same");
            }
        }
        assertEquals(6 * HullLettering.ADVANCE - 1, HullLettering.width("ABCDEF", 1), "one blank column between");
    }

    @Test
    void everyFaceIsSeenFromOutsideTheRightWayRound() {
        for (HullLettering.Face face : HullLettering.Face.values()) {
            int[] r = face.rightStep();
            int[] u = face.upStep();
            int[] cross = {r[1] * u[2] - r[2] * u[1], r[2] * u[0] - r[0] * u[2], r[0] * u[1] - r[1] * u[0]};
            assertEquals(face.nx(), cross[0], face + ": right × up points out of the hull");
            assertEquals(face.ny(), cross[1], face + ": right × up points out of the hull");
            assertEquals(face.nz(), cross[2], face + ": right × up points out of the hull");
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void herNameAndRegistryReadBackFromTheHullOnEveryFaceTheyArePaintedOn(HullProfile profile) {
        CoscoRaster raster = CoscoRaster.of(profile);
        List<HullLettering.Decal> decals = raster.hull.layout().decals();
        Set<HullLettering.Face> faces = EnumSet.noneOf(HullLettering.Face.class);
        for (HullLettering.Decal decal : decals) {
            assertEquals(decal.text(), read(raster, decal), "the " + decal.face() + " lettering on the "
                    + decal.part() + " reads back as painted");
            faces.add(decal.face());
        }
        assertEquals(EnumSet.allOf(HullLettering.Face.class), faces, "lettered on top, belly, both flanks and stern");
        assertTrue(decals.stream().filter(d -> d.text().equals(profile.lettering())).count() >= 5,
                profile.lettering() + " appears on every face");
        // A hull whose nacelles hide her stern beside the airlock carries her registry on the other four faces.
        long registryFaces = HullExpectations.of(profile).registryOnStern() ? 5 : 4;
        assertTrue(decals.stream().filter(d -> d.text().equals(profile.registry())).count() >= registryFaces,
                profile.registry() + " appears on " + registryFaces + " faces");
    }

    /** Reads a decal's rectangle off the hull, one character cell at a time. */
    private static String read(CoscoRaster raster, HullLettering.Decal decal) {
        StringBuilder text = new StringBuilder();
        int characters = (decal.width() / decal.scale() + 1) / HullLettering.ADVANCE;
        for (int i = 0; i < characters; i++) {
            List<Boolean> seen = new ArrayList<>();
            for (int row = 0; row < HullLettering.GLYPH_HEIGHT; row++) {
                for (int column = 0; column < HullLettering.GLYPH_WIDTH; column++) {
                    int u = ((i * HullLettering.ADVANCE) + column) * decal.scale() + decal.scale() / 2;
                    int v = row * decal.scale() + decal.scale() / 2;
                    seen.add(inked(raster, decal.face(), decal.left() + u, decal.top() - v));
                }
            }
            char match = '?';
            for (int k = 0; k < ALPHABET.length(); k++) {
                if (bitmap(ALPHABET.charAt(k)).equals(seen)) {
                    match = ALPHABET.charAt(k);
                }
            }
            text.append(match);
        }
        return text.toString();
    }

    /** Whether a viewer outside the face sees lettering at a point of the face's plane. */
    private static boolean inked(CoscoRaster raster, HullLettering.Face face, int right, int up) {
        int[] r = face.rightStep();
        int[] u = face.upStep();
        int[] n = {face.nx(), face.ny(), face.nz()};
        int far = Math.max(Math.max(Math.abs(raster.minX), Math.abs(raster.maxX())),
                Math.max(raster.maxY(), Math.max(Math.abs(raster.minZ), Math.abs(raster.maxZ())))) + 2;
        for (int depth = far; depth >= -far; depth--) {
            int x = r[0] * right + u[0] * up + n[0] * depth;
            int y = r[1] * right + u[1] * up + n[1] * depth;
            int z = r[2] * right + u[2] * up + n[2] * depth;
            CoscoBlocks.Block block = raster.at(x, y, z);
            if (block != null) {
                return block.id().equals(CoscoBlocks.Block.MARKING.id());
            }
        }
        return false;
    }

    private static List<Boolean> bitmap(char c) {
        List<Boolean> pixels = new ArrayList<>();
        for (int row = 0; row < HullLettering.GLYPH_HEIGHT; row++) {
            for (int column = 0; column < HullLettering.GLYPH_WIDTH; column++) {
                pixels.add(HullLettering.pixel(c, column, row));
            }
        }
        return pixels;
    }
}
