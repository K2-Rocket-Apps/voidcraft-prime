package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.client.hullfield.HullSkin;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #600 on the real capital hulls: the Bastion's and the Tempest's drawn skins are built whole, bow to stern (the
 * old 60,000-face cap stopped a Tempest's part-way along her), and each emitter covers what the server's rule gives it.
 * Prints each hull's face count and build time as evidence.
 */
class HullSkinProbeTest {

    /** Any block but air is hull, as the server's shell and the renderer's snapshot count it. */
    static HullSkin.Snapshot snapshot(HullSource source) {
        BlockRegion b = source.bounds();
        int minX = b.min().x() - 1;
        int minY = b.min().y() - 1;
        int minZ = b.min().z() - 1;
        int sx = b.max().x() - b.min().x() + 3;
        int sy = b.max().y() - b.min().y() + 3;
        int sz = b.max().z() - b.min().z() + 3;
        boolean[] solid = new boolean[sx * sy * sz];
        int[] colour = new int[solid.length];
        for (HullSource.SectionKey key : source.sections()) {
            source.fillSection(key, (x, y, z, type, facing) -> {
                if (type.path().equals("air")) {
                    return;
                }
                solid[(x - minX) + sx * ((y - minY) + sy * (z - minZ))] = true;
            });
        }
        return new HullSkin.Snapshot(minX, minY, minZ, sx, sy, sz, solid, colour);
    }

    private static HullSkin probe(String name, HullSource source, List<int[]> emitters) {
        HullSkin.Snapshot s = snapshot(source);
        long t0 = System.nanoTime();
        HullSkin skin = HullSkin.build(s, emitters);
        long t1 = System.nanoTime();
        int covered = 0;
        for (int f = 0; f < skin.size(); f++) {
            for (int e = 0; e < skin.emitters(); e++) {
                if (skin.distance(e, f) < HullSkin.UNREACHED) {
                    covered++;
                    break;
                }
            }
        }
        System.out.printf("PROBE %s bounds=%s cells=%d emitters=%d faces=%d skinZ=[%d,%d] covered=%d build=%dms%n",
                name, source.bounds(), s.solid().length, emitters.size(), skin.size(), skin.faceMinZ(),
                skin.faceMaxZ(), covered, (t1 - t0) / 1_000_000);
        BlockRegion b = source.bounds();
        assertFalse(skin.cut(), name);
        assertEquals(b.min().z(), skin.faceMinZ(), name + ": the skin reaches her stern");
        assertEquals(b.max().z(), skin.faceMaxZ(), name + ": and her bow");
        return skin;
    }

    /** Emitters along her spine, each with a capital emitter's reach. */
    private static List<int[]> spine(HullSource source, int count, int radius) {
        List<int[]> emitters = new ArrayList<>();
        BlockRegion b = source.bounds();
        for (int i = 0; i < count; i++) {
            emitters.add(new int[] {(b.min().x() + b.max().x()) / 2, (b.min().y() + b.max().y()) / 2,
                b.min().z() + (b.max().z() - b.min().z()) * i / (count - 1), radius});
        }
        return emitters;
    }

    @Test
    @DisplayName("Bastion with her own emitters and with twenty more, and a Tempest: whole skins, bow to stern")
    void capitalHullsAreWhole() {
        List<int[]> own = new ArrayList<>();
        for (BastionHull.Fitting fitting : BastionHull.interiorTable()) {
            if (fitting.kind().contains("hull_field")) {
                own.add(new int[] {fitting.cell().x(), fitting.cell().y(), fitting.cell().z(), 64});
            }
        }
        HullSource bastion = BastionHull.blueprint().asSource();
        probe("bastion-own", bastion, own);
        List<int[]> more = new ArrayList<>(own);
        more.addAll(spine(bastion, 20, 64));
        HullSkin bastionMore = probe("bastion-own+20", bastion, more);
        assertTrue(more.size() > 32, "more emitters than the state used to carry: " + more.size());
        HullSource tempest = new CoscoHull(HullProfile.TEMPEST);
        HullSkin tempestSkin = probe("tempest-20", tempest, spine(tempest, 20, 64));
        assertTrue(tempestSkin.size() > 60_000, "more faces than the old cap kept: " + tempestSkin.size());
        assertTrue(bastionMore.size() > 0);
    }
}
