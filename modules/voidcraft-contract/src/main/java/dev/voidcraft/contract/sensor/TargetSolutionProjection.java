package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * What a Tactical console is shown about its own firing solution.
 *
 * <p>Every field is something this observer already holds. The contact is their own token; the
 * subsystem index and class are what their analysis disclosed to them; the tier is on the contact
 * already. What is deliberately absent is everything the server-side {@code TargetSolution} carries
 * and this does not: the target's {@code ShipKey}, the component's identity, the aim point, and the
 * velocity. ADR-0002's module graph is what enforces that rather than this comment — the solution
 * lives in {@code voidcraft-domain}, which the wire codec beside this record cannot name, so there
 * is no path that ships one by accident.
 *
 * <p>{@code staleSubsystem} is a statement about the observer's own knowledge and nothing else: it
 * says their analysis is older than the window an analysis stays useful for. It is deliberately not
 * derived from the target's current state — a flag that flipped when the component was actually
 * repaired or destroyed would be a live per-component feed of exactly the analysis-tier, role-gated
 * data the scan is supposed to make perishable. Age is the observer's own clock, so telling them
 * discloses nothing and makes the quality number beside it explainable.
 *
 * @param contact the observer's opaque handle on the designated contact
 * @param tier the depth of the knowledge behind the solution
 * @param qualityPermille what guidance can do with it, 0 to 1000
 * @param ageTicks how old the observation behind it is, non-negative
 * @param subsystemIndex the designated subsystem, empty for a whole-hull solution
 * @param subsystemClass what that subsystem was disclosed as, empty for a whole-hull solution
 * @param staleSubsystem whether the designated subsystem has changed since the scan that found it
 * @param aim what the seat chose to aim at (plan 3.1); a subsystem aim names the same index
 * @param surveyVersion the observer's own supplementary map version, zero for an unpaged solution
 */
public record TargetSolutionProjection(
        ContactToken contact,
        ScanTier tier,
        int qualityPermille,
        int ageTicks,
        OptionalInt subsystemIndex,
        Optional<SubsystemClass> subsystemClass,
        boolean staleSubsystem,
        dev.voidcraft.model.targeting.AimSpec aim,
        int surveyVersion) {

    public TargetSolutionProjection(ContactToken contact, ScanTier tier, int qualityPermille, int ageTicks,
            OptionalInt subsystemIndex, Optional<SubsystemClass> subsystemClass, boolean staleSubsystem,
            dev.voidcraft.model.targeting.AimSpec aim) {
        this(contact, tier, qualityPermille, ageTicks, subsystemIndex, subsystemClass, staleSubsystem, aim, 0);
    }

    /** A solution built before plan 3.1: aimed at its subsystem, or at the centre. */
    public TargetSolutionProjection(ContactToken contact, ScanTier tier, int qualityPermille, int ageTicks,
            OptionalInt subsystemIndex, Optional<SubsystemClass> subsystemClass, boolean staleSubsystem) {
        this(contact, tier, qualityPermille, ageTicks, subsystemIndex, subsystemClass, staleSubsystem,
                dev.voidcraft.model.targeting.AimSpec.fromLegacy(Objects.requireNonNull(subsystemIndex,
                        "subsystemIndex")));
    }

    public TargetSolutionProjection {
        Objects.requireNonNull(aim, "aim");
        if (surveyVersion < 0 || surveyVersion > 1023 || surveyVersion != 0
                && (tier != ScanTier.DEEP || !(aim instanceof dev.voidcraft.model.targeting.AimSpec.Salvo)
                || subsystemIndex.orElse(-1) < 16 || subsystemIndex.orElse(-1) >= 16 + SubsystemMapProjection.LIMIT)) {
            throw new IllegalArgumentException("invalid supplementary survey slot");
        }
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(subsystemIndex, "subsystemIndex");
        Objects.requireNonNull(subsystemClass, "subsystemClass");
        if (tier == ScanTier.NONE) {
            throw new IllegalArgumentException("a contact with no depth is not a solution");
        }
        if (qualityPermille < 0 || qualityPermille > 1000) {
            throw new IllegalArgumentException(
                    "quality must be 0..1000 permille, got " + qualityPermille);
        }
        if (ageTicks < 0) {
            throw new IllegalArgumentException("age must not be negative, got " + ageTicks);
        }
        if (subsystemIndex.isPresent() != subsystemClass.isPresent()) {
            throw new IllegalArgumentException(
                    "a designated subsystem has both an index and a class, or neither");
        }
        if (subsystemIndex.isPresent() && subsystemIndex.getAsInt() < 0) {
            throw new IllegalArgumentException(
                    "subsystem index must not be negative, got " + subsystemIndex.getAsInt());
        }
        if (aim instanceof dev.voidcraft.model.targeting.AimSpec.Subsystem chosen
                && (subsystemIndex.isEmpty() || subsystemIndex.getAsInt() != chosen.index())) {
            throw new IllegalArgumentException("a subsystem aim solves to that subsystem");
        }
        if (staleSubsystem && subsystemIndex.isEmpty()) {
            throw new IllegalArgumentException("a whole-hull solution has no subsystem to be stale");
        }
    }
}
