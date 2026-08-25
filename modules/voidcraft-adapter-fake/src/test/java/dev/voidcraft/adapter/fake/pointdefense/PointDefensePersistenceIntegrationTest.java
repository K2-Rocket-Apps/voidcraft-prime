package dev.voidcraft.adapter.fake.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.pointdefense.PointDefenseExtension;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.pointdefense.PointDefenseState;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #26 Task 14: proves persistence is automatic for {@code pointdefense/mount} once {@link
 * PointDefenseTypes#registerInto} has run, without special-casing the type.
 *
 * <p>See {@code dev.voidcraft.adapter.fake.launcher.LauncherPersistenceIntegrationTest} for why
 * this cannot drive the disk-backed {@code ComponentPersister}/{@code FileComponentStore} from
 * this module (no {@code voidcraft-persistence} dependency here, per ADR-0002 D1), and why {@code
 * FakeShipWorld#suspend}/{@code #reload} alone would not exercise {@link
 * ComponentExtensionCodec} at all. This test uses the same reachable substitute: the production
 * {@link ComponentRegistry#dropLiveState}/{@link ComponentRegistry#restoreShip} pair the real
 * persister calls around a write, plus the mount's own codec discovered off the catalog
 * descriptor exactly as {@code ComponentCodec.codecFor} does, restored into a freshly catalogued
 * registry so only {@code PointDefenseTypes.registerInto} explains the result.
 */
class PointDefensePersistenceIntegrationTest {

    @Test
    @DisplayName("a point-defense mount survives drop, a catalog-discovered codec round trip, and"
            + " restore into a freshly catalogued registry, across a fake-ship reload")
    void mountSurvivesDropCodecRoundTripAndRestore() {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipKey ship = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PointDefenseTypes.registerInto(types);
        ComponentRegistry registry = new ComponentRegistry(types);

        PointDefenseExtension mountExtension = new PointDefenseExtension(
                PointDefenseTypes.MOUNT,
                new PointDefenseState(42, 7, ThermalAlarmLevel.WARNING, PointDefenseMode.MANUAL));
        ComponentRecord mount = registry.register(
                ship,
                PointDefenseTypes.MOUNT,
                new ComponentPlacement(new BlockCell(-10, 8, 0), new ModelVector(1, 0, 0)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(mountExtension),
                ComponentCause.FIXTURE,
                world.tick()).orElseThrow();

        // The production drop step a real persistence write performs first.
        List<ComponentRecord> dropped = registry.dropLiveState(ship);
        assertTrue(registry.get(mount.key(), ship).fault().isPresent(),
                "the drop must actually remove the live record before a restore proves anything");

        // The production disk writer's per-record step: find the codec through the catalog
        // descriptor (never hardcoded), encode, then decode. This is the real byte round trip.
        List<ComponentRecord> roundTripped = roundTripThroughCatalogCodecs(types, dropped);

        world.suspend(ship);
        world.reload(ship);

        // A fresh catalog and registry: only PointDefenseTypes.registerInto makes this work.
        ComponentTypeCatalog restoredTypes = new ComponentTypeCatalog();
        PointDefenseTypes.registerInto(restoredTypes);
        ComponentRegistry restored = new ComponentRegistry(restoredTypes);
        restored.restoreShip(ship, roundTripped).orElseThrow();

        ComponentRecord restoredMount = restored.get(mount.key(), ship).orElseThrow();
        assertEquals(mount, restoredMount, "the point-defense mount must restore byte-for-byte");
        assertEquals(Optional.of(mountExtension), restoredMount.extension());
    }

    /**
     * Reproduces exactly what {@code dev.voidcraft.persistence.component.ComponentCodec}'s
     * per-record {@code writeRecord}/{@code readRecord} pair does: look the extension codec up off
     * the catalog descriptor for the record's own type, encode, then decode. Proves the catalog
     * registration this task is scoped to verify is what makes the round trip work, not a special
     * case written for this new type.
     */
    private static List<ComponentRecord> roundTripThroughCatalogCodecs(
            ComponentTypeCatalog types, List<ComponentRecord> originals) {
        return originals.stream().map(original -> {
            ComponentExtension extension = original.extension().orElseThrow();
            ComponentTypeDescriptor descriptor = types.find(original.typeId()).orElseThrow();
            ComponentExtensionCodec codec = descriptor.extensionCodec().orElseThrow();
            byte[] encoded = codec.encode(extension);
            ComponentExtension decoded = codec.decode(encoded, extension.schemaVersion());
            return new ComponentRecord(
                    original.key(),
                    original.ship(),
                    original.typeId(),
                    original.origin(),
                    original.placement(),
                    original.health(),
                    original.operatingState(),
                    original.revision(),
                    Optional.of(decoded),
                    original.changedAt(),
                    original.lastCause());
        }).toList();
    }
}
