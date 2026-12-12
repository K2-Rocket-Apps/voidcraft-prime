package dev.voidcraft.persistence.damage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.MechanicalCellDamage;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.collision.Joules;
import dev.voidcraft.model.collision.MechanicalWork;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.PenetrationMath;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

class MechanicalIntegrityPersistenceTest {
    private static final ShipKey SHIP = new ShipKey(648);
    private static final BlockCell CELL = new BlockCell(2, 3, 7);
    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");

    @Test
    void legacyWeaponWearMigratesAndCollisionWearRoundTripsThroughTheSameBytes() throws IOException {
        var codec = new DamageCodec();
        var legacy = codec.decode(legacyWeaponWear());
        var state = new DamageState(DamageRuntimeConfig.defaults());
        state.install(legacy);
        assertEquals(9, state.remainingIntegrity(SHIP, CELL, PLATE, 12));
        assertEquals(12, state.remainingIntegrity(SHIP, CELL, new BlockTypeId("voidcraft", "hull_plating"), 12));
        assertEquals(24, state.remainingIntegrity(SHIP, CELL, PLATE, 24));
        assertTrue(state.dirtyShips().isEmpty(), "an upgrade or a hypothetical sample does not rewrite saved wear");
        var weapons = ProductionMaterialCatalog.create();
        var mechanical = new MechanicalMaterialCatalog(new ComponentDiscoveryCatalog());
        var planner = new MechanicalCellDamage(mechanical, weapons, state);
        var load = new MechanicalWork.Load(MechanicalWork.Mode.COMPRESSION, MechanicalWork.Loading.DYNAMIC,
                800_000, 1);
        var change = planner.plan(SHIP, CELL, new Sample(PLATE, true, 5, 12), false, load, new Joules(1_000_000))
                .integrityChange().orElseThrow();
        assertEquals(9, change.before());
        assertEquals(6, change.after());
        state.applyIntegrity(SHIP, List.of(change));

        var snapshot = state.snapshotDirty().get(0);
        byte[] bytes = codec.encode(snapshot);
        var decoded = codec.decode(bytes);
        assertEquals(snapshot, decoded);
        assertArrayEquals(bytes, codec.encode(decoded));
        var restarted = new DamageState(DamageRuntimeConfig.defaults());
        restarted.install(decoded);
        int restored = restarted.remainingIntegrity(SHIP, CELL, PLATE, 12);
        assertEquals(6, restored);
        assertTrue(PenetrationMath.strike(42, weapons.profileOf(PLATE), restored).destroyed());
        restarted.replaced(SHIP, CELL);
        assertEquals(12, restarted.remainingIntegrity(SHIP, CELL, PLATE, 12));
        assertTrue(restarted.snapshotDirty().get(0).integrity().isEmpty());
    }

    private static byte[] legacyWeaponWear() throws IOException {
        var body = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(body)) {
            out.writeLong(SHIP.value());
            out.writeLong(1); // generation
            out.writeLong(1); // next queue id
            out.writeLong(1); // next attempt sequence
            out.writeLong(0); // last accepted sequence
            out.writeLong(0); // last committed queue id
            out.writeInt(1); // one partial block
            out.writeInt(CELL.x());
            out.writeInt(CELL.y());
            out.writeInt(CELL.z());
            out.writeUTF(PLATE.namespace());
            out.writeUTF(PLATE.path());
            out.writeInt(12);
            out.writeInt(9);
            out.writeInt(0); // empty queue
        }
        return DamageCodec.frame(1, body.toByteArray());
    }
}
