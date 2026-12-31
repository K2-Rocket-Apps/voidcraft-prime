package dev.voidcraft.adapter.fabric.client.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.farhull.FarHullOwnership;
import dev.voidcraft.client.farhull.FarHullOwnership.Owner;
import dev.voidcraft.client.farhull.FarHullStore;
import dev.voidcraft.contract.farhull.FarHullWire;
import dev.voidcraft.model.farhull.FarHullEntry;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #999: the client hides the engine's partial copy of a ship only while the far pass stands in for it.
 *
 * <p>Red before the pass's state was asked: under a shader pack, or after the pass stopped on a failure, a ship the
 * engine held with fewer than 90% of her chunks was hidden from the engine and drawn by nobody, so she vanished.
 */
class FarHullClientOwnershipTest {

    private static final long SHIP = 42;
    private static final double NOW = 100;

    private static FarHullStore readyStore() {
        FarHullStore store = new FarHullStore();
        store.accept(new FarHullWire.Motion(1, List.of(new FarHullEntry.Update(SHIP, 1, 1,
                new WorldPoint(5_000, 64, 0), new ModelPoint(0, 0, 0), Rotation.IDENTITY, WorldVector.ZERO,
                WorldVector.ZERO, 300f, 0))), NOW);
        FarHullLevel level = new FarHullLevel(2, new ModelPoint(0, 0, 0), 20f, 2, 2, 2, new int[] {0x808080},
                new int[] {FarHullLevel.packA(0, 0, 0, 0), FarHullLevel.packB(2, 2, 0)});
        for (byte[] piece : FarHullWire.encodePieces(SHIP, 1, 1, 2, FarHullWire.encodeLevel(level))) {
            store.accept(FarHullWire.decodePiece(piece));
        }
        return store;
    }

    @Test
    @DisplayName("a ship half loaded is the far pass's, and hidden from the engine, only while the pass draws")
    void theEngineCopyIsHiddenOnlyWhileThePassDraws() {
        FarHullStore store = readyStore();
        FarHullOwnership owners = new FarHullOwnership();
        Set<Long> drawing = FarHullClient.decide(owners, store.hulls(), id -> true, id -> 0.5, id -> false, true, NOW);
        assertEquals(Set.of(SHIP), drawing, "the pass draws her whole; the engine's copy with holes is hidden");
        assertEquals(Owner.FAR, owners.last(SHIP));

        FarHullOwnership shaderPack = new FarHullOwnership();
        Set<Long> hidden = FarHullClient.decide(shaderPack, store.hulls(), id -> true, id -> 0.5, id -> false, false,
                NOW);
        assertEquals(Set.of(), hidden, "nothing stands in for her: the engine keeps what it has");
        assertEquals(Owner.NEAR, shaderPack.last(SHIP));

        FarHullOwnership notLoaded = new FarHullOwnership();
        assertEquals(Set.of(), FarHullClient.decide(notLoaded, store.hulls(), id -> false, id -> 0, id -> false,
                false, NOW));
        assertEquals(Owner.NONE, notLoaded.last(SHIP), "and with no engine copy either, nobody draws her");
    }

    @Test
    @DisplayName("a ship in her warp motion is drawn by the engine or by nobody, never as a far hull")
    void aShipInHerWarpMotionIsNeverTheFarPasss() {
        FarHullStore store = readyStore();
        // Held where she was after her jump, half her chunks gone: red if the far pass took her over and drew her
        // there too, beside the motion stretching her away (or hid the engine's copy the motion is drawing).
        FarHullOwnership loaded = new FarHullOwnership();
        assertEquals(Set.of(), FarHullClient.decide(loaded, store.hulls(), id -> true, id -> 0.5, id -> id == SHIP,
                true, NOW));
        assertEquals(Owner.NEAR, loaded.last(SHIP));
        // Her client ship gone at the end of the motion: nobody, until the server says where she is.
        FarHullOwnership gone = new FarHullOwnership();
        FarHullClient.decide(gone, store.hulls(), id -> false, id -> 0, id -> id == SHIP, true, NOW);
        assertEquals(Owner.NONE, gone.last(SHIP));
    }
}
