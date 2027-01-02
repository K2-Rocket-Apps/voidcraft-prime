package dev.voidcraft.client.hullfield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.hullfield.HullFieldEventProjection;
import dev.voidcraft.contract.hullfield.HullFieldStateProjection;
import dev.voidcraft.model.hullfield.HullFieldBand;
import dev.voidcraft.model.hullfield.SectionState;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #600: what is drawn polarized is what the server counts covered and reached, every frame of the spread. */
class HullSkinLookTest {

    /** A flat plate one block thick, 120 blocks long along z: a hull's side. */
    private static HullSkin plate() {
        int sx = 3;
        int sy = 3;
        int sz = 120;
        boolean[] solid = new boolean[sx * sy * sz];
        for (int z = 0; z < sz; z++) {
            solid[1 + sx * (1 + sy * z)] = true;
        }
        return HullSkin.build(new HullSkin.Snapshot(0, 0, 0, sx, sy, sz, solid, new int[solid.length]), List.of());
    }

    private static HullSkinLook.Polarization frame(double now, HullSkin.Emitter[] emitters, double[] fronts,
            double fade) {
        double[] base = new double[6];
        boolean[] flicker = new boolean[6];
        for (int d = 0; d < 6; d++) {
            base[d] = HullSkinLook.base(
                    new HullFieldStateProjection.Section(SectionState.ACTIVE, HullFieldBand.STRONG));
        }
        return new HullSkinLook.Polarization(now, emitters, fronts, base, flicker, fade);
    }

    /** The server's HullFieldSystem#reached, restated. */
    private static boolean serverReached(HullSkin.Emitter emitter, int x, int y, int z, long ticksSinceActivation) {
        double d = HullSkin.distance(emitter, x, y, z);
        return d != HullSkin.UNREACHED && ticksSinceActivation * 0.6 + 0.5 >= d;
    }

    @Test
    @DisplayName("the front advances at the server's spread speed, with its half-block tolerance")
    void front() {
        assertEquals(0.5, HullSkinLook.front(100, 100, true, 0), 1e-9);
        assertEquals(6.5, HullSkinLook.front(110, 100, true, 10), 1e-9);
        assertTrue(HullSkinLook.front(110, 100, false, 10) < 0, "an offline emitter lights nothing");
        assertTrue(HullSkinLook.front(110, 100, true, HullFieldStateProjection.MAX_AGE) < 0,
                "an emitter that never started lights nothing");
    }

    @Test
    @DisplayName("every face is lit exactly when the server counts it reached, at every tick of the spread")
    void litExactlyWhenTheServerSaysSo() {
        HullSkin skin = plate();
        HullSkin.Emitter[] emitters = {new HullSkin.Emitter(1, 1, 10, 32), new HullSkin.Emitter(1, 1, 80, 32)};
        for (int t = 0; t <= 120; t += 3) {
            double[] fronts = {HullSkinLook.front(t, 0, true, t), HullSkinLook.front(t, 0, true, t)};
            HullSkinLook.Polarization frame = frame(t, emitters, fronts, 1.0);
            for (int face = 0; face < skin.size(); face++) {
                boolean drawn = HullSkinLook.polarization(skin, face, frame) >= 0;
                boolean server = false;
                for (HullSkin.Emitter emitter : emitters) {
                    server |= serverReached(emitter, skin.x(face), skin.y(face), skin.z(face), t);
                }
                assertEquals(server, drawn, "tick " + t + ", face at z=" + skin.z(face));
            }
        }
    }

    @Test
    @DisplayName("beyond every emitter's reach nothing is drawn, however long she is polarized")
    void noFreeCoverage() {
        HullSkin skin = plate();
        HullSkin.Emitter[] emitters = {new HullSkin.Emitter(1, 1, 0, 16)};
        HullSkinLook.Polarization frame = frame(10_000, emitters, new double[] {HullSkinLook.front(10_000, 0, true,
                10_000)}, 1.0);
        int lit = 0;
        for (int face = 0; face < skin.size(); face++) {
            boolean drawn = HullSkinLook.polarization(skin, face, frame) >= 0;
            assertEquals(skin.z(face) <= 16, drawn, "face at z=" + skin.z(face));
            lit += drawn ? 1 : 0;
        }
        assertTrue(lit > 0);
    }

