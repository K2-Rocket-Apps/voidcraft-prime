package dev.voidcraft.model.projectile;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.weapon.NullstarTuning;
import java.util.Objects;
import java.util.Optional;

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
            case NULLSTAR -> nullstar(launcherGrade);
        };
    }

    /**
     * A ship-locked Nullstar warhead of one class (design spec section 6.5): the class's locked
     * shot EU as a single-cell contact warhead armed after 20 ticks (or {@link
     * WarheadSpec#CLEAR_ARM_METRES}), flying lock-following at the class's turn rate.
     *
     * <p>Speeds are whole metres per tick because {@link PropulsionSpec} is integral: the spec's
     * 3.0 / 2.25 / 1.5 m/tick round half-up to 3 / 2 / 2. The warhead's {@code blastRadiusCells}
     * of 1 is a placeholder the record requires; a Nullstar never submits a BLAST request of its
     * own, it hands its budget to {@code NullstarContactHook} instead.
     *
     * @param grade the launching mount's class
     * @return that class's guided round
     */
    public static ProjectileTuning nullstar(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        PropulsionSpec propulsion = switch (grade) {
            case LIGHT -> new PropulsionSpec(3, 1, 6_000, 256);
            case STANDARD -> new PropulsionSpec(2, 1, 4_000, 384);
            case CAPITAL -> new PropulsionSpec(2, 1, 2_500, 576);
        };
        int budget = NullstarTuning.of(grade).budget();
        return new ProjectileTuning(
                propulsion, new WarheadSpec(budget, 1, FuseKind.CONTACT, 0, 20), GuidanceMode.LOCK_FOLLOWING);
    }

    /**
     * The same round fired at a world point with no ship lock: identical flight and warhead,
     * {@link GuidanceMode#UNGUIDED}.
     *
     * @param grade the launching mount's class
     * @return that class's unguided round
     */
    public static ProjectileTuning nullstarUnguided(ComponentGrade grade) {
        ProjectileTuning locked = nullstar(grade);
        return new ProjectileTuning(locked.propulsion(), locked.warhead(), GuidanceMode.UNGUIDED);
    }

    /**
     * Which Nullstar class a live round's tuning belongs to, if it is one. {@link ProjectileState}
     * carries its tuning but not its munition kind, so this is how the projectile system recognises
     * a Nullstar at contact without widening that record: the propulsion and warhead pair is unique
     * per class, and the guidance mode is ignored so a ground-fired round matches too.
     *
     * @param tuning a live round's tuning
     * @return its Nullstar class, or empty for every other munition
     */
    public static Optional<ComponentGrade> nullstarGrade(ProjectileTuning tuning) {
        Objects.requireNonNull(tuning, "tuning");
        for (ComponentGrade grade : ComponentGrade.values()) {
            ProjectileTuning candidate = nullstar(grade);
            if (candidate.propulsion().equals(tuning.propulsion()) && candidate.warhead().equals(tuning.warhead())) {
                return Optional.of(grade);
            }
        }
        return Optional.empty();
    }
}
