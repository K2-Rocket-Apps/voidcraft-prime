package dev.voidcraft.adapter.fabric.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.vs.client.weapon.WeaponTracerGeometry;
import dev.voidcraft.client.weapon.WeaponTracerEffects;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.weapon.WeaponBeamDetail;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #149's headroom requirement: drive the live store to its cap and count the geometry the
 * tracers in it actually produce.
 *
 * <p>It lives here rather than beside either half because it is the only module allowed to see
 * both: {@code voidcraft-client} owns the store and {@code voidcraft-adapter-vs-client} owns the
 * geometry, and the allowed dependency runs store &rarr; geometry, so neither can import the other's
 * test. Asserting the bound in either module alone was the gap this closes — the store-side test
 * multiplied by a constant instead of building anything, and the geometry-side test looped on a
 * constant instead of asking the store. Neither would have noticed the other drifting.
 */
class WeaponBeamHeadroomTest {

    private static final ModelPoint ORIGIN = new ModelPoint(0.0, 0.0, 0.0);
    private static final ModelPoint ENDPOINT = new ModelPoint(24.0, 0.0, 0.0);
    private static final Vector3d VIEWPOINT = new Vector3d(0.0, 0.0, -12.0);
    /** Every weapon family, so the fixtures below cycle all of them (Issue #272 added the phaser). */
    private static final int KINDS = WeaponKind.values().length;

    @Test
    @DisplayName("a saturated store produces no more geometry than the per-frame quad budget")
    void aSaturatedStoreStaysInsideTheQuadBudget() {
        WeaponTracerEffects effects = new WeaponTracerEffects();
        for (int shot = 0; shot < 5_000; shot++) {
            // Alternate kinds and ships, and hit on every shot: the worst case for quad count is
            // the one where every tracer still owes an impact flash.
            effects.accept(shot % 5, ORIGIN, ENDPOINT, true, shot % KINDS, 400L);
        }

        int quads = countQuads(effects, WeaponBeamDetail.FULL, 400L);

        assertEquals(
                WeaponTracerStyle.MAX_ACTIVE_TRACERS, effects.activeCount(400L),
                "10k shots must leave exactly a full store, not more");
        assertEquals(
                WeaponTracerStyle.MAX_QUADS_PER_FRAME, quads,
                "a full store at full detail is exactly the budget the cap was derived from");
    }

    @Test
    @DisplayName("the quad budget holds no matter how many ships are firing")
    void theBudgetIsIndependentOfHowManyShipsAreFiring() {
        int previous = -1;
        for (int ships : new int[] {1, 4, 32, 256}) {
            WeaponTracerEffects effects = new WeaponTracerEffects();
            for (int shot = 0; shot < 2_000; shot++) {
                effects.accept(shot % ships, ORIGIN, ENDPOINT, true, shot % KINDS, 7L);
            }

            int quads = countQuads(effects, WeaponBeamDetail.FULL, 7L);

            assertTrue(
                    quads <= WeaponTracerStyle.MAX_QUADS_PER_FRAME,
                    ships + " ships must not push the frame past the budget");
            if (previous >= 0) {
                assertEquals(previous, quads, "the cost must not grow with the number of ships");
            }
            previous = quads;
        }
    }

    @Test
    @DisplayName("a saturated store of misses costs less than one of hits, never more")
    void missesCostLessThanHits() {
        WeaponTracerEffects hits = new WeaponTracerEffects();
        WeaponTracerEffects misses = new WeaponTracerEffects();
        for (int shot = 0; shot < 500; shot++) {
            hits.accept(shot % 3, ORIGIN, ENDPOINT, true, shot % KINDS, 9L);
            misses.accept(shot % 3, ORIGIN, ENDPOINT, false, shot % KINDS, 9L);
        }

        assertTrue(
                countQuads(misses, WeaponBeamDetail.FULL, 9L)
                        < countQuads(hits, WeaponBeamDetail.FULL, 9L),
                "dropping the impact flash on a miss must not cost more than drawing it");
    }

    @Test
    @DisplayName("the far-field fallback takes a saturated store to one quad per tracer")
    void theFarFieldFallbackIsOneQuadPerTracer() {
        WeaponTracerEffects effects = new WeaponTracerEffects();
        for (int shot = 0; shot < 500; shot++) {
            effects.accept(shot % 3, ORIGIN, ENDPOINT, true, shot % KINDS, 11L);
        }

        assertEquals(
                WeaponTracerStyle.MAX_ACTIVE_TRACERS,
                countQuads(effects, WeaponBeamDetail.CORE_ONLY, 11L),
                "distance must cost one quad a tracer, not the full-detail four");
        assertEquals(0, countQuads(effects, WeaponBeamDetail.CULLED, 11L));
    }

    /** Builds the real geometry for every tracer the store is holding and counts its quads. */
    private static int countQuads(
            WeaponTracerEffects effects, WeaponBeamDetail detail, long nowTick) {
        int quads = 0;
        for (WeaponTracerEffects.Tracer tracer : effects.tracers(nowTick)) {
            WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                    new Matrix4d().translate(tracer.shipId() * 40.0, 0.0, 0.0),
                    tracer.origin(),
                    tracer.endpoint(),
                    WeaponTracerStyle.forOrdinal(tracer.weaponKindOrdinal()),
                    VIEWPOINT);
            quads += layered.quads(detail, tracer.hit()).size();
        }
        return quads;
    }

    @Test
    @DisplayName("every weapon kind is actually exercised by the fixtures above")
    void everyKindIsExercised() {
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        WeaponTracerEffects effects = new WeaponTracerEffects();
        for (int shot = 0; shot < 500; shot++) {
            effects.accept(shot % 3, ORIGIN, ENDPOINT, true, shot % KINDS, 13L);
        }
        for (WeaponTracerEffects.Tracer tracer : effects.tracers(13L)) {
            seen.add(tracer.weaponKindOrdinal());
        }
        assertEquals(WeaponKind.values().length, seen.size(),
                "a saturated store must hold a tracer of every kind, the phaser array's included");
    }
}
