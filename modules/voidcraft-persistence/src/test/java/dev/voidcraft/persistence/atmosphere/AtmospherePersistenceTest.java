package dev.voidcraft.persistence.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.atmosphere.fixture.HullFixtureWorld;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyBudgets;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyScheduler;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.domain.atmosphere.RegionGraphEngine;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.AtmosphereShipSnapshot;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Durable breaches survive a restart, an unreadable file degrades to "no breaches" without
 * stopping the other ships, and a file this build cannot read is left exactly where it is.
 */
class AtmospherePersistenceTest {

    private static final ShipKey SHIP = new ShipKey(28L);
    private static final ShipKey OTHER = new ShipKey(29L);
    private static final BlockCell HOLE = new BlockCell(0, 2, 2);

    private static final class Fixture {
        private final HullFixtureWorld world = new HullFixtureWorld();
        private final CompartmentTopologySystem system;
        private final CompartmentAtmosphereSystem atmosphere;
        private final ShipHandle handle;
        private long solveTick = 1_000L;

        private Fixture(ShipKey ship) {
            CompartmentTopologyScheduler scheduler = new CompartmentTopologyScheduler(
                    CompartmentTopologyBudgets.tierS(), RegionGraphEngine::new);
            ComponentRegistry registry = new ComponentRegistry(new ComponentTypeCatalog());
            system = new CompartmentTopologySystem(
                    scheduler, ProductionSealCatalog.create(), world, registry);
            PowerNetworkSystem powerTopology = new PowerNetworkSystem(
                    registry,
                    new PowerTopologyScheduler(
                            PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
            atmosphere = new CompartmentAtmosphereSystem(
                    system,
                    registry,
                    new PowerAllocationSystem(registry, powerTopology, Optional.empty()),
                    AtmosphereTuning.defaults(),
                    Optional.empty());
            world.addStructureListener(system);
            world.addLifecycleListener(system);
            world.addLifecycleListener(atmosphere);
            handle = new ShipHandle(ship, ShipEpoch.INITIAL.next());
            world.placeBox(
                    ship, new BlockCell(0, 0, 0), 6, 5, 4, AtmosphereTypes.HULL_PLATING);
            world.setExtent(ship, dev.voidcraft.model.space.BlockRegion.between(
                    new BlockCell(0, 0, 0), new BlockCell(5, 4, 3)));
            system.register(handle, new TickStamp(1L));
            // The gas system learns about ships from lifecycle alone, so the fixture drives the
            // transition the real server's P0 would.
            atmosphere.onLifecycleTransition(new dev.voidcraft.model.ship.ShipLifecycleTransition(
                    new ShipHandle(ship, ShipEpoch.INITIAL),
                    handle,
                    dev.voidcraft.model.ship.ShipLifecycleState.DISCOVERED,
                    dev.voidcraft.model.ship.ShipLifecycleState.ACTIVE,
                    dev.voidcraft.model.ship.LifecycleReason.INDEX_BUILD_PUBLISHED,
                    new TickStamp(1L)));
        }

        private void settle() {
            for (int pass = 0; pass < 256; pass++) {
                system.applyStructureEvents(new TickStamp(2L + pass), 4_096);
                system.pumpTopology();
                if (!system.dirty(handle.ship())) {
                    atmosphere.solve(handle, new TickStamp(++solveTick));
                    return;
                }
            }
            throw new IllegalStateException("topology did not settle");
        }

        /** ACTIVE -> QUIESCING -> SUSPENDED: the ship leaves the loaded set. */
        private ShipHandle suspend() {
            ShipHandle quiescing = new ShipHandle(handle.ship(), handle.epoch().next());
            world.publish(new dev.voidcraft.model.ship.ShipLifecycleTransition(
                    handle, quiescing,
                    dev.voidcraft.model.ship.ShipLifecycleState.ACTIVE,
                    dev.voidcraft.model.ship.ShipLifecycleState.QUIESCING,
                    dev.voidcraft.model.ship.LifecycleReason.ABSENT_FROM_LOADED_SET,
                    new TickStamp(++solveTick)));
            ShipHandle suspended = new ShipHandle(handle.ship(), quiescing.epoch().next());
            world.publish(new dev.voidcraft.model.ship.ShipLifecycleTransition(
                    quiescing, suspended,
                    dev.voidcraft.model.ship.ShipLifecycleState.QUIESCING,
                    dev.voidcraft.model.ship.ShipLifecycleState.SUSPENDED,
                    dev.voidcraft.model.ship.LifecycleReason.ABSENT_FROM_LOADED_SET,
                    new TickStamp(++solveTick)));
            return suspended;
        }

        /** SUSPENDED -> DISCOVERED -> ACTIVE: the ship is seen again under a fresh incarnation. */
        private void rediscover(ShipHandle suspended) {
            ShipHandle discovered = new ShipHandle(suspended.ship(), suspended.epoch().next());
            world.publish(new dev.voidcraft.model.ship.ShipLifecycleTransition(
                    suspended, discovered,
                    dev.voidcraft.model.ship.ShipLifecycleState.SUSPENDED,
                    dev.voidcraft.model.ship.ShipLifecycleState.DISCOVERED,
                    dev.voidcraft.model.ship.LifecycleReason.APPEARED_IN_LOADED_SET,
                    new TickStamp(++solveTick)));
            ShipHandle active = new ShipHandle(suspended.ship(), discovered.epoch().next());
            world.publish(new dev.voidcraft.model.ship.ShipLifecycleTransition(
                    discovered, active,
                    dev.voidcraft.model.ship.ShipLifecycleState.DISCOVERED,
                    dev.voidcraft.model.ship.ShipLifecycleState.ACTIVE,
                    dev.voidcraft.model.ship.LifecycleReason.INDEX_BUILD_PUBLISHED,
                    new TickStamp(++solveTick)));
        }

        private void blowHole(BlockCell cell) {
            List<BlockMutation> mutations = List.of(new BlockMutation.RemoveBlock(cell));
            world.silentEdit(handle.ship(), mutations);
            system.onDamageCommitted(
                    new DamagePlan(
                            DamagePlan.SCHEMA_VERSION,
                            handle,
                            1L,
                            1L,
                            DamageKind.RAY,
                            "test",
                            mutations,
                            List.of(),
                            EnergyAccount.afterShield(4, 0, 1000),
                            new SplitObservation(PartitionVerdict.CONNECTED, 0, 1),
                            List.of(cell),
                            List.of(),
                            false),
                    new TickStamp(2L));
        }
    }

    @Test
    @DisplayName("a breach is written once, reloaded, and reinstated on the rebuilt mirror")
    void breachesSurviveARestart(@TempDir Path directory) {
        AtmosphereStore store = new FileAtmosphereStore(directory, new AtmosphereCodec());
        Fixture first = new Fixture(SHIP);
        first.settle();
        first.blowHole(HOLE);
        first.settle();
        assertEquals(List.of(HOLE), first.system.breachCells(SHIP));

        AtmospherePersister persister = new AtmospherePersister(store);
        assertEquals(1, persister.saveDirty(first.system, first.atmosphere));
        assertEquals(0, persister.saveDirty(first.system, first.atmosphere), "a clean ship writes nothing");

        // A fresh server: nothing derived is retained, the hull still has its hole.
        Fixture restarted = new Fixture(SHIP);
        restarted.world.silentEdit(SHIP, List.of(new BlockMutation.RemoveBlock(HOLE)));
        AtmospherePersister reloaded = new AtmospherePersister(store);
        assertEquals(1, reloaded.loadAll((file, failure) -> {
            throw new AssertionError("unexpected unreadable file " + file, failure);
        }));
        assertEquals(1, reloaded.installPending(restarted.system, restarted.atmosphere));
        assertEquals(0, reloaded.pendingShips());
        restarted.settle();

        assertEquals(
                CellSubstance.BREACH,
                restarted.system.grid(SHIP).orElseThrow().substanceAt(HOLE));
        assertEquals(List.of(HOLE), restarted.system.breachCells(SHIP));
        assertTrue(restarted.system.published(SHIP).orElseThrow()
                .compartments().values().iterator().next().breached());
    }

    @Test
    @DisplayName("a repaired hull drops its breach but keeps the file, because the air is durable")
    void repairedShipsKeepOnlyTheirGas(@TempDir Path directory) throws IOException {
        AtmosphereStore store = new FileAtmosphereStore(directory, new AtmosphereCodec());
        AtmospherePersister persister = new AtmospherePersister(store);
        Fixture fixture = new Fixture(SHIP);
        fixture.settle();
        fixture.blowHole(HOLE);
        fixture.settle();
        persister.saveDirty(fixture.system, fixture.atmosphere);
        assertEquals(1, Files.list(directory).count());

        fixture.world.authoredEdit(fixture.handle, HOLE, AtmosphereTypes.HULL_PLATING);
        fixture.settle();
        assertTrue(fixture.system.breachCells(SHIP).isEmpty());
        assertEquals(1, persister.saveDirty(fixture.system, fixture.atmosphere));

        // Before ADR-0034 D6 this ship kept no file, because breaches were the only durable state
        // and it no longer had one. It keeps one now, and must: its rooms still hold the air the
        // breach was letting out of them, and no amount of re-reading the hull recovers that.
        AtmosphereShipSnapshot reloaded = store.load(SHIP).orElseThrow();
        assertTrue(reloaded.breaches().isEmpty(), "the repaired hull has no breach left");
        assertFalse(reloaded.gas().isEmpty(), "but the room's air is still on disk");
    }

    @Test
    @DisplayName("a ship with neither breaches nor gas keeps no file at all")
    void emptyShipsKeepNoFile(@TempDir Path directory) throws IOException {
        AtmosphereStore store = new FileAtmosphereStore(directory, new AtmosphereCodec());
        store.save(AtmosphereShipSnapshot.ofBreaches(SHIP, List.of(new BlockCell(1, 1, 1))));
        assertEquals(1, Files.list(directory).count());

        store.save(AtmosphereShipSnapshot.empty(SHIP));

        assertEquals(0, Files.list(directory).count());
    }

    @Test
    @DisplayName("a retired ship's durable file is deleted rather than left behind")
    void retiredShipsLoseTheirFile(@TempDir Path directory) throws IOException {
        AtmosphereStore store = new FileAtmosphereStore(directory, new AtmosphereCodec());
        AtmospherePersister persister = new AtmospherePersister(store);
        Fixture fixture = new Fixture(SHIP);
        fixture.settle();
        fixture.blowHole(HOLE);
        fixture.settle();
        persister.saveDirty(fixture.system, fixture.atmosphere);
        assertEquals(1, Files.list(directory).count());

        // Retirement drops the ship from the tracked set, so it is no longer dirty and could
        // never ask for its own file to go. The persister has to hear about it separately.
        fixture.world.publish(new dev.voidcraft.model.ship.ShipLifecycleTransition(
                fixture.handle,
                new ShipHandle(SHIP, fixture.handle.epoch().next()),
                dev.voidcraft.model.ship.ShipLifecycleState.ACTIVE,
                dev.voidcraft.model.ship.ShipLifecycleState.RETIRED,
                dev.voidcraft.model.ship.LifecycleReason.FATAL_ERROR,
                new TickStamp(9L)));
        assertTrue(fixture.system.breachCells(SHIP).isEmpty());
        assertEquals(1, persister.saveDirty(fixture.system, fixture.atmosphere));

        assertEquals(0, Files.list(directory).count(), "a retired ship keeps no file");
        assertTrue(fixture.system.retiredShips().isEmpty(), "and is acknowledged once deleted");
    }

    @Test
    @DisplayName("one unreadable file is reported, left on disk, and does not stop the others")
    void unreadableFilesDegradeSafely(@TempDir Path directory) throws IOException {
        AtmosphereStore store = new FileAtmosphereStore(directory, new AtmosphereCodec());
        store.save(AtmosphereShipSnapshot.ofBreaches(OTHER, List.of(new BlockCell(1, 1, 1))));
        Path corrupt = directory.resolve("ship-" + SHIP.value() + ".dat");
        Files.write(corrupt, new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12});

        AtmospherePersister persister = new AtmospherePersister(store);
        List<String> reported = new ArrayList<>();
        int loaded = persister.loadAll((file, failure) -> reported.add(file));

        assertEquals(1, loaded, "the readable ship still loaded");
        assertEquals(List.of(corrupt.getFileName().toString()), reported);
        assertTrue(Files.exists(corrupt), "an unreadable file is never deleted");

        Fixture fixture = new Fixture(SHIP);
        fixture.world.silentEdit(SHIP, List.of(new BlockMutation.RemoveBlock(HOLE)));
        assertEquals(0, persister.installPending(fixture.system, fixture.atmosphere),
                "the corrupt ship has nothing to install");
        fixture.settle();
        assertTrue(fixture.system.breachCells(SHIP).isEmpty());
        assertFalse(
                fixture.system.published(SHIP).orElseThrow().compartments().isEmpty()
                        && fixture.system.dirty(SHIP),
                "the ship still rebuilt its topology from blocks");
    }

