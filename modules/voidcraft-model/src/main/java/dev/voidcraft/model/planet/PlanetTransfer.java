package dev.voidcraft.model.planet;

import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.planet.PlanetFrames.SurfaceMotion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Immutable evidence and identity for the single-flight Issue #39 prototype, without live engine objects. */
public final class PlanetTransfer {
    public static final int MAX_BUNDLE_BYTES = 1 << 20;
    public static final int MAX_RECEIPTS = 4_096;
    public static final long RECEIPT_AGE_MILLIS = 7L * 86_400_000;
    /** Every passenger a crossing carries: players and other entities aboard (Issue #41, ADR-0170 D4). */
    public static final int MAX_PASSENGERS = 64;
    /** Of those, players. */
    public static final int MAX_PLAYERS = 16;
    public static final int MAX_CHECKPOINTS = 32;
    /**
     * The largest hull a crossing moves: an Endeavour-class ship (Endeavour, Endeavour 2 and Endeavour 3 are 2,374
     * blocks in at most 12 occupied shipyard columns) with room for her crew to build on her. ADR-0170 Amendment 1
     * raised it from #39's 512 blocks in four columns after the move and the scoped save were measured live on all
     * three; escorts and capital hulls (the Strake's ~10,000 blocks and up) are still refused {@code HULL_LIMIT}.
     * Raising it only widens what a journal may hold, so every earlier journal still reads.
     */
    public static final int MAX_HULL_BLOCKS = 4_096;
    /** Occupied 16-by-16 shipyard columns: the Endeavour's 27-by-48 footprint straddles at most 3 by 4. */
    public static final int MAX_COLUMNS = 16;

    private PlanetTransfer() { }

    public enum Direction { DESCEND, ASCEND }
    public enum Outcome { SOURCE, DESTINATION, CANCELLED, QUARANTINED }
    public enum Fault {
        NONE, CAPACITY, CONFLICT, EXPIRED, UNKNOWN, UNREADABLE, UNSUPPORTED_SCHEMA,
        DURABILITY_UNAVAILABLE, TIMEOUT, CLOSED, SEQUENCE_EXHAUSTED, UNRESOLVED
    }
    public enum Stage {
        ADMITTED, PREPARING, FENCED, CHECKPOINTING, INTENT_DURABLE, INVOKING,
        RECONCILING, DESTINATION_READY, TERMINAL, QUARANTINED
    }
    /**
     * PLAYER, MOB and ITEM stand in the world aboard the hull; SHIPYARD stands in her shipyard cells (an item frame,
     * an armour stand, a command seat's seat entity) and keeps those coordinates in the destination dimension.
     * Ordinals are journal order (append only).
     */
    public enum PassengerKind { PLAYER, MOB, ITEM, SHIPYARD }

    /** Journal identity prevents a sequence from another world's journal being mistaken for a local retry. */
    public record Id(UUID journal, long sequence) {
        public Id {
            Objects.requireNonNull(journal, "journal");
            if (sequence <= 0) { throw new IllegalArgumentException("transfer sequence must be positive"); }
        }
    }

    /** Owned immutable bytes: both ingress and egress copy, and equality compares content. */
    public static final class Bytes {
        private final byte[] bytes;

        public Bytes(byte[] bytes) {
            this.bytes = Objects.requireNonNull(bytes, "bytes").clone();
        }

        public int size() { return bytes.length; }
        public byte[] copy() { return bytes.clone(); }

        @Override public boolean equals(Object other) {
            return other instanceof Bytes value && Arrays.equals(bytes, value.bytes);
        }

        @Override public int hashCode() { return Arrays.hashCode(bytes); }
        @Override public String toString() { return "owned bytes[" + bytes.length + "]"; }
    }

    /** The exact immutable input; a repeated identity must carry the same input, including the sampled body tick. */
    public record Request(Id id, ShipHandle expected, String adapterBinding, PlanetBinding binding, Direction direction,
            Motion source, Motion destination, SurfaceMotion relative, long bodyTick) {
        public Request {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(expected, "expected");
            Objects.requireNonNull(binding, "binding");
            Objects.requireNonNull(direction, "direction");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(destination, "destination");
            Objects.requireNonNull(relative, "relative");
            boundedName(adapterBinding);
            binding.requireAddress(relative.address());
            if (expected.ship().reserved() || !source.frame().isUnitScale() || !destination.frame().isUnitScale()
                    || !source.frame().modelAnchor().equals(destination.frame().modelAnchor())
                    || !relative.modelAnchor().equals(source.frame().modelAnchor())
                    || source.frame().dimension().equals(destination.frame().dimension())) {
                throw new IllegalArgumentException("invalid ship identity, scale, anchor or transfer dimensions");
            }
            if (direction == Direction.DESCEND && !destination.frame().dimension().equals(binding.surface())
                    || direction == Direction.ASCEND && !source.frame().dimension().equals(binding.surface())) {
                throw new IllegalArgumentException("transfer does not connect the bound surface");
            }
        }
    }

