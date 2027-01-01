package dev.voidcraft.persistence.hull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;

final class ShipRidersTest {

    private static final UUID COW = new UUID(1, 2);
    private static final UUID CART = new UUID(2, 4);

    private static ShipRiders.Rider rider(UUID id, int number) {
        var cow = COW.equals(id);
        return new ShipRiders.Rider(id, 17, cow ? "minecraft:cow" : "minecraft:minecart",
                new ModelPoint(12_582_918.5, 1283, 12_582_911.75), new ModelVector(2, 3, -4),
                new ModelVector(-1, 0, 0.25), cow ? Optional.of(CART) : Optional.empty(),
                cow ? List.of() : List.of(COW), Optional.of(new UUID(3, 4)), Optional.of(new UUID(5, 6)),
                new Bytes(new byte[] {1, -53, 0}), OptionalInt.of(number));
    }

    @Test
    void boardingAndLeavingChooseJustOneCopyAtAllFourCrashPoints() throws IOException {
        var chunk = ShipRiders.Side.CHUNK;
        var ship = ShipRiders.Side.SHIP;
        var aboard = Map.of(COW, 17L);
        var ground = Map.of(COW, 16L);
        var returned = Map.of(COW, 18L);
        assertEquals(Map.of(COW, chunk), ShipRiders.resolve(ground, Map.of()));
        assertEquals(Map.of(COW, ship), ShipRiders.resolve(ground, aboard));
        assertEquals(Map.of(COW, ship), ShipRiders.resolve(Map.of(), aboard));
        assertEquals(Map.of(COW, chunk), ShipRiders.resolve(returned, aboard));
        assertEquals(Map.of(COW, chunk), ShipRiders.resolve(returned, Map.of()));
        assertThrows(IOException.class, () -> ShipRiders.resolve(aboard, aboard));
    }

    @Test
    void aLiveMovePreservesRuntimeNumbersButADiskLoadOnlyKeepsPermanentData() throws IOException {
        var cow = rider(COW, 91);
        var cart = rider(CART, 95);
        var offset = new ModelVector(100, 3, -6);
        var shifted = cow.offset(offset);
        assertEquals(cow.position().plus(offset), shifted.position());
        assertEquals(91, shifted.entityId().orElseThrow());
        assertEquals(cow, shifted.offset(offset.scaled(-1)));
        var saved = ShipRiders.encode(List.of(cart, cow));
        assertEquals(saved, ShipRiders.encode(List.of(cow, cart)));
        var loaded = ShipRiders.decode(saved);
        assertEquals(List.of(cow.withoutRuntimeId(), cart.withoutRuntimeId()), loaded);
        assertEquals(saved, ShipRiders.encode(loaded));
        assertEquals(Map.of(COW, 17L, CART, 17L), ShipRiders.crossings(loaded));
        assertEquals(List.of(), ShipRiders.decode(ShipRiders.encode(List.of())));
    }

    @Test
    void aDuplicateRiderOrDamagedRecordIsRefused() throws IOException {
        var cow = rider(COW, 91);
        assertThrows(IllegalArgumentException.class, () -> ShipRiders.encode(List.of(cow, cow)));
        byte[] bytes = ShipRiders.encode(List.of(cow)).bytes();
        for (int size : new int[] {0, 3, bytes.length / 2, bytes.length - 1, bytes.length + 1}) {
            var broken = new ShipPackage.Part(1, true, Arrays.copyOf(bytes, size));
            assertThrows(IOException.class, () -> ShipRiders.decode(broken));
        }
        ByteBuffer.wrap(bytes).putInt(0, Integer.MAX_VALUE);
        assertThrows(IOException.class, () -> ShipRiders.decode(new ShipPackage.Part(1, true, bytes)));
    }
}
