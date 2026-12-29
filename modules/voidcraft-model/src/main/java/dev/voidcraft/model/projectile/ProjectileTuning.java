package dev.voidcraft.model.projectile;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.weapon.FlakTuning;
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

    /** A siege torpedo (ADR-0174): what a supercapital launcher fires. */
    public static ProjectileTuning siegeTorpedoDefaults() {
        return new ProjectileTuning(PropulsionSpec.siegeTorpedoDefaults(), WarheadSpec.siegeTorpedoDefaults(),
                GuidanceMode.LOCK_FOLLOWING);
    }

    /** A strategic torpedo (ADR-0174): what a strategic launcher fires. */
    public static ProjectileTuning strategicTorpedoDefaults() {
        return new ProjectileTuning(PropulsionSpec.strategicTorpedoDefaults(),
                WarheadSpec.strategicTorpedoDefaults(), GuidanceMode.LOCK_FOLLOWING);
    }

    /**
     * The round a launcher of this class sends for this munition: a capital launcher's torpedo is
     * the heavy torpedo, a supercapital's the siege torpedo and a strategic's the strategic torpedo
     * (ADR-0174), and every other combination is the munition's standard round.
     *
     * @param kind the munition being launched
     * @param launcherGrade the launching mount's class
     * @return the round's tuning
     */
    public static ProjectileTuning launchedBy(MunitionKind kind, ComponentGrade launcherGrade) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(launcherGrade, "launcherGrade");
        if (kind == MunitionKind.TORPEDO) {
            switch (launcherGrade) {
                case CAPITAL -> {
                    return heavyTorpedoDefaults();
                }
                case SUPERCAPITAL -> {
                    return siegeTorpedoDefaults();
                }
                case STRATEGIC -> {
                    return strategicTorpedoDefaults();
                }
                case LIGHT, STANDARD -> {
                    // the munition's standard round, below
                }
            }
        }
        return switch (kind) {
            case TORPEDO -> torpedoDefaults();
            case MISSILE -> missileDefaults();
            case NULLSTAR -> nullstar(launcherGrade);
            case FLAK -> flak(launcherGrade, FlakTuning.of(launcherGrade).maxRangeMetres());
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
            case CAPITAL -> new PropulsionSpec(2, 1, 3_000, 480);
            case SUPERCAPITAL -> new PropulsionSpec(2, 1, 2_700, 528);
            // The 250,000 round's flight, inherited whole from the capital round it was before ADR-0174.
            case STRATEGIC -> new PropulsionSpec(2, 1, 2_500, 576);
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

    /**
     * Which munition a live round is, from its tuning alone: {@link ProjectileState} carries no munition kind
     * (see {@link #nullstarGrade}). A Nullstar is recognised by its class's flight and warhead, and every other
     * round by its fuse, which is unique to its family: a flak shell's is {@link FuseKind#TIMED}, a missile's
     * {@link FuseKind#PROXIMITY}, and every torpedo's {@link FuseKind#CONTACT}.
     *
     * <p>Presentation provenance (ADR-0063's 2026-12-28 amendment: which weapon a shield hit was); nothing that
     * decides an outcome reads it.
     *
     * @param tuning a live round's tuning
     * @return its munition
     */
    public static MunitionKind munitionOf(ProjectileTuning tuning) {
        Objects.requireNonNull(tuning, "tuning");
        if (nullstarGrade(tuning).isPresent()) {
            return MunitionKind.NULLSTAR;
        }
        return switch (tuning.warhead().fuseKind()) {
            case TIMED -> MunitionKind.FLAK;
            case PROXIMITY -> MunitionKind.MISSILE;
            case CONTACT -> MunitionKind.TORPEDO;
        };
    }

    /**
     * A flak shell of one class with its fuse set (Issue #716): unguided, at the class's constant
     * muzzle speed, with a {@link FuseKind#TIMED} warhead whose energy and burst radius are the
     * class's. The fuse is carried as the round's range budget: the shell bursts where it has flown
     * {@code fuseMetres} unless contact or proximity bursts it first, so {@link FuseKind#TIMED} is a
     * real fuse rather than an enum value. The proximity radius rides the warhead for the projectile
     * system's own hull-proximity test.
     *
     * @param grade the firing mount's class
     * @param fuseMetres the server-set fuse distance, clamped to the class's arming and maximum range
     * @return the shell's tuning
     */
    public static ProjectileTuning flak(ComponentGrade grade, int fuseMetres) {
        FlakTuning flak = FlakTuning.of(Objects.requireNonNull(grade, "grade"));
        int fuse = flak.fuseMetres(fuseMetres);
        // Acceleration and turn rate are placeholders the record requires: the shell leaves the
        // barrel at full speed and an UNGUIDED round is never steered.
        PropulsionSpec propulsion = new PropulsionSpec(flak.muzzleSpeedMetresPerTick(), 1, 1, fuse);
        WarheadSpec warhead = new WarheadSpec(flak.shellEnergy(), flak.burstRadiusCells(), FuseKind.TIMED,
                flak.proximityRadiusMetres(), FlakTuning.ARM_DELAY_TICKS);
        return new ProjectileTuning(propulsion, warhead, GuidanceMode.UNGUIDED);
    }

    /**
     * Which flak class a live round belongs to, if it is a flak shell: the warhead (energy, radius,
     * TIMED fuse, proximity, arming) and the shell's speed are unique per class, and the range — the
     * shell's own fuse — is ignored.
     *
     * @param tuning a live round's tuning
     * @return its flak class, or empty for every other munition
     */
    public static Optional<ComponentGrade> flakGrade(ProjectileTuning tuning) {
        Objects.requireNonNull(tuning, "tuning");
        if (tuning.warhead().fuseKind() != FuseKind.TIMED || tuning.guidanceMode() != GuidanceMode.UNGUIDED) {
            return Optional.empty();
        }
        for (ComponentGrade grade : ComponentGrade.values()) {
            ProjectileTuning candidate = flak(grade, FlakTuning.of(grade).maxRangeMetres());
            if (candidate.warhead().equals(tuning.warhead())
                    && candidate.propulsion().maxSpeedMetresPerTick() == tuning.propulsion().maxSpeedMetresPerTick()) {
                return Optional.of(grade);
            }
        }
        return Optional.empty();
    }
}
