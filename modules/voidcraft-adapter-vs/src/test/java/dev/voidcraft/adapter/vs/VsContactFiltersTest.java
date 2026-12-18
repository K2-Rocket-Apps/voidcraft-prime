package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.lang.reflect.Proxy;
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
}
