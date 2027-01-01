package dev.voidcraft.model.projectile;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * One live projectile's authoritative state: world-space, not ship-local, because a flying
 * munition is not attached to any one ship's component registry.
 *
 * @param key stable identity
 * @param ownerShip the ship whose launcher fired this
 * @param sourceLauncher the launcher component that fired this, for attribution/diagnostics
 * @param tuning fixed propulsion/warhead/guidance-mode for this round
 * @param target the designated target, empty for an unguided round
 * @param position current world position
 * @param velocity current world velocity, metres/tick
 * @param travelledMetres cumulative distance travelled, for range/fuse checks
 * @param lastQuality the most recent LockQualityView's quality; NONE before the first guidance tick
 * @param phase lifecycle phase
 * @param spawnedAt the tick this projectile was created
 * @param sequence the originating launch command's sequence; the eventual DamageRequest carries a
 *     sequence the damage pipeline mints instead (ADR-0055 D5)
 * @param provenance who fired the shot, when known
 * @param guidanceAim the selected target-local point, empty for a centre or unguided round
 */
public record ProjectileState(
        ProjectileKey key,
        ShipKey ownerShip,
        ComponentKey sourceLauncher,
        ProjectileTuning tuning,
        Optional<TargetRef> target,
        WorldPoint position,
        WorldVector velocity,
        int travelledMetres,
        LockQuality lastQuality,
        ProjectilePhase phase,
        TickStamp spawnedAt,
        long sequence,
        Optional<DamageProvenance> provenance,
        Optional<ProjectileAim> guidanceAim) {

    public ProjectileState {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(ownerShip, "ownerShip");
        Objects.requireNonNull(sourceLauncher, "sourceLauncher");
        Objects.requireNonNull(tuning, "tuning");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(lastQuality, "lastQuality");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(spawnedAt, "spawnedAt");
        Objects.requireNonNull(provenance, "provenance");
        Objects.requireNonNull(guidanceAim, "guidanceAim");
        if (guidanceAim.isPresent() && target.isEmpty()) {
            throw new IllegalArgumentException("a chosen aim requires a target");
        }
        if (travelledMetres < 0) {
            throw new IllegalArgumentException("travelledMetres must not be negative");
        }
        if (sequence <= 0L) {
            throw new IllegalArgumentException("sequence must be positive");
        }
        if (tuning.guidanceMode() == GuidanceMode.UNGUIDED && target.isPresent()) {
            throw new IllegalArgumentException("an unguided round must not carry a target");
        }
    }

    /** Rounds with no chosen aim retain centre guidance. */
    public ProjectileState(
            ProjectileKey key, ShipKey ownerShip, ComponentKey sourceLauncher,
            ProjectileTuning tuning, Optional<TargetRef> target, WorldPoint position,
            WorldVector velocity, int travelledMetres, LockQuality lastQuality,
            ProjectilePhase phase, TickStamp spawnedAt, long sequence, Optional<DamageProvenance> provenance) {
        this(key, ownerShip, sourceLauncher, tuning, target, position, velocity,
                travelledMetres, lastQuality, phase, spawnedAt, sequence, provenance, Optional.empty());
    }

    /** Earlier test fixtures have no resolved attacker and stay unclassifiable. */
    public ProjectileState(
            ProjectileKey key, ShipKey ownerShip, ComponentKey sourceLauncher,
            ProjectileTuning tuning, Optional<TargetRef> target, WorldPoint position,
            WorldVector velocity, int travelledMetres, LockQuality lastQuality,
            ProjectilePhase phase, TickStamp spawnedAt, long sequence) {
        this(key, ownerShip, sourceLauncher, tuning, target, position, velocity,
                travelledMetres, lastQuality, phase, spawnedAt, sequence, Optional.empty());
    }

    public ProjectileState withMotion(WorldPoint newPosition, WorldVector newVelocity, int newTravelledMetres) {
        return new ProjectileState(key, ownerShip, sourceLauncher, tuning, target,
                newPosition, newVelocity, newTravelledMetres, lastQuality, phase, spawnedAt,
                sequence, provenance, guidanceAim);
    }

    public ProjectileState withQuality(LockQuality quality) {
        return new ProjectileState(key, ownerShip, sourceLauncher, tuning, target,
                position, velocity, travelledMetres, quality, phase, spawnedAt, sequence, provenance, guidanceAim);
    }

    public ProjectileState withPhase(ProjectilePhase newPhase) {
        return new ProjectileState(key, ownerShip, sourceLauncher, tuning, target,
                position, velocity, travelledMetres, lastQuality, newPhase, spawnedAt,
                sequence, provenance, guidanceAim);
    }
}
