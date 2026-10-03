package dev.voidcraft.diagnostics.shield;

import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldDebugView;
import dev.voidcraft.model.shield.ShieldHitResult;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Bounded diagnostic inspection of shield banks and derived debug faces.
 *
 * <p>The debug view is computed from the bound frame and geometry. It is not stored and is not a
 * source of region assignment. Frequency is summarised as a scalar, not interpreted.
 */
@CalledOn(ThreadRole.GAME)
public final class ShieldInspector {

    private final ShieldSystem system;

    /**
     * @param system the live banks
     */
    public ShieldInspector(ShieldSystem system) {
        this.system = Objects.requireNonNull(system, "system");
    }

    /**
     * Inspects one ship's six regions.
     *
     * @param ship the ship
     * @return the inspection, empty when no bank is installed
     */
    public Optional<ShipInspection> inspect(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        ShieldResult<ShieldBankSnapshot> snapshot = system.snapshot(ship);
        if (!snapshot.isAvailable()) {
            return Optional.empty();
        }
        ShieldBankSnapshot bank = snapshot.orElseThrow();
        List<String> summaries = new ArrayList<>(ShieldRegion.values().length);
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldRegionState state = bank.region(region);
            summaries.add(region.name()
                    + ":charge=" + state.charge()
                    + "/" + state.capacity()
                    + ":enabled=" + state.enabled()
                    + ":collapsed=" + state.collapsed()
                    + ":freq=" + state.frequency()
                    + ":emitters=" + state.emitters().size());
        }
        var geometry = bank.geometry();
        String field = "centre=(" + geometry.origin().x() + ", " + geometry.origin().y() + ", "
                + geometry.origin().z() + ") halfExtents=(" + geometry.halfExtents().x() + ", "
                + geometry.halfExtents().y() + ", " + geometry.halfExtents().z() + ")";
        return Optional.of(new ShipInspection(
                ship, bank.revision(), summaries, system.lastHit(ship), field));
    }

    /**
     * Derived six-face visualisation for the bound frame.
     *
     * @param ship the incarnation
     * @return the view or a fault
     */
    public ShieldResult<ShieldDebugView> debugView(ShipHandle ship) {
        return system.debugView(ship);
    }

    /**
     * Bounded per-ship inspection payload.
     *
     * @param ship the ship
     * @param revision the live revision
     * @param regionSummaries six diagnostic phrases
     * @param lastHit the last committed hit, if any
     * @param field the field box the bank classifies against, in ship-local metres: the box a hit must
     *     cross or lie inside, and so what a hull that outgrew its fit would not be inside
     */
    public record ShipInspection(
            ShipKey ship,
            long revision,
            List<String> regionSummaries,
            Optional<ShieldHitResult> lastHit,
            String field) {

        public ShipInspection {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(regionSummaries, "regionSummaries");
            Objects.requireNonNull(lastHit, "lastHit");
            Objects.requireNonNull(field, "field");
            regionSummaries = List.copyOf(regionSummaries);
        }
    }
}
