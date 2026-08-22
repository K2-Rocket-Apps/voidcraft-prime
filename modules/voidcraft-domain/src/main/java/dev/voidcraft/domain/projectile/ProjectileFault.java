package dev.voidcraft.domain.projectile;

import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * A recoverable projectile-registry failure.
 *
 * <p>Fixed-shape, mirroring {@code dev.voidcraft.model.component.ComponentFault}: a code and the
 * identities the call was about. There is no free-text detail field.
 *
 * @param code what went wrong
 * @param projectile the projectile it went wrong for, empty when the call named none
 * @param ship the owning ship it went wrong for, empty when the call did not know or name one
 */
public record ProjectileFault(
        ProjectileFaultCode code, Optional<ProjectileKey> projectile, Optional<ShipKey> ship) {

    public ProjectileFault {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(projectile, "projectile");
        Objects.requireNonNull(ship, "ship");
    }

    /**
     * A fault about a particular projectile owned by a particular ship.
     *
     * @param code what went wrong
     * @param projectile the projectile
     * @param ship the owning ship
     * @return the fault
     */
    public static ProjectileFault of(ProjectileFaultCode code, ProjectileKey projectile, ShipKey ship) {
        return new ProjectileFault(code, Optional.of(projectile), Optional.of(ship));
    }

    /**
     * A fault about a particular projectile whose owning ship the call did not name.
     *
     * @param code what went wrong
     * @param projectile the projectile
     * @return the fault
     */
    public static ProjectileFault of(ProjectileFaultCode code, ProjectileKey projectile) {
        return new ProjectileFault(code, Optional.of(projectile), Optional.empty());
    }

    /**
     * A fault about no particular identity, such as a registry at capacity or a spatial query that
     * named no single projectile.
     *
     * @param code what went wrong
     * @return the fault
     */
    public static ProjectileFault of(ProjectileFaultCode code) {
        return new ProjectileFault(code, Optional.empty(), Optional.empty());
    }

    /**
     * How this fault must be handled, taken from its code so the two can never disagree.
     *
     * @return the declared class
     */
    public FaultClass faultClass() {
        return code.faultClass();
    }
}
