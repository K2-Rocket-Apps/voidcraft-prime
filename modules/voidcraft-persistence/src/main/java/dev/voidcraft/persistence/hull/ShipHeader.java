package dev.voidcraft.persistence.hull;

import dev.voidcraft.model.hull.CellBox;
import dev.voidcraft.model.hull.HullPose;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.hull.ShipNumberBlock;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.persistence.identity.ShipIdentityRecord;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;

/** The ship index can read this record without opening any section or gameplay part. */
public record ShipHeader(int dataVersion, ShipId id, long number, ShipKey key, String name, HullPose pose,
        CellBox extent, long highestComponent, List<UUID> aboard, long owner, long save, int incarnation,
        int hullVersion, String vessel, long lastMove, Optional<Transfer> transfer, OptionalLong originalNumber,
        Optional<String> design, String feel, String build, long worldTime, double massHint, ModelPoint centreHint) {

    public enum Stage {
        LEAVING, ARRIVING
    }

    public record Transfer(Stage stage, UUID id) {
        public Transfer {
            Objects.requireNonNull(stage);
            Objects.requireNonNull(id);
        }
    }

    public ShipHeader {
        Objects.requireNonNull(id);
        Objects.requireNonNull(key);
        Objects.requireNonNull(name);
        Objects.requireNonNull(pose);
        Objects.requireNonNull(extent);
        Objects.requireNonNull(vessel);
        Objects.requireNonNull(transfer);
        Objects.requireNonNull(originalNumber);
        Objects.requireNonNull(design);
        Objects.requireNonNull(centreHint);
        if (number <= 0 || number >= ShipNumberBlock.LIMIT || key.value() >= ShipNumberBlock.LIMIT
                || dataVersion < 0 || highestComponent < 0 || owner < 0 || save < 0 || incarnation < 0
                || hullVersion < 0 || lastMove < 0 || worldTime < 0 || !Double.isFinite(massHint) || massHint <= 0
                || feel.isBlank() || build.isBlank() || design.filter(String::isBlank).isPresent()) {
            throw new IllegalArgumentException("invalid ship header for " + id);
        }
        if (extent.maxX() - extent.minX() >= 4096 || extent.maxZ() - extent.minZ() >= 4096) {
            throw new IllegalArgumentException("hull exceeds the horizontal section range");
        }
        var people = List.copyOf(aboard);
        aboard = people.stream().sorted().distinct().toList();
        if (people.size() != aboard.size()) {
            throw new IllegalArgumentException("a player is listed on the ship twice");
        }
    }

    /** A later save, even by a new owner, cannot rewind an independent ship counter. */
    boolean rewinds(ShipHeader earlier) {
        return owner < earlier.owner || save < earlier.save || incarnation < earlier.incarnation
                || hullVersion < earlier.hullVersion || lastMove < earlier.lastMove;
    }

    public ShipIdentityRecord binding() {
        return new ShipIdentityRecord(key, number, pose.region().world());
    }

    public boolean arriving() {
        return transfer.map(move -> move.stage() == Stage.ARRIVING).orElse(false);
    }
}