    @Test
    @DisplayName("a schema this build cannot read is reported by name and left in place")
    void unsupportedSchemaIsReported(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("ship-" + SHIP.value() + ".dat");
        Files.createDirectories(directory);
        Files.write(file, futureSchemaBytes());

        AtmospherePersister persister =
                new AtmospherePersister(new FileAtmosphereStore(directory, new AtmosphereCodec()));
        List<RuntimeException> failures = new ArrayList<>();
        int loaded = persister.loadAll((name, failure) -> failures.add(failure));

        assertEquals(0, loaded);
        assertEquals(1, failures.size());
        assertTrue(failures.get(0) instanceof UnsupportedAtmosphereSchemaException,
                "a future schema is named, not treated as corruption");
        assertTrue(Files.exists(file));
    }

    private static byte[] futureSchemaBytes() {
        java.io.ByteArrayOutputStream payload = new java.io.ByteArrayOutputStream();
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(payload)) {
            out.writeInt(AtmosphereCodec.CURRENT_VERSION + 1);
            out.writeLong(SHIP.value());
            out.writeInt(0);
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        byte[] bytes = payload.toByteArray();
        java.util.zip.CRC32 checksum = new java.util.zip.CRC32();
        checksum.update(bytes);
        java.io.ByteArrayOutputStream framed = new java.io.ByteArrayOutputStream();
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(framed)) {
            out.writeLong(checksum.getValue());
            out.write(bytes);
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        return framed.toByteArray();
    }

