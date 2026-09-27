package dev.voidcraft.persistence.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShieldPersistenceTest {

    @Test
    @DisplayName("independent region state and emitter keys round-trip through bytes")
    void roundTrip(@TempDir Path directory) {
        ComponentRegistry registry = new ComponentRegistry(ShieldEmitterTypes.catalog());
        ShipKey ship = new ShipKey(7L);
        ComponentRecord emitter = registry.register(
                ship,
                ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(new BlockCell(2, 3, 4), new ModelVector(0, 0, 1)),
                new ComponentHealth(8, 8),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(3L)).orElseThrow();
        ShieldSystem system = new ShieldSystem(registry);
        system.install(ShieldBankSnapshot.charged(ship, 120));
        system.setEmitters(ship, 0L, ShieldRegion.FORWARD, List.of(emitter.key())).orElseThrow();
        system.replaceRegion(
                ship,
                1L,
                new ShieldRegionState(ShieldRegion.PORT, 80, 20, false, true, 0.5, List.of()))
                .orElseThrow();

        ShieldPersister persister = new ShieldPersister(new FileShieldStore(directory, new ShieldCodec()));
        persister.saveDirty(system);
        assertTrue(system.snapshotDirty().isEmpty());

        ShieldSystem restored = new ShieldSystem(registry);
        assertEquals(1, persister.loadAll(restored));
        ShieldBankSnapshot bank = restored.snapshot(ship).orElseThrow();
        assertEquals(2L, bank.revision());
        assertEquals(List.of(emitter.key()), bank.region(ShieldRegion.FORWARD).emitters());
        assertEquals(20.0, bank.region(ShieldRegion.PORT).charge());
        assertTrue(bank.region(ShieldRegion.PORT).collapsed());
        assertEquals(120.0, bank.region(ShieldRegion.STARBOARD).charge());
        assertEquals(system.snapshot(ship).orElseThrow(), bank);
    }

    @Test
    @DisplayName("reload into an empty registry drops emitter keys that no longer validate")
    void missingEmittersAreStripped(@TempDir Path directory) {
        ComponentRegistry registry = new ComponentRegistry(ShieldEmitterTypes.catalog());
        ShipKey ship = new ShipKey(8L);
        ComponentRecord emitter = registry.register(
                ship,
                ShieldEmitterTypes.EMITTER,
                new ComponentPlacement(new BlockCell(1, 1, 1), new ModelVector(0, 0, 1)),
                new ComponentHealth(8, 8),
                ComponentOperatingState.OPERATIONAL,
                Optional.empty(),
                ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(3L)).orElseThrow();
        ShieldSystem system = new ShieldSystem(registry);
        system.install(ShieldBankSnapshot.charged(ship, 50));
        system.setEmitters(ship, 0L, ShieldRegion.FORWARD, List.of(emitter.key())).orElseThrow();
        system.replaceRegion(
                ship,
                1L,
                new ShieldRegionState(ShieldRegion.FORWARD, 50, 20, true, false, 0.0,
                        List.of(emitter.key()), 17, 6, 40, 2, 0, 1500))
                .orElseThrow();
        ShieldPersister persister = new ShieldPersister(new FileShieldStore(directory, new ShieldCodec()));
        persister.saveDirty(system);

        ShieldSystem empty = new ShieldSystem(new ComponentRegistry(ShieldEmitterTypes.catalog()));
        persister.loadAll(empty);
        ShieldRegionState stripped = empty.snapshot(ship).orElseThrow().region(ShieldRegion.FORWARD);
        assertTrue(stripped.emitters().isEmpty());
        assertEquals(17, stripped.heat(), "sanitising emitters must not zero the power stocks");
        assertEquals(6, stripped.overcharge());
        assertEquals(40, stripped.overchargeStress());
        assertEquals(2, stripped.tripTicksRemaining());
        assertEquals(1500, stripped.overchargeTargetPermille());
        assertEquals(1, empty.snapshotDirty().size());
    }

    @Test
    @DisplayName("a checksum mismatch or newer schema is refused")
    void corruptAndFutureAreRefused() {
        ShieldCodec codec = new ShieldCodec();
        byte[] bytes = codec.encode(ShieldBankSnapshot.charged(new ShipKey(1L), 10));
        bytes[bytes.length - 1] ^= 0x01;
        assertThrows(CorruptShieldDataException.class, () -> codec.decode(bytes));
        byte[] future = ShieldCodec.frame(99, new byte[] {1, 2, 3, 4});
        assertThrows(UnsupportedShieldSchemaException.class, () -> codec.decode(future));
    }

    @Test
    @DisplayName("Issue #21 power stocks round-trip without duplicating or losing energy")
    void powerStocksRoundTrip() {
        ShieldCodec codec = new ShieldCodec();
        ShipKey ship = new ShipKey(9L);
        ShieldBankSnapshot bank = ShieldBankSnapshot.charged(ship, 64);
        java.util.EnumMap<ShieldRegion, ShieldRegionState> regions =
                new java.util.EnumMap<>(bank.regions());
        regions.put(ShieldRegion.FORWARD, new ShieldRegionState(
                ShieldRegion.FORWARD, 64, 40, true, false, 0.0, List.of(),
                17, 12, 55, 3, 0, 1500));
        regions.put(ShieldRegion.VENTRAL, new ShieldRegionState(
                ShieldRegion.VENTRAL, 64, 0, true, true, 0.0, List.of(),
                80, 0, 0, 0, 44, 1000));
        ShieldBankSnapshot hot = new ShieldBankSnapshot(ship, 5L, bank.geometry(), regions);

        ShieldBankSnapshot decoded = codec.decode(codec.encode(hot));
        assertEquals(hot, decoded, "every stock must survive the round trip exactly");
        assertEquals(17, decoded.region(ShieldRegion.FORWARD).heat());
        assertEquals(12, decoded.region(ShieldRegion.FORWARD).overcharge());
        assertEquals(55, decoded.region(ShieldRegion.FORWARD).overchargeStress());
        assertEquals(3, decoded.region(ShieldRegion.FORWARD).tripTicksRemaining());
        assertEquals(1500, decoded.region(ShieldRegion.FORWARD).overchargeTargetPermille());
        assertEquals(44, decoded.region(ShieldRegion.VENTRAL).recoveryTicksRemaining());
    }

    @Test
    @DisplayName("an Issue #20 version-1 file loads with cold power stocks")
    void versionOneFileMigratesWithColdStocks() throws java.io.IOException {
        ShipKey ship = new ShipKey(10L);
        ShieldBankSnapshot bank = ShieldBankSnapshot.charged(ship, 48);
        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(body)) {
            out.writeLong(ship.value());
            out.writeLong(bank.revision());
            var geometry = bank.geometry();
            out.writeDouble(geometry.origin().x());
            out.writeDouble(geometry.origin().y());
            out.writeDouble(geometry.origin().z());
            out.writeDouble(geometry.halfExtents().x());
            out.writeDouble(geometry.halfExtents().y());
            out.writeDouble(geometry.halfExtents().z());
            out.writeDouble(geometry.surfaceEpsilonMetres());
            out.writeDouble(geometry.maxNormalizedDistance());
            out.writeInt(geometry.interiorPolicy().ordinal());
            out.writeInt(geometry.outsidePolicy().ordinal());
            for (ShieldRegion region : geometry.tieOrder()) {
                out.writeInt(ShieldCodec.sideSwapped(region).ordinal());
            }
            for (ShieldRegion slot : ShieldRegion.values()) {
                ShieldRegionState state = bank.region(ShieldCodec.sideSwapped(slot));
                out.writeDouble(state.capacity());
                out.writeDouble(state.charge());
                out.writeBoolean(state.enabled());
                out.writeBoolean(state.collapsed());
                out.writeDouble(state.frequency());
                out.writeInt(0);
            }
        }
        byte[] versionOne = ShieldCodec.frame(1, body.toByteArray());

        ShieldBankSnapshot decoded = new ShieldCodec().decode(versionOne);
        assertEquals(bank, decoded, "a version-1 file must load exactly, with cold stocks");
        for (ShieldRegion region : ShieldRegion.values()) {
            assertEquals(0, decoded.region(region).heat());
            assertEquals(0, decoded.region(region).overcharge());
            assertEquals(1000, decoded.region(region).overchargeTargetPermille());
        }
    }

    @Test
    @DisplayName("Issue #22 frequency commands round-trip without loss")
    void frequencyCommandsRoundTrip() {
        ShieldCodec codec = new ShieldCodec();
        ShipKey ship = new ShipKey(11L);
        ShieldBankSnapshot bank = ShieldBankSnapshot.charged(ship, 64);
        java.util.EnumMap<ShieldRegion, ShieldRegionState> regions =
                new java.util.EnumMap<>(bank.regions());
        regions.put(ShieldRegion.FORWARD, new ShieldRegionState(
                ShieldRegion.FORWARD, 64, 40, true, false, 47.5, List.of(),
                17, 12, 55, 3, 0, 1500, 480, 37, 620));
        ShieldBankSnapshot hot = new ShieldBankSnapshot(ship, 5L, bank.geometry(), regions);

        ShieldBankSnapshot decoded = codec.decode(codec.encode(hot));
        assertEquals(hot, decoded, "every frequency command must survive the round trip exactly");
        assertEquals(480, decoded.region(ShieldRegion.FORWARD).targetFrequencyDeciGhz());
        assertEquals(37, decoded.region(ShieldRegion.FORWARD).modulationPhaseTicks());
        assertEquals(620, decoded.region(ShieldRegion.FORWARD).reinforcementPermille());
        assertEquals(47.5, decoded.region(ShieldRegion.FORWARD).frequency());
    }

    @Test
    @DisplayName("an Issue #21 version-2 file loads with cold Issue #22 frequency commands")
    void versionTwoFileMigratesWithColdFrequencyCommands() throws java.io.IOException {
        ShipKey ship = new ShipKey(12L);
        ShieldBankSnapshot bank = ShieldBankSnapshot.charged(ship, 48);
        java.util.EnumMap<ShieldRegion, ShieldRegionState> regions =
                new java.util.EnumMap<>(bank.regions());
        regions.put(ShieldRegion.PORT, new ShieldRegionState(
                ShieldRegion.PORT, 48, 30, true, false, 62.0, List.of(),
                9, 4, 11, 1, 0, 1200));
        ShieldBankSnapshot expected = new ShieldBankSnapshot(ship, 3L, bank.geometry(), regions);

        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(body)) {
            out.writeLong(expected.ship().value());
            out.writeLong(expected.revision());
            var geometry = expected.geometry();
            out.writeDouble(geometry.origin().x());
            out.writeDouble(geometry.origin().y());
            out.writeDouble(geometry.origin().z());
            out.writeDouble(geometry.halfExtents().x());
            out.writeDouble(geometry.halfExtents().y());
            out.writeDouble(geometry.halfExtents().z());
            out.writeDouble(geometry.surfaceEpsilonMetres());
            out.writeDouble(geometry.maxNormalizedDistance());
            out.writeInt(geometry.interiorPolicy().ordinal());
            out.writeInt(geometry.outsidePolicy().ordinal());
            for (ShieldRegion region : geometry.tieOrder()) {
                out.writeInt(ShieldCodec.sideSwapped(region).ordinal());
            }
            for (ShieldRegion slot : ShieldRegion.values()) {
                ShieldRegionState state = expected.region(ShieldCodec.sideSwapped(slot));
                out.writeDouble(state.capacity());
                out.writeDouble(state.charge());
                out.writeBoolean(state.enabled());
                out.writeBoolean(state.collapsed());
                out.writeDouble(state.frequency());
                out.writeInt(0);
                out.writeInt(state.heat());
                out.writeInt(state.overcharge());
                out.writeInt(state.overchargeStress());
                out.writeInt(state.tripTicksRemaining());
                out.writeInt(state.recoveryTicksRemaining());
                out.writeInt(state.overchargeTargetPermille());
            }
        }
        byte[] versionTwo = ShieldCodec.frame(2, body.toByteArray());

        ShieldBankSnapshot decoded = new ShieldCodec().decode(versionTwo);
        assertEquals(expected, decoded,
                "a version-2 file must load exactly, with a frequency target locked to the "
                        + "stored frequency, no phase, and no reinforcement");
        ShieldRegionState port = decoded.region(ShieldRegion.PORT);
        assertEquals(620, port.targetFrequencyDeciGhz());
        assertEquals(0, port.modulationPhaseTicks());
        assertEquals(0, port.reinforcementPermille());
    }

    @Test
    @DisplayName("ADR-0063 D13: the crew's bubble colour round-trips through bytes and the file store")
    void colourRoundTrips(@TempDir Path directory) {
        ShieldCodec codec = new ShieldCodec();
        ShipKey ship = new ShipKey(13L);
        ShieldBankSnapshot bank = ShieldBankSnapshot.charged(ship, 64);
        for (ShieldColour colour : ShieldColour.values()) {
            ShieldBankSnapshot coloured =
                    new ShieldBankSnapshot(ship, 6L, bank.geometry(), bank.regions(), colour);
            assertEquals(coloured, codec.decode(codec.encode(coloured)), colour + " must survive the round trip");
        }

        ComponentRegistry registry = new ComponentRegistry(ShieldEmitterTypes.catalog());
        ShieldSystem system = new ShieldSystem(registry);
        system.install(bank);
        system.setColour(ship, 0L, ShieldColour.AMBER).orElseThrow();
        ShieldPersister persister = new ShieldPersister(new FileShieldStore(directory, codec));
        persister.saveDirty(system);
        ShieldSystem restored = new ShieldSystem(registry);
        assertEquals(1, persister.loadAll(restored));
        assertEquals(ShieldColour.AMBER, restored.snapshot(ship).orElseThrow().colour(),
                "a saved amber shield loads amber");
    }

    @Test
    @DisplayName("an Issue #22 version-3 file loads blue, with every frequency command intact")
    void versionThreeFileMigratesToTheDefaultColour() throws java.io.IOException {
        ShipKey ship = new ShipKey(14L);
        ShieldBankSnapshot bank = ShieldBankSnapshot.charged(ship, 48);
        java.util.EnumMap<ShieldRegion, ShieldRegionState> regions =
                new java.util.EnumMap<>(bank.regions());
        regions.put(ShieldRegion.DORSAL, new ShieldRegionState(
                ShieldRegion.DORSAL, 48, 30, true, false, 47.5, List.of(),
                9, 4, 11, 1, 0, 1200, 480, 37, 620));
        ShieldBankSnapshot expected = new ShieldBankSnapshot(ship, 3L, bank.geometry(), regions);

        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(body)) {
            writeHeaderAndGeometry(out, expected, true);
            for (ShieldRegion slot : ShieldRegion.values()) {
                ShieldRegionState state = expected.region(ShieldCodec.sideSwapped(slot));
                out.writeDouble(state.capacity());
                out.writeDouble(state.charge());
                out.writeBoolean(state.enabled());
                out.writeBoolean(state.collapsed());
                out.writeDouble(state.frequency());
                out.writeInt(0);
                out.writeInt(state.heat());
                out.writeInt(state.overcharge());
                out.writeInt(state.overchargeStress());
                out.writeInt(state.tripTicksRemaining());
                out.writeInt(state.recoveryTicksRemaining());
                out.writeInt(state.overchargeTargetPermille());
                out.writeInt(state.targetFrequencyDeciGhz());
                out.writeInt(state.modulationPhaseTicks());
                out.writeInt(state.reinforcementPermille());
            }
        }
        byte[] versionThree = ShieldCodec.frame(3, body.toByteArray());

        ShieldBankSnapshot decoded = new ShieldCodec().decode(versionThree);
        assertEquals(expected, decoded, "a version-3 file must load exactly, in the default colour");
        assertEquals(ShieldColour.BLUE, decoded.colour());
        assertEquals(480, decoded.region(ShieldRegion.DORSAL).targetFrequencyDeciGhz());
        assertEquals(620, decoded.region(ShieldRegion.DORSAL).reinforcementPermille());
    }

    @Test
    @DisplayName("ADR-0062: a version-4 file keeps each side face's state on the same side of the hull")
    void versionFourFileKeepsEachSideOnItsSide() throws java.io.IOException {
        ShipKey ship = new ShipKey(16L);
        ShieldBankSnapshot bank = ShieldBankSnapshot.charged(ship, 48);
        // What a version-4 build held: its STARBOARD slot was the +X face, drained to 10, and its
        // PORT slot the -X face, full. Its default tie order was FORWARD, STARBOARD, DORSAL, AFT,
        // PORT, VENTRAL — +X second, as the helper writes it.
        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(body)) {
            writeHeaderAndGeometry(out, bank, true);
            for (ShieldRegion slot : ShieldRegion.values()) {
                ShieldRegionState state = bank.region(slot);
                out.writeDouble(state.capacity());
                out.writeDouble(slot == ShieldRegion.STARBOARD ? 10.0 : state.charge());
                out.writeBoolean(slot != ShieldRegion.DORSAL);
                out.writeBoolean(false);
                out.writeDouble(slot == ShieldRegion.STARBOARD ? 51.5 : state.frequency());
                out.writeInt(0);
                out.writeInt(state.heat());
                out.writeInt(state.overcharge());
                out.writeInt(state.overchargeStress());
                out.writeInt(state.tripTicksRemaining());
                out.writeInt(state.recoveryTicksRemaining());
                out.writeInt(state.overchargeTargetPermille());
                out.writeInt(state.targetFrequencyDeciGhz());
                out.writeInt(state.modulationPhaseTicks());
                out.writeInt(state.reinforcementPermille());
            }
            out.writeInt(ShieldColour.GREEN.wireId());
        }

        ShieldBankSnapshot decoded = new ShieldCodec().decode(ShieldCodec.frame(4, body.toByteArray()));
        assertEquals(10.0, decoded.region(ShieldRegion.PORT).charge(), "the drained +X face is port now");
        assertEquals(51.5, decoded.region(ShieldRegion.PORT).frequency());
        assertEquals(48.0, decoded.region(ShieldRegion.STARBOARD).charge(), "the full -X face is starboard now");
        assertEquals(ShieldRegion.PORT, decoded.region(ShieldRegion.PORT).region());
        assertEquals(ShieldRegion.STARBOARD, decoded.region(ShieldRegion.STARBOARD).region());
        assertFalse(decoded.region(ShieldRegion.DORSAL).enabled(), "a face on neither side is untouched");
        assertEquals(ShieldRegion.DEFAULT_TIE_ORDER, decoded.geometry().tieOrder(),
                "the old default tie order, which preferred +X, is the new default, which still does");
        assertEquals(ShieldColour.GREEN, decoded.colour());

        ShieldCodec codec = new ShieldCodec();
        assertEquals(decoded, codec.decode(codec.encode(decoded)),
                "a migrated bank is written as version 5 and is not swapped again on the next load");
    }

    @Test
    @DisplayName("a version-4 file naming a colour this build does not know is corrupt, not guessed")
    void unknownColourIdIsCorrupt() {
        ShieldCodec codec = new ShieldCodec();
        byte[] valid = codec.encode(ShieldBankSnapshot.charged(new ShipKey(15L), 10));
        // The colour id is the body's last four bytes; re-frame the body with an id past the enum.
        byte[] body = java.util.Arrays.copyOfRange(valid, Long.BYTES + Integer.BYTES, valid.length);
        java.nio.ByteBuffer.wrap(body).putInt(body.length - Integer.BYTES, 99);
        assertThrows(CorruptShieldDataException.class,
                () -> codec.decode(ShieldCodec.frame(ShieldCodec.CURRENT_VERSION, body)));
        body[body.length - 1] = (byte) ShieldColour.VIOLET.wireId();
        assertEquals(ShieldColour.VIOLET,
                codec.decode(ShieldCodec.frame(ShieldCodec.CURRENT_VERSION, body)).colour());
    }

    /**
     * Writes a file's header and field geometry. A file older than version 5 is written as the build
     * that wrote it did (ADR-0062): its tie order names {@code +X} {@code STARBOARD}.
     */
    private static void writeHeaderAndGeometry(java.io.DataOutputStream out, ShieldBankSnapshot bank,
            boolean oldHandedness) throws java.io.IOException {
        out.writeLong(bank.ship().value());
        out.writeLong(bank.revision());
        var geometry = bank.geometry();
        out.writeDouble(geometry.origin().x());
        out.writeDouble(geometry.origin().y());
        out.writeDouble(geometry.origin().z());
        out.writeDouble(geometry.halfExtents().x());
        out.writeDouble(geometry.halfExtents().y());
        out.writeDouble(geometry.halfExtents().z());
        out.writeDouble(geometry.surfaceEpsilonMetres());
        out.writeDouble(geometry.maxNormalizedDistance());
        out.writeInt(geometry.interiorPolicy().ordinal());
        out.writeInt(geometry.outsidePolicy().ordinal());
        for (ShieldRegion region : geometry.tieOrder()) {
            out.writeInt((oldHandedness ? ShieldCodec.sideSwapped(region) : region).ordinal());
        }
    }
}
