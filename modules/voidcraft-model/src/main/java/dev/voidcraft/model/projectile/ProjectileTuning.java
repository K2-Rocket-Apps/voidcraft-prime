package dev.voidcraft.model.projectile;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/** Fixed per-munition-kind balance, looked up by kind, not persisted — mirrors WeaponTuning. */
public record ProjectileTuning(PropulsionSpec propulsion, WarheadSpec warhead, GuidanceMode guidanceMode) {
    public ProjectileTuning {
        Objects.requireNonNull(propulsion, "propulsion");
        Objects.requireNonNull(warhead, "warhead");
        Objects.requireNonNull(guidanceMode, "guidanceMode");
    }

    public static ProjectileTuning torpedoDefaults() {
        return new ProjectileTuning(
                PropulsionSpec.torpedoDefaults(), WarheadSpec.torpedoDefaults(), GuidanceMode.LOCK_FOLLOWING);
    }

    public static ProjectileTuning missileDefaults() {
        return new ProjectileTuning(
                PropulsionSpec.missileDefaults(), WarheadSpec.missileDefaults(), GuidanceMode.LOCK_FOLLOWING);
    }

    /** A heavy torpedo: a torpedo's flight with {@link WarheadSpec#heavyTorpedoDefaults()}. */
    public static ProjectileTuning heavyTorpedoDefaults() {
        return new ProjectileTuning(
                PropulsionSpec.torpedoDefaults(), WarheadSpec.heavyTorpedoDefaults(), GuidanceMode.LOCK_FOLLOWING);
    }

    /**
     * The round a launcher of this class sends for this munition: a capital launcher's torpedo is
     * the heavy torpedo, and every other combination is the munition's standard round.
     *
     * @param kind the munition being launched
     * @param launcherGrade the launching mount's class
     * @return the round's tuning
     */
    public static ProjectileTuning launchedBy(MunitionKind kind, ComponentGrade launcherGrade) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(launcherGrade, "launcherGrade");
        if (kind == MunitionKind.TORPEDO && launcherGrade == ComponentGrade.CAPITAL) {
            return heavyTorpedoDefaults();
        }
        return switch (kind) {
            case TORPEDO -> torpedoDefaults();
            case MISSILE -> missileDefaults();
        };
    }
}