    @Test
    @DisplayName("a ship only one system tracks is skipped rather than half-written")
    void halfTrackedShipsAreNotWritten(@TempDir Path directory) throws IOException {
        AtmosphereStore store = new FileAtmosphereStore(directory, new AtmosphereCodec());
        AtmospherePersister persister = new AtmospherePersister(store);
        Fixture fixture = new Fixture(SHIP);
        fixture.settle();
        fixture.blowHole(HOLE);
        fixture.settle();
        persister.saveDirty(fixture.system, fixture.atmosphere);
        AtmosphereShipSnapshot written = store.load(SHIP).orElseThrow();
        assertFalse(written.gas().isEmpty(), "the ship's rooms are on disk to begin with");

        // A gas system that never heard a lifecycle transition for this ship: it answers an empty
        // record list for it, and writing that would erase every room's atmosphere.
        CompartmentAtmosphereSystem stranger = new CompartmentAtmosphereSystem(
                fixture.system,
                new ComponentRegistry(new ComponentTypeCatalog()),
                new PowerAllocationSystem(
                        new ComponentRegistry(new ComponentTypeCatalog()),
                        new PowerNetworkSystem(
                                new ComponentRegistry(new ComponentTypeCatalog()),
                                new PowerTopologyScheduler(
                                        PowerTopologyBudgets.tierS(), SpanningForestEngine::new)),
                        Optional.empty()),
                AtmosphereTuning.defaults(),
                Optional.empty());
        fixture.world.authoredEdit(fixture.handle, HOLE, AtmosphereTypes.HULL_PLATING);
        fixture.settle();
        assertTrue(fixture.system.dirtyShips().contains(SHIP), "the repair made it dirty");

        assertEquals(0, persister.saveDirty(fixture.system, stranger));

        assertEquals(written, store.load(SHIP).orElseThrow(),
                "the file is left exactly as it was rather than losing its gas section");
    }

