package dev.voidcraft.bootstrap.match;

import dev.voidcraft.adapter.fabric.match.MatchBlockGuard;
import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Which world blocks a match holds (Issue #314, ADR-0123 D5): every block inside its surveyed arena, and every block a
 * match ship owns, while a match holds the server. The Fabric {@link MatchBlockGuard} refuses every player's breaking
 * and placing there.
 *
 * <p>Idle, an answer is one field read. During a match, an arena check is a box test and a ship check is one
 * {@link ShipLocatorPort#shipOwningPlacedBlock} lookup, made only for a block outside the arena while a match ship
 * exists; a block event happens when a player swings or places, not every tick.
 */
public final class MatchBlockRule implements MatchBlockGuard.Rule {

    private final Supplier<MatchRuntime> runtime;
    private final MatchSides sides;
    private final ShipLocatorPort locator;

    /**
     * @param runtime the server's match runtime, or null while it is not composed
     * @param sides the side of every match ship
     * @param locator which ship owns a placed block
     */
    public MatchBlockRule(Supplier<MatchRuntime> runtime, MatchSides sides, ShipLocatorPort locator) {
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        this.sides = Objects.requireNonNull(sides, "sides");
        this.locator = Objects.requireNonNull(locator, "locator");
    }

    @Override
    public boolean holding() {
        MatchRuntime match = runtime.get();
        return match != null && match.state() != MatchState.IDLE;
    }

    @Override
    public boolean guards(DimensionKey dimension, BlockCell cell) {
        MatchRuntime match = runtime.get();
        if (match == null || match.state() == MatchState.IDLE) {
            return false;
        }
        if (match.guardsArena(dimension, cell)) {
            return true;
        }
        return locator.shipOwningPlacedBlock(dimension, cell)
                .map(site -> sides.owns(site.ship().ship()))
                .orElse(false);
    }
}
