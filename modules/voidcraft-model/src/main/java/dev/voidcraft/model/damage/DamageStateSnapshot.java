package dev.voidcraft.model.damage;

import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;
import java.util.HashSet;
import java.util.Comparator;
import java.util.Set;
import java.util.Optional;

/** Versioned, immutable per-ship damage persistence snapshot. */
public record DamageStateSnapshot(
        int schemaVersion,
        ShipKey ship,
        long generation,
        long nextQueueId,
        long nextAttemptSequence,
        long lastAcceptedSequence,
        long lastCommittedQueueId,
        List<DamageIntegrityEntry> integrity,
        List<QueuedDamage> queued,
        Optional<SupportCut> support) {

    public DamageStateSnapshot(int schemaVersion, ShipKey ship, long generation, long nextQueueId,
            long nextAttemptSequence, long lastAcceptedSequence, long lastCommittedQueueId,
            List<DamageIntegrityEntry> integrity, List<QueuedDamage> queued) {
        this(schemaVersion, ship, generation, nextQueueId, nextAttemptSequence, lastAcceptedSequence,
                lastCommittedQueueId, integrity, queued, Optional.empty());
    }

    public static final int SCHEMA_VERSION = 1;
    public static final int MAX_INTEGRITY_ENTRIES = 1_000_000;

    public DamageStateSnapshot {
        Objects.requireNonNull(support);
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(integrity, "integrity");
        Objects.requireNonNull(queued, "queued");
        if (schemaVersion != SCHEMA_VERSION) {
            throw new IllegalArgumentException("unsupported damage-state schema " + schemaVersion);
        }
        if (generation < 0L || nextQueueId <= 0L || nextAttemptSequence <= 0L
                || lastAcceptedSequence < 0L || lastCommittedQueueId < 0L
                || lastCommittedQueueId >= nextQueueId) {
            throw new IllegalArgumentException("damage-state counters are invalid");
        }
        integrity = List.copyOf(integrity);
        queued = List.copyOf(queued);
        if (integrity.size() > MAX_INTEGRITY_ENTRIES) {
            throw new IllegalArgumentException("too many damage integrity entries");
        }
        Set<dev.voidcraft.model.space.BlockCell> cells = new HashSet<>();
        Comparator<dev.voidcraft.model.space.BlockCell> cellOrder = Comparator
                .comparingInt(dev.voidcraft.model.space.BlockCell::x)
                .thenComparingInt(dev.voidcraft.model.space.BlockCell::y)
                .thenComparingInt(dev.voidcraft.model.space.BlockCell::z);
        dev.voidcraft.model.space.BlockCell previousCell = null;
        for (DamageIntegrityEntry entry : integrity) {
            if (!cells.add(entry.cell())) {
                throw new IllegalArgumentException("duplicate integrity cell " + entry.cell());
            }
            if (previousCell != null && cellOrder.compare(previousCell, entry.cell()) >= 0) {
                throw new IllegalArgumentException("integrity cells are not strictly ordered");
            }
            previousCell = entry.cell();
        }
        long previousQueueId = lastCommittedQueueId;
        for (QueuedDamage entry : queued) {
            if (!entry.request().ship().ship().equals(ship)) {
                throw new IllegalArgumentException("queued damage belongs to another ship");
            }
            if (entry.request().ingress() != DamageIngress.INTERNAL_SECONDARY
                    && entry.request().sequence() > lastAcceptedSequence) {
                throw new IllegalArgumentException(
                        "queued primary damage exceeds the accepted-sequence watermark");
            }
            if (entry.internalCell().isPresent()
                    && !entry.localImpact().containingCell()
                            .equals(entry.internalCell().orElseThrow())) {
                throw new IllegalArgumentException(
                        "queued secondary source does not contain its local impact");
            }
            entry.localImpact().containingCell();
            if (entry.id() <= previousQueueId || entry.id() >= nextQueueId) {
                throw new IllegalArgumentException("queued damage ids are not strictly ordered");
            }
            previousQueueId = entry.id();
        }
    }
}