    @Test
    @DisplayName("a gas write deferred past a suspension does not take the hull breach with it")
    void saveAfterSuspensionKeepsBreaches(@TempDir Path directory) {
        AtmosphereStore store = new FileAtmosphereStore(directory, new AtmosphereCodec());
        AtmospherePersister persister = new AtmospherePersister(store);
        Fixture fixture = new Fixture(SHIP);
        fixture.settle();
        fixture.blowHole(HOLE);
        fixture.settle();
        persister.saveDirty(fixture.system, fixture.atmosphere);
        assertEquals(List.of(HOLE), store.load(SHIP).orElseThrow().breaches());

        // The breached room keeps venting, so gas alone goes dirty; no new breach is minted.
        fixture.settle();
        assertTrue(fixture.atmosphere.dirtyShips().contains(SHIP));
        assertFalse(fixture.system.dirtyShips().contains(SHIP));

        // The ship leaves the loaded set before that gas write happens. Suspension moves the
        // durable breaches back into staging, so the ship now reports none at all ΓÇö and this
        // method writes both sections together.
        fixture.suspend();
        assertTrue(fixture.system.breachCells(SHIP).isEmpty(),
                "precondition: a suspended ship reports no breaches");

        assertEquals(0, persister.saveDirty(fixture.system, fixture.atmosphere),
                "a non-resident ship is skipped rather than half-written");

        assertEquals(List.of(HOLE), store.load(SHIP).orElseThrow().breaches(),
                "the hull opening is still on disk");
    }

