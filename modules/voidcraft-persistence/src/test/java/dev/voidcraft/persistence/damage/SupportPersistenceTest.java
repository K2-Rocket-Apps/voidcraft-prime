package dev.voidcraft.persistence.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageStateSnapshot;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SupportCut;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SupportPersistenceTest {
    @Test
    void pendingAndResolvedCutsSurviveCodecAndIncrementalCapture() {
        var cell = new BlockCell(-3, 4, 5);
        var ship = new ShipKey(10);
        var codec = new DamageCodec();
        for (var verdict : List.of(PartitionVerdict.INCONCLUSIVE, PartitionVerdict.DISCONNECTED)) {
            var cut = new SupportCut(1, 2, 300, List.of(cell), verdict, verdict == PartitionVerdict.DISCONNECTED
                    ? List.of(new SupportCut.Region(BlockRegion.of(cell.offset(1, 0, 0)), 1)) : List.of());
            var snapshot = new DamageStateSnapshot(1, ship, 1, 1, 1, 0, 0, List.of(), List.of(), Optional.of(cut));
            var bytes = codec.encode(snapshot);
            assertEquals(8, ByteBuffer.wrap(bytes).getInt(Long.BYTES));
            var state = new DamageState(DamageRuntimeConfig.defaults());
            state.install(codec.decode(bytes));
            assertEquals(cut, state.support(ship).orElseThrow());
            state.nextAttemptSequence(ship);
            var capture = state.persistenceTarget(ship).orElseThrow().snapshot(List.of(), List.of());
            assertEquals(cut, codec.decode(codec.encode(capture)).support().orElseThrow());
            bytes[bytes.length - 1] ^= 1;
            assertThrows(CorruptDamageDataException.class, () -> codec.decode(bytes));
        }
    }
}