    /** Local placement and optional seat identity; inventory remains owned by the one authoritative entity. */
    public record Passenger(UUID id, PassengerKind kind, ModelPoint localPosition, Optional<String> seat) {
        public Passenger {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(localPosition, "localPosition");
            Objects.requireNonNull(seat, "seat").ifPresent(PlanetTransfer::boundedName);
        }
    }

    /** Scoped participant state and the generation/provenance against which restoration is checked. No cargo copy. */
    public record Checkpoint(String participant, long generation, String provenance, Bytes payload) {
        public Checkpoint {
            boundedName(participant);
            boundedName(provenance);
            Objects.requireNonNull(payload, "payload");
            if (generation < 0 || payload.size() > MAX_BUNDLE_BYTES) {
                throw new IllegalArgumentException("invalid checkpoint generation or size");
            }
        }
    }

    public record Manifest(Request request, String requestFingerprint, ShipHandle fenced, int hullBlocks,
            int occupiedColumns, String hullFingerprint, List<Passenger> passengers, List<Checkpoint> checkpoints) {
        public Manifest {
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(fenced, "fenced");
            digest(requestFingerprint);
            digest(hullFingerprint);
            passengers = List.copyOf(passengers);
            checkpoints = List.copyOf(checkpoints);
            if (!fenced.ship().equals(request.expected().ship())
                    || fenced.epoch().value() < request.expected().epoch().value()
                    || hullBlocks < 1 || hullBlocks > MAX_HULL_BLOCKS || occupiedColumns < 1
                    || occupiedColumns > MAX_COLUMNS || passengers.size() > MAX_PASSENGERS
                    || checkpoints.size() > MAX_CHECKPOINTS) {
                throw new IllegalArgumentException("manifest identity or prototype capacity exceeded");
            }
            HashSet<UUID> ids = new HashSet<>();
            for (Passenger passenger : passengers) {
                if (!ids.add(passenger.id())) { throw new IllegalArgumentException("duplicate passenger UUID"); }
            }
            if (passengers.stream().filter(p -> p.kind() == PassengerKind.PLAYER).count() > MAX_PLAYERS) {
                throw new IllegalArgumentException("more than " + MAX_PLAYERS + " players in one manifest");
            }
            HashSet<String> participants = new HashSet<>();
            long bytes = 0;
            for (Checkpoint checkpoint : checkpoints) {
                if (!participants.add(checkpoint.participant())) {
                    throw new IllegalArgumentException("duplicate checkpoint participant");
                }
                bytes += checkpoint.payload().size();
            }
            if (bytes > MAX_BUNDLE_BYTES) { throw new IllegalArgumentException("checkpoint bundle exceeds 1 MiB"); }
        }
    }

    /** A terminal gameplay stage does not clear storagePending. Only independently verified storage can do that. */
    public record Record(Manifest manifest, Stage stage, boolean storagePending, long updatedAtMillis) {
        public Record {
            Objects.requireNonNull(manifest, "manifest");
            Objects.requireNonNull(stage, "stage");
            if (updatedAtMillis < 0) { throw new IllegalArgumentException("negative record timestamp"); }
        }
    }

    public record Receipt(Id id, String requestFingerprint, Outcome outcome, long terminalAtMillis) {
        public Receipt {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(outcome, "outcome");
            digest(requestFingerprint);
            if (terminalAtMillis < 0) { throw new IllegalArgumentException("negative receipt timestamp"); }
        }
    }

    public record Replay(Fault fault, Optional<Receipt> receipt, Optional<Record> active) { }

