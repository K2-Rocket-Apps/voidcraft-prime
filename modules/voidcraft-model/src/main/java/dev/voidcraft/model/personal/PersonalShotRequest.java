package dev.voidcraft.model.personal;

import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * One handheld shot the server has already paid for and must now resolve (ADR-0149). Built only by the server from
 * the holder's own item state; nothing in it came from a client but the aim, which the server checked against the
 * player's own rotation.
 *
 * @param shooter the player holding the weapon; the shot cannot strike them
 * @param shooterEntityId the shooter's entity id in its level, for presentation
 * @param provenance who fired: the player's actor, never a source ship (a boarder is judged as a person, not as the
 *     ship they stand in)
 * @param dimension where the shot is fired
 * @param origin the shooter's eye, world space: where the gameplay ray starts
 * @param direction the aim, world space, unit length
 * @param family the weapon family
 * @param setting the setting fired
 * @param shot what the shot carries
 * @param sequence a per-server sequence, for logs and presentation
 */
public record PersonalShotRequest(
        UUID shooter,
        int shooterEntityId,
        Optional<DamageProvenance> provenance,
        DimensionKey dimension,
        WorldPoint origin,
        WorldVector direction,
        PersonalWeaponFamily family,
        PersonalFireSetting setting,
        PersonalShotProfile shot,
        long sequence,
        Optional<AxProfile> ax,
        boolean probe,
        boolean annihilator) {

    public PersonalShotRequest(UUID shooter, int shooterEntityId, Optional<DamageProvenance> provenance,
            DimensionKey dimension, WorldPoint origin, WorldVector direction, PersonalWeaponFamily family,
            PersonalFireSetting setting, PersonalShotProfile shot, long sequence) {
        this(shooter, shooterEntityId, provenance, dimension, origin, direction, family, setting, shot,
                sequence, Optional.empty(), false, false);
    }

    public PersonalShotRequest stress(AxProfile profile, boolean shipOnly) {
        return new PersonalShotRequest(shooter, shooterEntityId, provenance, dimension, origin, direction,
                family, setting, shot, sequence, Optional.of(profile), shipOnly, true);
    }

    public PersonalShotRequest playerAx() {
        return new PersonalShotRequest(shooter, shooterEntityId, provenance, dimension, origin, direction,
                family, setting, shot, sequence, ax, probe, true);
    }

    public PersonalShotRequest {
        Objects.requireNonNull(shooter, "shooter");
        Objects.requireNonNull(ax, "ax");
        if (probe && ax.isEmpty()) {
            throw new IllegalArgumentException("unowned probe");
        }
        Objects.requireNonNull(provenance, "provenance");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(setting, "setting");
        Objects.requireNonNull(shot, "shot");
        provenance.ifPresent(value -> {
            if (value.sourceShip().isPresent()) {
                throw new IllegalArgumentException("a handheld shot names a person, never a source ship");
            }
        });
        double length = Math.sqrt(direction.x() * direction.x() + direction.y() * direction.y()
                + direction.z() * direction.z());
        if (!(Math.abs(length - 1.0) < 1.0e-3)) {
            throw new IllegalArgumentException("direction must be unit length");
        }
    }

    /** @return the far end of the shot's reach, world space */
    public WorldPoint reach() {
        double range = shot.rangeMetres();
        return new WorldPoint(origin.x() + direction.x() * range, origin.y() + direction.y() * range,
                origin.z() + direction.z() * range);
    }
}