    @Test
    @DisplayName("a ship that has returned but not yet rebound its gas does not delete its own file")
    void saveOnReturnBeforeRebindKeepsTheFile(@TempDir Path directory) {
        AtmosphereStore store = new FileAtmosphereStore(directory, new AtmosphereCodec());
        AtmospherePersister persister = new AtmospherePersister(store);
        Fixture fixture = new Fixture(SHIP);
        fixture.settle();
        fixture.blowHole(HOLE);
        fixture.settle();
        persister.saveDirty(fixture.system, fixture.atmosphere);
        AtmosphereShipSnapshot saved = store.load(SHIP).orElseThrow();
        assertEquals(List.of(HOLE), saved.breaches());
        assertFalse(saved.gas().isEmpty());

        fixture.settle();
        ShipHandle suspended = fixture.suspend();
        fixture.rediscover(suspended);

        // The ship is resident again, and its gas is dirty from before it left ΓÇö but nothing has
        // been rebound yet, so both sections would serialize as empty and the store treats an
        // empty snapshot as "nothing durable" and deletes the file.
        assertEquals(0, persister.saveDirty(fixture.system, fixture.atmosphere));

        assertEquals(saved, store.load(SHIP).orElseThrow(),
                "the file is untouched until the ship has something true to say");
    }
}
