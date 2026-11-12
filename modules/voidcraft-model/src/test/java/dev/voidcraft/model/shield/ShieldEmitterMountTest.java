package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.space.BlockCell;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0048 Amendment 1: a placed emitter helps the face of the hull it is on, read from the blocks around it, and
 * nothing about which way it is turned.
 */
class ShieldEmitterMountTest {

    /** A one-block-thick 16 x 16 deck at y = 8, the thinnest hull an emitter can sit on. */
    private static Set<BlockCell> deck() {
        Set<BlockCell> cells = new HashSet<>();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                cells.add(new BlockCell(x, 8, z));
            }
        }
        return cells;
    }

    private static Optional<ShieldRegion> face(Set<BlockCell> hull, BlockCell emitter) {
        return ShieldEmitterMount.outwardFace(emitter, hull::contains);
    }

    @Test
    @DisplayName("anywhere on top of a deck is Dorsal, its middle, its edges and its corners")
    void onTopIsDorsalAllTheWayToTheEdge() {
        Set<BlockCell> deck = deck();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                assertEquals(Optional.of(ShieldRegion.DORSAL), face(deck, new BlockCell(x, 9, z)), x + "," + z);
            }
        }
    }

    @Test
    @DisplayName("under the deck is Ventral, beside its edges the side it is on (+X Port, +Z Forward)")
    void underneathAndBeside() {
        Set<BlockCell> deck = deck();
        assertEquals(Optional.of(ShieldRegion.VENTRAL), face(deck, new BlockCell(3, 7, 12)));
        assertEquals(Optional.of(ShieldRegion.PORT), face(deck, new BlockCell(16, 8, 8)));
        assertEquals(Optional.of(ShieldRegion.STARBOARD), face(deck, new BlockCell(-1, 8, 8)));
        assertEquals(Optional.of(ShieldRegion.FORWARD), face(deck, new BlockCell(8, 8, 16)));
        assertEquals(Optional.of(ShieldRegion.AFT), face(deck, new BlockCell(8, 8, -1)));
    }

    @Test
    @DisplayName("an emitter on a thick roof with its own core on top of it is still Dorsal")
    void aCoreOnTopDoesNotTurnItIntoASide() {
        // Four decks of hull beneath: the core directly above pulls as hard as the roof directly below, and the
        // rest of the ship beneath it decides.
        Set<BlockCell> hull = new HashSet<>();
        for (int y = 5; y <= 8; y++) {
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    hull.add(new BlockCell(x, y, z));
                }
            }
        }
        for (int x = 1; x < 16; x += 2) {
            BlockCell emitter = new BlockCell(x, 9, 8);
            hull.add(emitter.offset(0, 1, 0));
            assertEquals(Optional.of(ShieldRegion.DORSAL), face(hull, emitter), "x=" + x);
        }
    }

    @Test
    @DisplayName("nothing around it says nothing, and the caller keeps the position rule")
    void aloneIsUnknown() {
        assertEquals(Optional.empty(), face(Set.of(), new BlockCell(0, 0, 0)));
        // Surrounded on every side alike: the pulls cancel.
        Set<BlockCell> shell = new HashSet<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if ((dx | dy | dz) != 0) {
                        shell.add(new BlockCell(dx, dy, dz));
                    }
                }
            }
        }
        assertEquals(Optional.empty(), face(shell, new BlockCell(0, 0, 0)));
    }
}
