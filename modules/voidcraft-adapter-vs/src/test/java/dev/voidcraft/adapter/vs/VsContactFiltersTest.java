package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CollisionStepRing;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.world.PhysLevel;

class VsContactFiltersTest {
    private final ShipHandle a = new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL);
    private final ShipHandle b = new ShipHandle(new ShipKey(2), ShipEpoch.INITIAL);
    private final VsContactFilters book = new VsContactFilters();
    private final VsContactFilters.Pair pair = new VsContactFilters.Pair("space", 6, a, 7, b);
    private final VsContactFilters.Pair reversed = new VsContactFilters.Pair("space", 7, b, 6, a);
    private final VsContactFilters.Pair ground = new VsContactFilters.Pair("space", 6, a, 0, null);
    private int disables;
    private int enables;
    private boolean allowed;
    private final PhysLevel level = (PhysLevel) Proxy.newProxyInstance(PhysLevel.class.getClassLoader(),
            new Class<?>[]{PhysLevel.class}, (target, method, args) -> switch (method.getName()) {
                case "getDimension" -> "space";
                case "disableCollisionBetween" -> { disables++; yield allowed; }
                case "enableCollisionBetween" -> { enables++; yield allowed; }
                default -> throw new AssertionError(method.getName());
            });

    @Test
    void cannotRestoreSomeoneElsesFilterOrAcquireAfterOverlap() {
        for (double gap : new double[]{0, -1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertFalse(book.acquire(level, pair, gap));
        }
        assertEquals(0, disables);
        assertFalse(book.acquire(level, pair, .2));
        assertEquals(1, disables);
        assertFalse(book.owns(pair));
        assertFalse(book.release(level, reversed, .1, true));
        assertEquals(0, enables);
    }

    @Test
    void ownsAcrossReorderingButNotReincarnationOrDimension() {
        allowed = true;
        assertTrue(book.acquire(level, pair, .1));
        assertTrue(book.owns(reversed));
        assertFalse(book.acquire(level, reversed, .1));
        var stale = new VsContactFilters.Pair("space", 6, new ShipHandle(a.ship(), new ShipEpoch(2)), 7, b);
        var other = new VsContactFilters.Pair("earth", 6, a, 7, b);
        for (var wrong : java.util.List.of(stale, other)) {
            assertFalse(book.owns(wrong));
            assertFalse(book.acquire(level, wrong, .1));
            assertFalse(book.release(level, wrong, .1, true));
        }
        assertEquals(1, disables);
        assertEquals(0, enables);
    }

    @Test
    void failedReleaseAndPendingEditsRetainAuthorityUntilConfirmed() {
        allowed = true;
        assertTrue(book.acquire(level, pair, .1));
        assertTrue(book.acquire(level, ground, .1));
        assertFalse(book.release(level, pair, .1, false));
        assertFalse(book.release(level, pair, 0, true));
        assertFalse(book.release(level, pair, Double.NaN, true));
        assertEquals(0, enables);
        allowed = false;
        assertFalse(book.release(level, reversed, .2, true));
        assertTrue(book.owns(pair));
        allowed = true;
        assertTrue(book.release(level, reversed, .2, true));
        assertFalse(book.owns(pair));
        assertTrue(book.owns(ground));
        assertFalse(book.release(level, pair, .2, true));
        assertEquals(2, enables);
    }

    @Test
    void ringClaimsFollowConfirmedBindingsAcrossAcquisitionAndRelease() {
        var live = Map.of(6L, a, 7L, b);
        assertFalse(book.acquire(level, pair, .3));
        assertTrue(book.claims("space", live).orElseThrow().isEmpty());
        allowed = true;
        assertTrue(book.acquire(level, reversed, .3));
        assertTrue(book.acquire(level, ground, .4));
        var before = book.claims("space", live).orElseThrow();
        assertTrue(before.get(a).terrain());
        assertEquals(Set.of(b), before.get(a).peers());
        assertFalse(before.get(b).terrain());
        assertEquals(Set.of(a), before.get(b).peers());
        assertTrue(book.claims("elsewhere", live).orElseThrow().isEmpty());

        // Neither a missing endpoint nor an engine ID rebound to a
        // new incarnation should turn suppressed contact into native work.
        assertTrue(book.claims("space", Map.of(6L, a)).isEmpty());
        assertTrue(book.claims("space", Map.of(6L, b, 7L, a)).isEmpty());
        var replacement = new ShipHandle(b.ship(), new ShipEpoch(2));
        assertTrue(book.claims("space", Map.of(6L, a, 7L, replacement)).isEmpty());
        assertTrue(book.claims("space", Map.of(6L, a, 7L, b, 0L, replacement)).isEmpty());
        allowed = false;
        assertFalse(book.release(level, pair, .2, true));
        assertEquals(before, book.claims("space", live).orElseThrow());
        allowed = true;
        assertTrue(book.release(level, pair, .2, true));
        var after = book.claims("space", live).orElseThrow();
        assertEquals(Set.of(a), after.keySet());
        assertTrue(after.get(a).terrain());
        assertTrue(after.get(a).peers().isEmpty());
        assertEquals(Set.of(b), before.get(a).peers());
    }

    @Test
    void rejectConflictingBindingsBeforeMutingAnAdditionalNativePair() {
        var c = new ShipHandle(new ShipKey(3), ShipEpoch.INITIAL);
        var next = new ShipHandle(a.ship(), new ShipEpoch(2));
        allowed = true;
        assertTrue(book.acquire(level, pair, .1));
        assertTrue(book.acquire(level, ground, .1));
        for (var conflict : java.util.List.of(
                new VsContactFilters.Pair("space", 6, next, 8, c),
                new VsContactFilters.Pair("space", 8, c, 9, a),
                new VsContactFilters.Pair("space", 7, b, 8, next),
                new VsContactFilters.Pair("space", 0, c, 7, b),
                new VsContactFilters.Pair("space", 8, c, 7, null),
                new VsContactFilters.Pair("space", 7, b, 9, null))) {
            assertFalse(book.acquire(level, conflict, .2), conflict::toString);
        }
        assertEquals(2, disables);
        assertTrue(book.claims("space", Map.of(6L, a, 7L, b, 8L, next)).isEmpty());
        assertTrue(book.acquire(level, new VsContactFilters.Pair("space", 7, b, 0, null), .1));
        assertTrue(book.release(level, ground, .1, true));
        assertTrue(book.release(level, pair, .1, true));
        assertTrue(book.acquire(level, new VsContactFilters.Pair("space", 6, next, 8, c), .1));
    }

    @Test
    void cannotMuteMoreBodiesThanCanBePublished() {
        allowed = true;
        for (int i = 1; i <= CollisionStepRing.MAX_BODIES + 1; i++) {
            var ship = new ShipHandle(new ShipKey(i), ShipEpoch.INITIAL);
            var contact = new VsContactFilters.Pair("space", i, ship, 0, null);
            assertEquals(i <= CollisionStepRing.MAX_BODIES, book.acquire(level, contact, .2));
        }
        assertEquals(CollisionStepRing.MAX_BODIES, disables);
    }
}
