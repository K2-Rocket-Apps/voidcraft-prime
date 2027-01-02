package dev.voidcraft.persistence.damage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.DamageHull;
import dev.voidcraft.domain.damage.DamagePipeline;
import dev.voidcraft.domain.damage.DamageWorkBudget;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageIntegrityEntry;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageStateSnapshot;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialId;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.nio.file.Path;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DamagePersistenceTest {

    private static final ShipKey SHIP = new ShipKey(41L);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, new ShipEpoch(7L));

    @TempDir
    Path temporary;

    @Test
    void codecRoundTripsEveryDurableFieldDeterministically() {
        DamageStateSnapshot snapshot = snapshot();
        DamageCodec codec = new DamageCodec();

        byte[] first = codec.encode(snapshot);
        DamageStateSnapshot restored = codec.decode(first);

        assertEquals(snapshot, restored);
        assertArrayEquals(first, codec.encode(restored));
    }

    @Test
    void collidingBodySurvivesRestartOnAQueuedReactiveSecondary() {
        var codec = new DamageCodec();
        var dimension = new dev.voidcraft.model.space.DimensionKey("minecraft", "overworld");
        var other = new ShipHandle(new ShipKey(676), new ShipEpoch(2));
        var cell = new BlockCell(0, 0, 0);
        for (var source : List.of(dev.voidcraft.model.damage.ContactSource.ship(dimension, other),
                dev.voidcraft.model.damage.ContactSource.terrain(dimension, cell))) {
            var provenance = dev.voidcraft.model.damage.DamageProvenance.collision(source);
            var blast = new DamageRequest(HANDLE, 1, WorldPoint.ORIGIN, WorldPoint.ORIGIN, Optional.empty(), 40, 10,
                    DamageKind.SECONDARY_BLAST, DamageIngress.INTERNAL_SECONDARY, 1, 0,
                    "collision:ce-1-1:1/secondary", 1, Optional.of(provenance));
            var queued = new QueuedDamage(1, blast, ModelPoint.ORIGIN, ModelPoint.ORIGIN,
                    Optional.empty(), Optional.of(cell), 2, 0);
            var snapshot = new DamageStateSnapshot(DamageStateSnapshot.SCHEMA_VERSION, SHIP, 1, 2, 2, 0, 0,
                    List.of(), List.of(queued));
            byte[] current = codec.encode(snapshot);
            assertEquals(7, java.nio.ByteBuffer.wrap(current).getInt(Long.BYTES));
            assertEquals(snapshot, codec.decode(current));
            assertThrows(UnsupportedDamageSchemaException.class, () -> readWithVersionSixGate(current));

            // Reframing with an older schema must not drop an unknown source and authorize the blast.
            byte[] body = java.util.Arrays.copyOfRange(current, Long.BYTES + Integer.BYTES, current.length);
            assertThrows(CorruptDamageDataException.class, () -> codec.decode(DamageCodec.frame(6, body)));
        }
    }

    @Test
    void aQueuedShotKeepsItsShieldSourceAcrossARestartAtSchemaEight() {
        DamageCodec codec = new DamageCodec();
        // A queue that names no source is written at the schema an older build can still read.
        byte[] plain = codec.encode(snapshot());
        assertEquals(6, java.nio.ByteBuffer.wrap(plain).getInt(Long.BYTES));
        for (dev.voidcraft.model.shield.ShieldHitSource source
                : dev.voidcraft.model.shield.ShieldHitSource.values()) {
            if (source == dev.voidcraft.model.shield.ShieldHitSource.OTHER) {
                continue;
            }
            DamageRequest shot = externalRequest(11L).withShieldSource(source);
            // The shot was accepted as sequence 11, so the watermark is 11 and the next attempt 12.
            DamageStateSnapshot queued = new DamageStateSnapshot(DamageStateSnapshot.SCHEMA_VERSION, SHIP, 1L, 2L,
                    12L, 11L, 0L, List.of(), List.of(new QueuedDamage(1L, shot, new ModelPoint(1.5, 2.5, 3.5),
                            new ModelPoint(0.5, 2.5, 3.5), shot.incoming().map(direction ->
                                    new dev.voidcraft.model.space.ModelVector(1, 0, 0)), Optional.empty(), 1L, 0)));
            byte[] bytes = codec.encode(queued);
            assertEquals(8, java.nio.ByteBuffer.wrap(bytes).getInt(Long.BYTES));
            DamageStateSnapshot restored = codec.decode(bytes);
            assertEquals(queued, restored);
            assertEquals(source, restored.queued().get(0).request().shieldSource());
            assertArrayEquals(bytes, codec.encode(restored));
            // The same body read as schema 7 has a byte left over: refused, never silently misread.
            byte[] body = java.util.Arrays.copyOfRange(bytes, Long.BYTES + Integer.BYTES, bytes.length);
            assertThrows(CorruptDamageDataException.class, () -> codec.decode(DamageCodec.frame(7, body)));
        }
    }

    /**
     * ADR-0108 Amendment 2: a queued torpedo keeps where its path met the hull behind the face it struck, in the
     * world and in the ship's own space, across a restart. Only a queue that holds one is written at schema 11:
     * schemas 9 and 10 are ADR-0149's ray entry, split-blast crew and remaining ray contacts, and stay as they were.
     */
    @Test
    void aQueuedTorpedoKeepsItsCarryCentreAcrossARestartAtSchemaEleven() {
        DamageCodec codec = new DamageCodec();
        DamageRequest torpedo = new DamageRequest(
                HANDLE, 13L, new WorldPoint(12, 20, 30), new WorldPoint(0, 20, 30), Optional.empty(), 2000, 400,
                DamageKind.BLAST, DamageIngress.PRIMARY, 4, 0, "projectile:7", 11L, Optional.empty())
                .withShieldSource(dev.voidcraft.model.shield.ShieldHitSource.TORPEDO);
        DamageStateSnapshot plain = new DamageStateSnapshot(DamageStateSnapshot.SCHEMA_VERSION, SHIP, 1L, 2L,
                12L, 11L, 0L, List.of(), List.of(new QueuedDamage(1L, torpedo, new ModelPoint(12, 20, 30),
                        new ModelPoint(0, 20, 30), Optional.empty(), Optional.empty(), 1L, 0)));
        assertEquals(8, java.nio.ByteBuffer.wrap(codec.encode(plain)).getInt(Long.BYTES),
                "a torpedo that carries nothing is written as before");

        DamageRequest carried = torpedo.withCarryCentre(new WorldPoint(17.5, 20.5, 30.5));
        DamageStateSnapshot queued = new DamageStateSnapshot(DamageStateSnapshot.SCHEMA_VERSION, SHIP, 1L, 2L,
                12L, 11L, 0L, List.of(), List.of(new QueuedDamage(1L, carried, new ModelPoint(12, 20, 30),
                        new ModelPoint(0, 20, 30), Optional.empty(), Optional.empty(), 1L, 0, Optional.empty(),
                        Optional.of(new ModelPoint(17.5, 20.5, 30.5)))));
        byte[] bytes = codec.encode(queued);
        assertEquals(11, java.nio.ByteBuffer.wrap(bytes).getInt(Long.BYTES));
        DamageStateSnapshot restored = codec.decode(bytes);
        assertEquals(queued, restored);
        assertEquals(Optional.of(new WorldPoint(17.5, 20.5, 30.5)), restored.queued().get(0).request().carryCentre());
        assertEquals(Optional.of(new ModelPoint(17.5, 20.5, 30.5)), restored.queued().get(0).localCarryCentre());
        assertArrayEquals(bytes, codec.encode(restored));
        // The same body read as schema 10 or 8 has bytes left over: refused, never silently misread.
        byte[] body = java.util.Arrays.copyOfRange(bytes, Long.BYTES + Integer.BYTES, bytes.length);
        assertThrows(CorruptDamageDataException.class, () -> codec.decode(DamageCodec.frame(10, body)));
        assertThrows(CorruptDamageDataException.class, () -> codec.decode(DamageCodec.frame(8, body)));

        // A carried torpedo beside a continued ray: one file at 11 holds both, each field where it belongs.
        DamageRequest continuation = new DamageRequest(HANDLE, 13L, new WorldPoint(10, 20, 30),
                new WorldPoint(0, 20, 30), Optional.of(new WorldVector(1, 0, 0)), 6, 400,
                DamageKind.RAY, DamageIngress.INTERNAL_RAY_SUFFIX, 0, 1, "test:ray", 12L);
        DamageStateSnapshot both = new DamageStateSnapshot(DamageStateSnapshot.SCHEMA_VERSION, SHIP, 1L, 3L,
                13L, 12L, 0L, List.of(), List.of(queued.queued().get(0), new QueuedDamage(2L, continuation,
                        new ModelPoint(10, 20, 30), new ModelPoint(0, 20, 30),
                        Optional.of(new ModelVector(1, 0, 0)), Optional.empty(), 1L, 0)));
        byte[] mixed = codec.encode(both);
        assertEquals(11, java.nio.ByteBuffer.wrap(mixed).getInt(Long.BYTES));
        assertEquals(both, codec.decode(mixed));
        assertArrayEquals(mixed, codec.encode(codec.decode(mixed)));
    }

    /**
     * Golden bytes of schemas 9 and 10 as the build before the carry centre writes them (develop at Aegis PS-01,
     * 0a3107f4a), laid out field by field here rather than by the codec: a file that build saved still reads to the
     * same queue, and a queue that holds no carry is still written to exactly those bytes, so the two builds can read
     * each other's files whenever no torpedo carry is queued.
     */
    @Test
    void schemaNineAndTenFilesFromBeforeTheCarryReadAndWriteByteForByte() throws IOException {
        java.util.UUID low = new java.util.UUID(0, 11);
        java.util.UUID high = new java.util.UUID(2, 9);
        // Schema 9: a ray with its physical entry, and a split blast naming two of her crew.
        ByteArrayOutputStream nine = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(nine)) {
            writeSnapshotHeader(out, 2);
            writeGoldenRequest(out, 1L, DamageKind.RAY, DamageIngress.PRIMARY, Optional.of(new WorldVector(1, 0, 0)),
                    0, 8, "test:ray", 11L);
            out.writeBoolean(true); // ray entry
            writePoint(out, 9.75, 20, 30);
            out.writeBoolean(false); // blast crew
            writeGoldenQueueTail(out, true);
            writeGoldenRequest(out, 2L, DamageKind.BLAST, DamageIngress.PRIMARY, Optional.empty(), 3, 0,
                    "test:blast", 12L);
            out.writeBoolean(false); // ray entry
            out.writeBoolean(true); // blast crew, in UUID order
            out.writeByte(2);
            out.writeLong(low.getMostSignificantBits());
            out.writeLong(low.getLeastSignificantBits());
            out.writeLong(high.getMostSignificantBits());
            out.writeLong(high.getLeastSignificantBits());
            writeGoldenQueueTail(out, false);
        }
        byte[] nineFile = DamageCodec.frame(9, nine.toByteArray());
        DamageCodec codec = new DamageCodec();
        DamageStateSnapshot fromNine = codec.decode(nineFile);
        DamageRequest ray = fromNine.queued().get(0).request();
        assertEquals(Optional.of(new WorldPoint(9.75, 20, 30)), ray.rayEntry());
        assertEquals(dev.voidcraft.model.damage.PersonnelCombatTuning.MAX_BODIES_PER_SHOT, ray.rayContactsLeft());
        DamageRequest split = fromNine.queued().get(1).request();
        assertEquals(Optional.of(java.util.Set.of(low, high)), split.blastCrew());
        for (QueuedDamage queued : fromNine.queued()) {
            assertEquals(Optional.empty(), queued.request().carryCentre());
            assertEquals(Optional.empty(), queued.localCarryCentre());
        }
        assertArrayEquals(nineFile, codec.encode(fromNine), "schema 9 is written as that build wrote it");

        // Schema 10: a continued ray with three contacts left.
        ByteArrayOutputStream ten = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(ten)) {
            writeSnapshotHeader(out, 1);
            writeGoldenRequest(out, 1L, DamageKind.RAY, DamageIngress.INTERNAL_RAY_SUFFIX,
                    Optional.of(new WorldVector(1, 0, 0)), 0, 1, "test:ray", 11L);
            out.writeBoolean(false); // ray entry
            out.writeBoolean(false); // blast crew
            out.writeByte(3); // contacts left
            writeGoldenQueueTail(out, true);
        }
        byte[] tenFile = DamageCodec.frame(10, ten.toByteArray());
        DamageStateSnapshot fromTen = codec.decode(tenFile);
        assertEquals(3, fromTen.queued().get(0).request().rayContactsLeft());
        assertEquals(Optional.empty(), fromTen.queued().get(0).request().carryCentre());
        assertArrayEquals(tenFile, codec.encode(fromTen), "schema 10 is written as that build wrote it");
    }

    private static void writeSnapshotHeader(DataOutputStream out, int queueSize) throws IOException {
        out.writeLong(SHIP.value());
        out.writeLong(1L); // generation
        out.writeLong(queueSize + 1L); // next queue id
        out.writeLong(13L); // next attempt
        out.writeLong(10L + queueSize); // last accepted
        out.writeLong(0L); // last committed
        out.writeInt(0); // integrity
        out.writeInt(queueSize); // queue
    }

    /** One queued request's fields through its shield source, as schemas 8 to 10 lay them out. */
    private static void writeGoldenRequest(DataOutputStream out, long id, DamageKind kind, DamageIngress ingress,
            Optional<WorldVector> incoming, int radius, int range, String cause, long sequence) throws IOException {
        out.writeLong(id);
        out.writeLong(SHIP.value());
        out.writeLong(HANDLE.epoch().value());
        out.writeLong(13L); // frame
        writePoint(out, 10, 20, 30); // impact
        writePoint(out, 0, 20, 30); // origin
        out.writeBoolean(incoming.isPresent());
        if (incoming.isPresent()) {
            writePoint(out, incoming.get().x(), incoming.get().y(), incoming.get().z());
        }
        out.writeInt(25); out.writeInt(400); // energy, frequency
        out.writeInt(kind.ordinal());
        out.writeInt(ingress.ordinal());
        out.writeInt(radius); out.writeInt(range);
        out.writeUTF(cause);
        out.writeLong(sequence);
        out.writeBoolean(false); // provenance
        out.writeBoolean(false); // blast centre
        out.writeBoolean(false); // blast shell
        out.writeByte(dev.voidcraft.model.shield.ShieldHitSource.OTHER.wireId());
    }

    /** The queue entry's own fields after its request, as schemas 6 to 10 lay them out. */
    private static void writeGoldenQueueTail(DataOutputStream out, boolean incoming) throws IOException {
        writePoint(out, 1.5, 2.5, 3.5); // local impact
        writePoint(out, 0.5, 2.5, 3.5); // local origin
        out.writeBoolean(incoming);
        if (incoming) {
            writePoint(out, 1, 0, 0);
        }
        out.writeBoolean(false); // internal cell
        out.writeLong(1L); // eligible tick
        out.writeInt(0); // attempts
        out.writeBoolean(false); // local blast centre
    }

    private static DamageStateSnapshot readWithVersionSixGate(byte[] bytes) {
        // The previous reader rejected unsupported versions before reading any queue entries.
        int version = java.nio.ByteBuffer.wrap(bytes).getInt(Long.BYTES);
        if (version < 1 || version > 6) {
            throw new UnsupportedDamageSchemaException("unsupported damage schema " + version);
        }
        return new DamageCodec().decode(bytes);
    }

    @Test
    void queuedInterceptionFactsSurviveWithoutReusingRuntimeEntityIds() {
        var impact = new WorldPoint(10, 20, 30);
        var origin = new WorldPoint(0, 20, 30);
        var blast = new DamageRequest(HANDLE, 13L, impact, origin, Optional.empty(), 25, 400,
                DamageKind.BLAST, DamageIngress.PRIMARY, 3, 0, "test:blast", 11L);
        var continuation = new DamageRequest(HANDLE, 13L, impact, origin,
                Optional.of(new dev.voidcraft.model.space.WorldVector(1, 0, 0)), 6, 400,
                DamageKind.RAY, DamageIngress.INTERNAL_RAY_SUFFIX, 0, 1, "test:ray", 11L);
        for (var shot : List.of(continuation, externalRequest(11L).withRayEntry(new WorldPoint(9.75, 20, 30)),
                blast.withBlastCrew(java.util.Set.of()), blast.withBlastCrew(java.util.Set.of(
                        new java.util.UUID(2, 9), new java.util.UUID(0, 11))))) {
            var queue = new DamageStateSnapshot(DamageStateSnapshot.SCHEMA_VERSION, SHIP, 1L, 2L,
                    12L, 11L, 0L, List.of(), List.of(new QueuedDamage(1L, shot, new ModelPoint(1.5, 2.5, 3.5),
                            new ModelPoint(0.5, 2.5, 3.5), Optional.empty(), Optional.empty(), 1L, 0)));
            var codec = new DamageCodec();
            var bytes = codec.encode(queue);
            assertEquals(shot == continuation ? 10 : 9, java.nio.ByteBuffer.wrap(bytes).getInt(Long.BYTES));
            assertEquals(queue, codec.decode(bytes));
            assertArrayEquals(bytes, codec.encode(codec.decode(bytes)));
        }
    }

    @Test
    void queuedBlastRetainsItsSeparateDetonationCentreAcrossRestart() {
        WorldPoint impact = new WorldPoint(12, 20, 30);
        WorldPoint origin = new WorldPoint(0, 20, 30);
        WorldPoint detonation = new WorldPoint(8, 20, 30);
        DamageCodec codec = new DamageCodec();
        for (DamageIngress ingress : List.of(
                DamageIngress.PRIMED_TNT, DamageIngress.PRIMED_TNT_SHIELD_CONTACT)) {
            DamageRequest blast = new DamageRequest(
                    HANDLE, 13L, impact, origin, Optional.empty(), 64, 400,
                    DamageKind.BLAST, ingress, 4, 0,
                    "minecraft:explosion", 1L, Optional.empty(), Optional.of(detonation));
            DamageStateSnapshot queued = new DamageStateSnapshot(
                    DamageStateSnapshot.SCHEMA_VERSION, SHIP, 1L, 2L, 2L, 1L, 0L,
                    List.of(), List.of(new QueuedDamage(
                            1L, blast, new ModelPoint(12, 20, 30),
                            new ModelPoint(0, 20, 30), Optional.empty(), Optional.empty(),
                            1L, 0)));

            byte[] bytes = codec.encode(queued);
            DamageStateSnapshot restored = codec.decode(bytes);

            assertEquals(queued, restored);
            assertEquals(Optional.of(detonation), restored.queued().get(0).request().blastCentre());
            assertArrayEquals(bytes, codec.encode(restored));
        }
    }

    @Test
    void queuedSplashBandSurvivesARestartAndAVersionFiveFileReadsAsAWholeBall() {
        WorldPoint impact = new WorldPoint(12, 20, 30);
        WorldPoint origin = new WorldPoint(0, 20, 30);
        WorldPoint centre = new WorldPoint(20, 20, 30);
        DamageCodec codec = new DamageCodec();
        DamageRequest pulse = new DamageRequest(
                HANDLE, 13L, impact, origin, Optional.empty(), 10_000, 400,
                DamageKind.BLAST, DamageIngress.PRIMARY, 16, 0, "nullstar:projectile#1", 1L, Optional.empty(),
                Optional.of(centre), Optional.of(new dev.voidcraft.model.damage.BlastShell(37, 49)));
        DamageStateSnapshot queued = new DamageStateSnapshot(
                DamageStateSnapshot.SCHEMA_VERSION, SHIP, 1L, 2L, 2L, 1L, 0L,
                List.of(), List.of(new QueuedDamage(
                        1L, pulse, new ModelPoint(12, 20, 30),
                        new ModelPoint(0, 20, 30), Optional.empty(), Optional.empty(), 1L, 0,
                        Optional.of(new ModelPoint(20, 20, 30)))));

        byte[] bytes = codec.encode(queued);
        DamageStateSnapshot restored = codec.decode(bytes);

        assertEquals(queued, restored);
        assertEquals(Optional.of(new dev.voidcraft.model.damage.BlastShell(37, 49)),
                restored.queued().get(0).request().blastShell());
        assertEquals(Optional.of(new ModelPoint(20, 20, 30)), restored.queued().get(0).localBlastCentre());
        assertArrayEquals(bytes, codec.encode(restored));

        // The same request written by version 5 carries no band and reads as a blast over its whole ball.
        DamageRequest whole = new DamageRequest(
                HANDLE, 13L, impact, origin, Optional.empty(), 10_000, 400,
                DamageKind.BLAST, DamageIngress.PRIMARY, 16, 0, "nullstar:projectile#1", 1L, Optional.empty(),
                Optional.of(centre));
        DamageStateSnapshot wholeQueued = new DamageStateSnapshot(
                DamageStateSnapshot.SCHEMA_VERSION, SHIP, 1L, 2L, 2L, 1L, 0L,
                List.of(), List.of(new QueuedDamage(
                        1L, whole, new ModelPoint(12, 20, 30),
                        new ModelPoint(0, 20, 30), Optional.empty(), Optional.empty(), 1L, 0)));
        byte[] current = codec.encode(wholeQueued);
        // Version 6 appends one boolean (false: no band) after the version 5 fields of each queued request.
        byte[] v5Body = versionFiveBody(current);
        DamageStateSnapshot fromV5 = codec.decode(DamageCodec.frame(5, v5Body));
        assertTrue(fromV5.queued().get(0).request().blastShell().isEmpty());
        assertEquals(wholeQueued, fromV5);
    }

    /**
     * Re-encodes a one-entry version-6 file as version 5 by dropping the two "absent" flags version 6 added: the
     * queued entry's ship-local blast centre (the body's last byte) and its request's band. After the band flag come
     * the entry's local impact and origin (24 bytes each), two absent-optional flags, its eligible tick and its attempt
     * count: 62 bytes.
     */
    private static byte[] versionFiveBody(byte[] framedV6) {
        int header = Long.BYTES + Integer.BYTES; // checksum, version
        byte[] body = java.util.Arrays.copyOfRange(framedV6, header, framedV6.length);
        assertEquals(0, body[body.length - 1], "the absent ship-local blast centre");
        byte[] trimmed = java.util.Arrays.copyOf(body, body.length - 1);
        int flag = trimmed.length - 62 - 1;
        assertEquals(0, trimmed[flag], "the band flag of a whole-ball request");
        byte[] out = new byte[trimmed.length - 1];
        System.arraycopy(trimmed, 0, out, 0, flag);
        System.arraycopy(trimmed, flag + 1, out, flag, trimmed.length - flag - 1);
        return out;
    }

    @Test
    void versionOneQueuedShotMigratesAsUnknownAttackerRatherThanInventingPermission()
            throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(SHIP.value());
            out.writeLong(7L); // generation
            out.writeLong(2L); // next queue id
            out.writeLong(2L); // next attempt
            out.writeLong(1L); // last accepted
            out.writeLong(0L); // last committed
            out.writeInt(0); // integrity
            out.writeInt(1); // queue
            out.writeLong(1L); // queue id
            out.writeLong(SHIP.value());
            out.writeLong(HANDLE.epoch().value());
            out.writeLong(13L); // frame
            out.writeDouble(10); out.writeDouble(20); out.writeDouble(30); // impact
            out.writeBoolean(false); // incoming
            out.writeInt(25); out.writeInt(400); // energy, frequency
            out.writeInt(DamageKind.RAY.ordinal());
            out.writeInt(0); // v1 EXTERNAL ordinal, now migrated to LEGACY_EXTERNAL
            out.writeInt(0); out.writeInt(12); // radius, range
            out.writeUTF("weapon:legacy");
            out.writeLong(1L); // sequence; v1 ends request here
            out.writeDouble(1.5); out.writeDouble(2.5); out.writeDouble(3.5);
            out.writeBoolean(false); // local incoming
            out.writeBoolean(false); // internal cell
            out.writeLong(1L); // eligible tick
            out.writeInt(0); // attempts
        }
        DamageStateSnapshot migrated = new DamageCodec().decode(DamageCodec.frame(1, body.toByteArray()));
        assertTrue(migrated.queued().get(0).request().provenance().isEmpty());
        assertEquals(DamageIngress.LEGACY_EXTERNAL, migrated.queued().get(0).request().ingress());
    }

    @Test
    void versionThreeShipBackedProvenanceMigratesWithoutChangingItsAttacker() throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(SHIP.value());
            out.writeLong(7L); // generation
            out.writeLong(2L); // next queue id
            out.writeLong(2L); // next attempt
            out.writeLong(1L); // last accepted
            out.writeLong(0L); // last committed
            out.writeInt(0); // integrity
            out.writeInt(1); // queue
            out.writeLong(1L); // queue id
            out.writeLong(SHIP.value());
            out.writeLong(HANDLE.epoch().value());
            out.writeLong(13L); // frame
            writePoint(out, 10, 20, 30); // impact
            writePoint(out, 0, 20, 30); // origin
            out.writeBoolean(false); // incoming
            out.writeInt(25); out.writeInt(400); // energy, frequency
            out.writeInt(DamageKind.RAY.ordinal());
            out.writeInt(DamageIngress.PRIMARY.ordinal());
            out.writeInt(0); out.writeInt(12); // radius, range
            out.writeUTF("weapon:v3");
            out.writeLong(1L); // sequence
            out.writeBoolean(true); // provenance
            out.writeLong(91L); // actor
            out.writeLong(42L); // v3 source ship
            out.writeBoolean(false); // station
            writePoint(out, 1.5, 2.5, 3.5); // local impact
            writePoint(out, 0.5, 2.5, 3.5); // local origin
            out.writeBoolean(false); // local incoming
            out.writeBoolean(false); // internal cell
            out.writeLong(1L); // eligible tick
            out.writeInt(0); // attempts
        }

        DamageStateSnapshot migrated = new DamageCodec().decode(DamageCodec.frame(3, body.toByteArray()));

        assertEquals(Optional.of(new ShipKey(42L)), migrated.queued().get(0).request()
                .provenance().orElseThrow().sourceShip());
        assertEquals(new ActorKey(91L), migrated.queued().get(0).request()
                .provenance().orElseThrow().actor());
    }

    @Test
    void versionFourQueuedBlastMigratesWithImpactCentredRadius() throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(SHIP.value());
            out.writeLong(7L); // generation
            out.writeLong(2L); // next queue id
            out.writeLong(2L); // next attempt
            out.writeLong(1L); // last accepted
            out.writeLong(0L); // last committed
            out.writeInt(0); // integrity
            out.writeInt(1); // queue
            out.writeLong(1L); // queue id
            out.writeLong(SHIP.value());
            out.writeLong(HANDLE.epoch().value());
            out.writeLong(13L); // frame
            writePoint(out, 10, 20, 30); // impact
            writePoint(out, 0, 20, 30); // origin
            out.writeBoolean(false); // incoming
            out.writeInt(64); out.writeInt(400); // energy, frequency
            out.writeInt(DamageKind.BLAST.ordinal());
            out.writeInt(DamageIngress.PRIMARY.ordinal());
            out.writeInt(4); out.writeInt(0); // radius, range
            out.writeUTF("minecraft:explosion");
            out.writeLong(1L); // sequence
            out.writeBoolean(false); // provenance
            writePoint(out, 10, 20, 30); // local impact
            writePoint(out, 0, 20, 30); // local origin
            out.writeBoolean(false); // local incoming
            out.writeBoolean(false); // internal cell
            out.writeLong(1L); // eligible tick
            out.writeInt(0); // attempts
        }

        DamageStateSnapshot migrated = new DamageCodec().decode(DamageCodec.frame(4, body.toByteArray()));

        DamageRequest request = migrated.queued().get(0).request();
        assertEquals(new WorldPoint(10, 20, 30), request.impact());
        assertEquals(new WorldPoint(0, 20, 30), request.origin());
        assertTrue(request.blastCentre().isEmpty());
    }

    @Test
    void corruptTruncatedAndNewerSchemasAreRefusedWithoutDeletingTheFile() {
        DamageCodec codec = new DamageCodec();
        byte[] valid = codec.encode(snapshot());
        valid[valid.length - 1] ^= 0x40;
        assertThrows(CorruptDamageDataException.class, () -> codec.decode(valid));
        assertThrows(CorruptDamageDataException.class, () -> codec.decode(new byte[3]));
        byte[] newer = DamageCodec.frame(DamageCodec.CURRENT_VERSION + 1, new byte[0]);
        assertThrows(UnsupportedDamageSchemaException.class, () -> codec.decode(newer));

        FileDamageStore store = new FileDamageStore(temporary, codec);
        store.save(snapshot());
        Path file = temporary.resolve("ship-41.dat");
        byte[] damaged = java.util.Arrays.copyOf(valid, valid.length);
        try {
            java.nio.file.Files.write(file, damaged);
        } catch (java.io.IOException failed) {
            throw new AssertionError(failed);
        }
        assertThrows(CorruptDamageDataException.class, store::loadAll);
        assertTrue(java.nio.file.Files.exists(file));
    }

    @Test
    void restartRetainsTheHeadUntilOneCommitAndRetainsReplayWatermarksAfterward() {
        DamageRuntimeConfig config = new DamageRuntimeConfig(8, 16, 4, 7, 8, 1, 1_000_000);
        DamageState first = new DamageState(config);
        DamageRequest request = externalRequest(11L);
        first.enqueue(
                request,
                new ModelPoint(1.5, 2.5, 3.5),
                new ModelPoint(0.5, 2.5, 3.5),
                Optional.of(new ModelVector(1, 0, 0)),
                new TickStamp(9_000L)).orElseThrow();
        DamagePersister persister = new DamagePersister(
                new FileDamageStore(temporary, new DamageCodec()));
        persister.saveDirty(first);

        DamageState restarted = new DamageState(config);
        assertEquals(1, persister.loadAll(restarted, new TickStamp(3L)));
        QueuedDamage head = restarted.nextEligible(SHIP, new TickStamp(3L)).orElseThrow();
        assertEquals(request.provenance(), head.request().provenance());
        assertEquals(1, restarted.markAttempt(SHIP, head.id()).attempts());
        DamageHull hull = new DamageHull(HANDLE);
        BlockCell target = new BlockCell(10, 20, 30);
        BlockTypeId stone = new BlockTypeId("minecraft", "stone");
        hull.put(target, stone);
        MaterialCatalog materials = new MaterialCatalog();
        materials.register(stone, new MaterialProfile(
                new MaterialId("voidcraft", "test_stone"), 1, 1, 0, BlockTypeId.AIR));
        DamageConfig damageConfig = DamageConfig.defaults(DamageTier.S);
        ActorKey entitled = request.provenance().orElseThrow().actor();
        DamagePipeline pipeline = new DamagePipeline(
                hull,
                materials,
                damageConfig,
                hit -> hit.provenance().isPresent()
                        && entitled.equals(hit.provenance().orElseThrow().actor())
                        ? ProtectionVerdict.ALLOW : ProtectionVerdict.deny("CLAIM_DENIED"),
                new DamageWorkBudget(damageConfig),
                Optional.empty(),
                restarted);
        pipeline.bindFrame(HANDLE, 13L, new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN,
                WorldPoint.ORIGIN,
                Rotation.IDENTITY,
                1.0));
        pipeline.beginTick(new TickStamp(3L));
        var plan = pipeline.resolve(
                DamageOrigin.SERVER,
                new DamageHit(
                        HANDLE,
                        13L,
                        head.request().impact(),
                        head.request().incoming(),
                        head.request().energy(),
                        0,
                        0,
                        DamageKind.RAY,
                        0,
                        head.request().maxTravelCells(),
                        head.request().causeRef(),
                        restarted.nextAttemptSequence(SHIP),
                        head.request().provenance()))
                .orElseThrow();
        pipeline.commit(DamageOrigin.SERVER, plan, new TickStamp(3L)).orElseThrow();
        restarted.committed(SHIP, head.id());
        assertEquals(BlockTypeId.AIR, hull.typeAt(target));
        persister.saveDirty(restarted);

        DamageState secondRestart = new DamageState(config);
        persister.loadAll(secondRestart);
        assertEquals(0, secondRestart.queuedCount(SHIP));
        assertEquals(
                DamageFaultCode.STALE_SEQUENCE,
                secondRestart.enqueue(
                        request,
                        new ModelPoint(1.5, 2.5, 3.5),
                        new ModelPoint(0.5, 2.5, 3.5),
                        Optional.of(new ModelVector(1, 0, 0)),
                        new TickStamp(10L)).fault().orElseThrow().code());
    }

    @Test
    void restartRebasesPrimaryImmediatelyButKeepsSecondaryOnALaterTick() {
        DamageRuntimeConfig config = new DamageRuntimeConfig(8, 16, 4, 7, 8, 1, 1_000_000);
        DamagePersister persister = new DamagePersister(
                new FileDamageStore(temporary, new DamageCodec()));
        new FileDamageStore(temporary, new DamageCodec()).save(snapshot());

        DamageState restarted = new DamageState(config);
        persister.loadAll(restarted, new TickStamp(50L));
        QueuedDamage primary = restarted.nextEligible(SHIP, new TickStamp(50L)).orElseThrow();
        restarted.discard(SHIP, primary.id());
        assertTrue(restarted.nextEligible(SHIP, new TickStamp(50L)).isEmpty());
        assertEquals(
                DamageIngress.INTERNAL_SECONDARY,
                restarted.nextEligible(SHIP, new TickStamp(51L))
                        .orElseThrow().request().ingress());
    }

    private static DamageStateSnapshot snapshot() {
        DamageRequest primary = externalRequest(11L);
        DamageRequest secondary = new DamageRequest(
                HANDLE,
                13L,
                new WorldPoint(4, 5, 6),
                new WorldPoint(4, 5, 6),
                Optional.empty(),
                64,
                400,
                DamageKind.SECONDARY_BLAST,
                DamageIngress.INTERNAL_SECONDARY,
                3,
                0,
                "weapon:11:secondary:1",
                11L);
        return new DamageStateSnapshot(
                DamageStateSnapshot.SCHEMA_VERSION,
                SHIP,
                17L,
                5L,
                91L,
                11L,
                1L,
                List.of(new DamageIntegrityEntry(
                        new BlockCell(1, 2, 3),
                        new BlockTypeId("minecraft", "stone"),
                        5,
                        2)),
                List.of(
                        new QueuedDamage(
                                2L,
                                primary,
                                new ModelPoint(1.5, 2.5, 3.5),
                                new ModelPoint(0.5, 2.5, 3.5),
                                Optional.of(new ModelVector(1, 0, 0)),
                                Optional.empty(),
                                9L,
                                2),
                        new QueuedDamage(
                                4L,
                                secondary,
                                new ModelPoint(4.5, 5.5, 6.5),
                                new ModelPoint(4.5, 5.5, 6.5),
                                Optional.empty(),
                                Optional.of(new BlockCell(4, 5, 6)),
                                10L,
                                0)));
    }

    private static DamageRequest externalRequest(long sequence) {
        return new DamageRequest(
                HANDLE,
                13L,
                new WorldPoint(10, 20, 30),
                new WorldPoint(0, 20, 30),
                Optional.of(new WorldVector(1, 0, 0)),
                25,
                400,
                DamageKind.RAY,
                DamageIngress.PRIMARY,
                0,
                12,
                "weapon:" + sequence,
                sequence,
                Optional.of(DamageProvenance.station(
                        new ActorKey(91L), new ShipKey(42L), new SessionKey(3L, 1L))));
    }

    private static void writePoint(DataOutputStream out, double x, double y, double z)
            throws IOException {
        out.writeDouble(x);
        out.writeDouble(y);
        out.writeDouble(z);
    }
}