    @Test
    @DisplayName("a bright band runs just behind the front; behind it the skin idles at its band's glow")
    void frontBand() {
        HullSkin skin = plate();
        HullSkin.Emitter[] emitters = {new HullSkin.Emitter(1, 1, 0, 255)};
        double t = 50;
        double front = HullSkinLook.front(t, 0, true, (int) t);
        HullSkinLook.Polarization frame = frame(t, emitters, new double[] {front}, 1.0);
        double atFront = -1;
        double behind = -1;
        for (int face = 0; face < skin.size(); face++) {
            double alpha = HullSkinLook.polarization(skin, face, frame);
            if (skin.z(face) == (int) Math.floor(front) && skin.direction(face) == 0) {
                atFront = alpha;
            }
            if (skin.z(face) == 5 && skin.direction(face) == 0) {
                behind = alpha;
            }
        }
        assertTrue(atFront > behind + 0.3, "the front is bright: " + atFront + " vs " + behind);
        assertTrue(behind > 0.0 && behind <= 0.34, "the idle skin glows at its band: " + behind);
    }

    @Test
    @DisplayName("switched off, the skin fades to nothing over the collapse")
    void collapse() {
        assertEquals(1.0, HullSkinLook.collapse(-5), 1e-9);
        assertEquals(1.0, HullSkinLook.collapse(0), 1e-9);
        assertEquals(0.5, HullSkinLook.collapse(HullSkinLook.COLLAPSE_TICKS / 2.0), 1e-9);
        assertEquals(0.0, HullSkinLook.collapse(HullSkinLook.COLLAPSE_TICKS), 1e-9);
        HullSkin skin = plate();
        HullSkin.Emitter[] emitters = {new HullSkin.Emitter(1, 1, 0, 255)};
        double[] fronts = {HullSkinLook.front(500, 0, true, 500)};
        double full = HullSkinLook.polarization(skin, 0, frame(500, emitters, fronts, 1.0));
        double half = HullSkinLook.polarization(skin, 0, frame(500, emitters, fronts, 0.5));
        assertEquals(full * 0.5, half, 1e-9);
    }

    @Test
    @DisplayName("an impact's ring travels outward across the plating and fades")
    void impactRing() {
        HullSkin skin = plate();
        double[] point = {1.5, 1.5, 60.5};
        double size = HullArmourLook.bite(178, HullFieldBand.STRONG);
        HullSkinLook.Ripple early = HullSkinLook.ripple(HullFieldEventProjection.Kind.POLARIZED_IMPACT, point, 2, 2,
                size).orElseThrow();
        HullSkinLook.Ripple late = HullSkinLook.ripple(HullFieldEventProjection.Kind.POLARIZED_IMPACT, point, 20, 20,
                size).orElseThrow();
        assertTrue(late.reach() > early.reach());
        assertEquals(20.0, late.age());
        assertEquals(size, late.size());
        assertTrue(HullSkinLook.ripple(HullFieldEventProjection.Kind.POLARIZED_IMPACT, point, 20, 20, 1.0)
                .orElseThrow().reach() > late.reach(), "a bigger hit's shock runs further");
        double nearEarly = 0;
        double farLate = 0;
        double nearLate = 0;
        for (int face = 0; face < skin.size(); face++) {
            int dz = Math.abs(skin.z(face) - 60);
            if (dz == 1) {
                nearEarly = Math.max(nearEarly, HullSkinLook.ripple(early, skin, face));
                nearLate = Math.max(nearLate, HullSkinLook.ripple(late, skin, face));
            }
            if (dz == 10) {
                farLate = Math.max(farLate, HullSkinLook.ripple(late, skin, face));
            }
        }
        assertTrue(nearEarly > 0, "near the hit at first");
        assertTrue(farLate > 0, "further out later");
        assertEquals(0.0, nearLate, "and gone from where it started");
        assertFalse(HullSkinLook.ripple(HullFieldEventProjection.Kind.POLARIZED_IMPACT, point,
                HullFieldClientStore.EFFECT_TICKS + 1, 0, size).isPresent());
    }
}
