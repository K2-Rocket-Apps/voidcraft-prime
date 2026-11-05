package dev.voidcraft.domain.weapon;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.weapon.NullstarCorridor;
import dev.voidcraft.model.weapon.NullstarLedger;
import dev.voidcraft.model.weapon.NullstarTuning;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Mutable per-detonation state owned by {@link NullstarDetonationSystem}; game thread only. */
final class NullstarDetonation {

    enum Phase { PUNCH, SPLASH, CLOSING }

    /** A submitted pulse awaiting its engine outcome. */
    record Pending(boolean volume, int energy) {}

    final ProjectileKey key;
    final ComponentGrade grade;
    final NullstarTuning tuning;
    final DimensionKey dimension;
    final WorldPoint contact;
    final WorldVector forward;
    final WorldVector u;
    final WorldVector v;
    final Optional<ShipHandle> struck;
    final Optional<DamageProvenance> provenance;
    final NullstarLedger ledger;
    final int punch;
    final List<int[]> offsets;
    final Map<Long, Pending> pending = new HashMap<>();
    Phase phase = Phase.PUNCH;
    int nextPulse;
    int splashPulses;
    int lowSpendStreak;
    /** Set when a step faulted: the remainder is booked refused at close. */
    boolean forced;
    long closeAtTick = Long.MIN_VALUE;
    /** False while a reporting wave sink still spends this detonation's pool. */
    boolean waveDone = true;
    /** Safety close if a reporting sink never answers. */
    long waveDeadline = Long.MAX_VALUE;

    NullstarDetonation(
            ProjectileKey key, ComponentGrade grade, int budget, DimensionKey dimension, WorldPoint contact,
            WorldVector forward, Optional<ShipHandle> struck, Optional<DamageProvenance> provenance) {
        this.key = key;
        this.grade = grade;
        this.tuning = NullstarTuning.of(grade);
        this.dimension = dimension;
        this.contact = contact;
        this.forward = forward;
        WorldVector[] basis = NullstarCorridor.basis(forward);
        this.u = basis[0];
        this.v = basis[1];
        this.struck = struck;
        this.provenance = provenance;
        this.ledger = NullstarLedger.open(budget);
        this.punch = NullstarCorridor.punchShare(budget);
        this.offsets = NullstarCorridor.lateralOffsets(tuning);
    }

    String causeRef() {
        return NullstarDetonationSystem.CAUSE_PREFIX + key;
    }
}
