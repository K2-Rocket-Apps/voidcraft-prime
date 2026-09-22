package dev.voidcraft.adapter.fake.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.ComponentExtensionCodec;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #26 Task 14: proves persistence is automatic for {@code launcher/mount} and {@code
 * launcher/magazine} once {@link LauncherTypes#registerInto} has run, without special-casing
 * either type.
 *
 * <p>{@code voidcraft-adapter-fake} declares no dependency on {@code voidcraft-persistence}
 * (root {@code build.gradle}'s {@code project(":voidcraft-adapter-fake")} block only pulls in
 * {@code voidcraft-model}, {@code voidcraft-contract}, and {@code voidcraft-domain} per ADR-0002
 * D1), so this test cannot drive the disk-backed {@code ComponentPersister} /
 * {@code FileComponentStore} / {@code ComponentCodec} the way
 * {@code dev.voidcraft.bootstrap.component.ComponentFakeShipIntegrationTest} does for a generic
 * probe type from the composition root, where every module is on the classpath. Nor does {@code
 * FakeShipWorld#suspend}/{@code #reload} substitute for that: those two methods only drive the
 * fake ship's own lifecycle/epoch state machine (see {@code FakeAdapterLifecycleTest}) and never
 * touch {@link ComponentRegistry} contents, so pairing them alone would prove nothing about
 * extension persistence.
 *
 * <p>Instead this reproduces, from the pieces this module can actually reach, exactly what the
 * disk-backed pipeline does per record: {@link ComponentRegistry#dropLiveState} is the same
 * production method {@code ComponentPersister} calls around a real write (see its Javadoc: "used
 * around a persistence round-trip"); the per-type {@link ComponentExtensionCodec} is looked up
 * off the catalog descriptor exactly the way {@code ComponentCodec.codecFor} does in {@code
 * voidcraft-persistence} — never referenced by a hardcoded {@code instanceof} — so the encode then
 * decode below is the real byte round trip, not a stand-in; and {@link
 * ComponentRegistry#restoreShip} is the same production method {@code ComponentPersister.loadAll}
 * calls after decoding. A fresh {@link ComponentTypeCatalog}, registered independently of the
 * original, receives the restore, so nothing about the original catalog or registry instance can
 * leak into the result: the only thing making restoration succeed is that {@code
 * LauncherTypes.registerInto} ran on it.
 */
class LauncherPersistenceIntegrationTest {

    @Test
    @DisplayName("a launcher mount and its magazine survive drop, a catalog-discovered codec round"
            + " trip, and restore into a freshly catalogued registry, across a fake-ship reload")
    void launcherAndMagazineSurviveDropCodecRoundTripAndRestore() {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipKey ship = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        LauncherTypes.registerInto(types);
        ComponentRegistry registry = new ComponentRegistry(types);

        LauncherExtension launcherExtension = new LauncherExtension(
                LauncherTypes.LAUNCHER_MOUNT, MunitionKind.MISSILE,
                new LauncherState(42, 7, ThermalAlarmLevel.WARNING));
        ComponentRecord launcher = registry.register(
                ship,
                LauncherTypes.LAUNCHER_MOUNT,
                new ComponentPlacement(new BlockCell(-10, 8, 0), new ModelVector(1, 0, 0)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(launcherExtension),
                ComponentCause.FIXTURE,
                world.tick()).orElseThrow();

        MagazineExtension magazineExtension = new MagazineExtension(
                LauncherTypes.MAGAZINE, Optional.of(launcher.key()), MunitionKind.MISSILE,
                new MagazineState(6, 3, MunitionKind.MISSILE));
        ComponentRecord magazine = registry.register(
                ship,
                LauncherTypes.MAGAZINE,
                new ComponentPlacement(new BlockCell(-10, 7, 0), new ModelVector(1, 0, 0)),
                new ComponentHealth(50, 50),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(magazineExtension),
                ComponentCause.FIXTURE,
                world.tick()).orElseThrow();

        // The production drop step a real persistence write performs first.
        List<ComponentRecord> dropped = registry.dropLiveState(ship);
        assertTrue(registry.get(launcher.key(), ship).fault().isPresent(),
                "the drop must actually remove the live record before a restore proves anything");
        assertTrue(registry.get(magazine.key(), ship).fault().isPresent());

        // The production disk writer's per-record step: find the codec through the catalog
        // descriptor (never hardcoded), encode, then decode. This is the real byte round trip.
        List<ComponentRecord> roundTripped = roundTripThroughCatalogCodecs(types, dropped);

        world.suspend(ship);
        world.reload(ship);

        // A fresh catalog and registry: only LauncherTypes.registerInto makes this work.
        ComponentTypeCatalog restoredTypes = new ComponentTypeCatalog();
        LauncherTypes.registerInto(restoredTypes);
        ComponentRegistry restored = new ComponentRegistry(restoredTypes);
        restored.restoreShip(ship, roundTripped).orElseThrow();

        ComponentRecord restoredLauncher = restored.get(launcher.key(), ship).orElseThrow();
        ComponentRecord restoredMagazine = restored.get(magazine.key(), ship).orElseThrow();
        assertEquals(launcher, restoredLauncher, "the launcher mount must restore byte-for-byte");
        assertEquals(magazine, restoredMagazine, "the magazine must restore byte-for-byte");
        assertEquals(Optional.of(launcherExtension), restoredLauncher.extension());
        assertEquals(Optional.of(magazineExtension), restoredMagazine.extension());
    }

    /**
     * Reproduces exactly what {@code dev.voidcraft.persistence.component.ComponentCodec}'s
     * per-record {@code writeRecord}/{@code readRecord} pair does: look the extension codec up off
     * the catalog descriptor for the record's own type, encode, then decode. Proves the catalog
     * registration this task is scoped to verify is what makes the round trip work, not a special
     * case written for these two new types.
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
