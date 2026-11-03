package dev.voidcraft.domain.hullfield;

import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * A hull field's share of one hit, planned in P7 against the field's committed state and applied in P8 inside the
 * damage engine's transaction (ADR-0148 D2, D3), exactly as a shield impact is.
 *
 * @param ship the struck ship
 * @param point where the hit met the hull, model space
 * @param section the polarized section that takes it, when a section does
 * @param field the breach field that takes it, when a field does
 * @param before the section's charge or the field's integrity the plan was made against
 * @param absorbed the energy the field takes; zero for a hit on a stealthed ship that only disturbs it
 * @param stealthed whether the ship was under a stealth field (the hit shows a disturbance)
 */
public record PlannedFieldImpact(
        ShipHandle ship,
        ModelPoint point,
        Optional<ShieldRegion> section,
        Optional<Integer> field,
        double before,
        int absorbed,
        boolean stealthed) {

    public PlannedFieldImpact {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(point, "point");
        Objects.requireNonNull(section, "section");
        Objects.requireNonNull(field, "field");
        if (absorbed < 0) {
            throw new IllegalArgumentException("absorbed must not be negative");
        }
        if (section.isPresent() && field.isPresent()) {
            throw new IllegalArgumentException("a hit is taken by a section or a field, not both");
        }
    }
}
