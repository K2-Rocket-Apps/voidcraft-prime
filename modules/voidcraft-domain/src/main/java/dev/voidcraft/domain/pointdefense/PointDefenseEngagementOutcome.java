package dev.voidcraft.domain.pointdefense;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.pointdefense.InterceptOutcome;
import dev.voidcraft.model.projectile.ProjectileKey;
import java.util.Objects;
import java.util.Optional;

/**
 * One point-defense mount's engagement result for one tick of {@link PointDefenseSystem#engage}.
 *
 * <p><b>Design note (an open decision this task's brief deliberately surfaced):</b> {@code outcome}
 * is an {@link Optional}, not a bare {@link InterceptOutcome}. An actual engagement — spending
 * heat/cooldown/power and drawing a HIT/MISS — only happened when {@code engaged} is present; when
 * it is empty, either no qualifying threat existed this tick, or one existed but this mount could
 * not act on it (insufficient delivered power, still on cooldown, or overheated). A bare {@code
 * InterceptOutcome} would force one of two bad choices in that second case: invent a meaningless
 * third enum value, or reuse {@code MISS} to mean both "fired and missed" and "never fired at all" —
 * exactly the ambiguity distinguishing {@code engaged} from a plain boolean already exists to avoid.
 * The compact constructor below enforces that the two optionals always agree.
 *
 * @param mount the point-defense mount this outcome is for
 * @param engaged the projectile actually engaged this tick, empty when nothing was engaged
 * @param outcome the intercept result; present if and only if {@code engaged} is present
 */
public record PointDefenseEngagementOutcome(
        ComponentKey mount, Optional<ProjectileKey> engaged, Optional<InterceptOutcome> outcome) {

    public PointDefenseEngagementOutcome {
        Objects.requireNonNull(mount, "mount");
        Objects.requireNonNull(engaged, "engaged");
        Objects.requireNonNull(outcome, "outcome");
        if (engaged.isPresent() != outcome.isPresent()) {
            throw new IllegalArgumentException(
                    "engaged and outcome must agree on whether an engagement occurred");
        }
    }
}