    /**
     * A candidate generation is not usable until the journal acknowledges it. The active slot retains unresolved
     * storage obligations without expiry; it must be discharged before another transfer may be allocated.
     */
    public record JournalState(UUID journal, long generation, long allocatedThrough, long expiredThrough,
            long clockMillis, Optional<Record> active, List<Receipt> receipts) {
        public JournalState {
            Objects.requireNonNull(journal, "journal");
            Objects.requireNonNull(active, "active");
            receipts = List.copyOf(receipts);
            if (generation < 0 || allocatedThrough < 0 || expiredThrough < 0 || expiredThrough > allocatedThrough
                    || clockMillis < 0 || receipts.size() > MAX_RECEIPTS) {
                throw new IllegalArgumentException("invalid journal counters or receipt capacity");
            }
            long last = 0;
            for (Receipt receipt : receipts) {
                requireId(journal, allocatedThrough, receipt.id());
                if (receipt.id().sequence() <= last || receipt.terminalAtMillis() > clockMillis) {
                    throw new IllegalArgumentException("receipts must be ordered, unique and no newer than the clock");
                }
                last = receipt.id().sequence();
            }
            if (active.isPresent()) {
                Record record = active.orElseThrow();
                requireId(journal, allocatedThrough, record.manifest().request().id());
                if (record.updatedAtMillis() > clockMillis) {
                    throw new IllegalArgumentException("record newer than journal clock");
                }
            }
        }

        public static JournalState empty(UUID journal) {
            return new JournalState(journal, 0, 0, 0, 0, Optional.empty(), List.of());
        }

        /** Candidate allocation only. A coordinator returns its ID after durable acknowledgement, never before. */
        public JournalState allocate() {
            if (allocatedThrough == Long.MAX_VALUE || generation == Long.MAX_VALUE) {
                throw new IllegalStateException("SEQUENCE_EXHAUSTED");
            }
            if (active.isPresent()) { throw new IllegalStateException("UNRESOLVED"); }
            if (receipts.size() >= MAX_RECEIPTS) { throw new IllegalStateException("CAPACITY"); }
            return new JournalState(journal, generation + 1, allocatedThrough + 1, expiredThrough,
                    clockMillis, active, receipts);
        }

        /** First compaction generation: advance the watermark, keeping receipts until this generation is durable. */
        public JournalState markExpired(long wallMillis, int keepAtMost) {
            if (wallMillis < 0 || keepAtMost < 0 || keepAtMost > MAX_RECEIPTS) {
                throw new IllegalArgumentException("invalid compaction clock or count");
            }
            long now = Math.max(clockMillis, wallMillis);
            long watermark = expiredThrough;
            int excess = Math.max(0, receipts.size() - keepAtMost);
            for (int index = 0; index < receipts.size(); index++) {
                Receipt receipt = receipts.get(index);
                long sequence = receipt.id().sequence();
                if (active.isPresent() && sequence >= active.orElseThrow().manifest().request().id().sequence()) {
                    break; // Never expire an unresolved ownership obligation, even when gameplay has a receipt.
                }
                if (index < excess || now - receipt.terminalAtMillis() >= RECEIPT_AGE_MILLIS) {
                    watermark = Math.max(watermark, sequence);
                } else {
                    break; // Expire a prefix only; later identities cannot hide an earlier retained receipt.
                }
            }
            return new JournalState(journal, Math.addExact(generation, 1), allocatedThrough, watermark,
                    now, active, receipts);
        }

        /** Second compaction generation. The journal checks that this watermark was already durably acknowledged. */
        public JournalState pruneExpired() {
            return new JournalState(journal, Math.addExact(generation, 1), allocatedThrough, expiredThrough,
                    clockMillis, active,
                    receipts.stream().filter(receipt -> receipt.id().sequence() > expiredThrough).toList());
        }

        public Replay replay(Id id, String fingerprint) {
            digest(fingerprint);
            if (!journal.equals(id.journal())) { return replayFault(Fault.CONFLICT); }
            if (active.isPresent() && active.orElseThrow().manifest().request().id().equals(id)) {
                Record record = active.orElseThrow();
                return record.manifest().requestFingerprint().equals(fingerprint)
                        ? new Replay(Fault.NONE, Optional.empty(), active) : replayFault(Fault.CONFLICT);
            }
            for (Receipt receipt : receipts) {
                if (receipt.id().equals(id)) {
                    if (!receipt.requestFingerprint().equals(fingerprint)) { return replayFault(Fault.CONFLICT); }
                    return new Replay(Fault.NONE, Optional.of(receipt), Optional.empty());
                }
            }
            return replayFault(id.sequence() <= expiredThrough ? Fault.EXPIRED : Fault.UNKNOWN);
        }
    }

    private static Replay replayFault(Fault fault) {
        return new Replay(fault, Optional.empty(), Optional.empty());
    }

    private static void requireId(UUID journal, long allocated, Id id) {
        if (!journal.equals(id.journal()) || id.sequence() > allocated) {
            throw new IllegalArgumentException("record uses a foreign or unallocated transfer identity");
        }
    }

    private static void digest(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("fingerprint must be a lowercase SHA-256 digest");
        }
    }

    private static void boundedName(String name) {
        if (name == null || name.isBlank() || name.length() > 256) {
            throw new IllegalArgumentException("empty or oversized provenance name");
        }
    }
}
