package dev.voidcraft.diagnostics.atmosphere;

import dev.voidcraft.domain.atmosphere.AirlockLayout;
import dev.voidcraft.domain.atmosphere.AirlockSystem;
import dev.voidcraft.model.atmosphere.AirlockPhase;
import dev.voidcraft.model.atmosphere.AirlockShipView;
import dev.voidcraft.model.atmosphere.AirlockStall;
import dev.voidcraft.model.atmosphere.AirlockStatus;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.PressureInterlock;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Bounded server-operator diagnostics for one ship's airlocks.
 *
 * <p>It answers the three questions a stuck lock actually raises, in the order they are asked:
 * where is the cycle, why is it not advancing, and what did the interlock decide about the door it
 * is trying to move. Those are three different failures that look identical from inside the lock —
 * a pump with no watts, a room with no air to spare, and a door that is simply not allowed to open
 * yet all present as "nothing is happening".
 *
 * <p>Every line is derived from the retained authoritative view; nothing here re-solves a cycle or
 * moves a mole. The one exception is the layout of a <em>parked</em> lock, which the solve
 * deliberately does not compute — a ship full of idle airlocks must not pay for topology it is not
 * using — and which this resolves on demand, because a developer typing a command is a different
 * budget from a tick.
 */
@CalledOn(ThreadRole.GAME)
public final class AirlockInspector {

    public static final int DEFAULT_LINE_LIMIT = 64;

    private final AirlockSystem airlocks;
    private final int lineLimit;

    public AirlockInspector(AirlockSystem airlocks) {
        this(airlocks, DEFAULT_LINE_LIMIT);
    }

    public AirlockInspector(AirlockSystem airlocks, int lineLimit) {
        this.airlocks = Objects.requireNonNull(airlocks, "airlocks");
        if (lineLimit < 1) {
            throw new IllegalArgumentException("line limit must be positive");
        }
        this.lineLimit = lineLimit;
    }

    /** The retained view, for a caller that wants the record rather than the text. */
    public Optional<AirlockShipView> inspect(ShipKey ship) {
        return airlocks.last(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * One ship's airlocks: phase, stall, rooms, doors, pressures, pump, and the interlock.
     *
     * @param ship the ship
     * @return the lines, capped at this inspector's limit
     */
    public List<String> describe(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        AirlockShipView view = inspect(ship).orElse(null);
        if (view == null) {
            return List.of("ship " + ship.value() + " has no airlock view");
        }
        List<String> lines = new ArrayList<>();
        lines.add(String.format(
                Locale.ROOT,
                "airlocks topology=%d count=%d pumped=%.4fmol rating=%.0fPa evacuateTo=%.0fPa"
                        + " pump=%.2fmol/t %dW hold=%dt%s",
                view.topologyVersion(),
                view.airlocks().size(),
                view.pumpedMoles(),
                airlocks.interlockThresholdPascals(),
                airlocks.tuning().evacuatedPressurePascals(),
                airlocks.tuning().pumpMolesPerTick(),
                airlocks.tuning().pumpWatts(),
                airlocks.tuning().unlockedHoldTicks(),
                view.exhausted() ? " BUDGET EXHAUSTED" : ""));
        for (AirlockStatus status : view.airlocks()) {
            if (lines.size() >= lineLimit) {
                break;
            }
            lines.add(String.format(
                    Locale.ROOT,
                    "  controller=%s cell=%s phase=%s target=%s stall=%s ticks=%d power=%d/%dW",
                    status.controller(),
                    status.cell(),
                    status.phase(),
                    status.target(),
                    status.stall(),
                    status.ticksInPhase(),
                    status.servedWatts(),
                    status.demandWatts()));
            if (lines.size() >= lineLimit) {
                break;
            }
            lines.add(String.format(
                    Locale.ROOT,
                    "    lock=%s %.0fPa interior=%s %.0fPa inner=%s outer=%s pumped=%.4fmol",
                    status.lock().map(Object::toString).orElse(layoutHint(ship, status)),
                    status.lockPressurePascals(),
                    status.interior().map(Object::toString).orElse("none"),
                    status.interiorPressurePascals(),
                    status.interiorDoor().map(Object::toString).orElse("none"),
                    status.exteriorDoor().map(Object::toString).orElse("none"),
                    status.pumpedMoles()));
            if (lines.size() >= lineLimit) {
                break;
            }
            lines.add("    " + interlockLine(status.interlock()));
        }
        return List.copyOf(lines.subList(0, Math.min(lines.size(), lineLimit)));
    }

    /**
     * What the interlock last said, in the words a player needs.
     *
     * <p>A refusal names the two pressures as well as the difference, because "5100 against 5000"
     * and "101325 against 0" are the same verdict and completely different situations.
     */
    private static String interlockLine(PressureInterlock interlock) {
        return String.format(
                Locale.ROOT,
                "interlock=%s differential=%.0fPa (%.0f/%.0f) rated=%.0fPa",
                interlock.verdict(),
                interlock.differentialPascals(),
                interlock.highestPascals(),
                interlock.lowestPascals(),
                interlock.thresholdPascals());
    }

    /**
     * What a parked lock looks like, resolved on demand.
     *
     * <p>A controller in {@link AirlockPhase#IDLE} reports no rooms, because the solve never looked
     * them up. That is the right answer for a tick and the wrong one for a person, so an idle row
     * says here whether the block is standing in a lock at all — which is exactly the question
     * asked by somebody who has just built one and is wondering why nothing happens.
     */
    private String layoutHint(ShipKey ship, AirlockStatus status) {
        AirlockLayout layout = airlocks.layoutOf(ship, status.controller()).orElse(null);
        if (layout == null) {
            return "unresolved";
        }
        if (!layout.resolved()) {
            return "none (" + layout.stall() + ")";
        }
        return layout.lock().map(Object::toString).orElse("none")
                + " (parked; inner="
                + layout.interiorDoor().map(CompartmentConnection::id).map(Object::toString)
                        .orElse("none")
                + " outer="
                + layout.exteriorDoor().map(CompartmentConnection::id).map(Object::toString)
                        .orElse("none")
                + ")";
    }

    /** Whether any lock on this ship is mid-cycle, for a caller that wants one boolean. */
    public boolean cycling(ShipKey ship) {
        return inspect(ship)
                .map(view -> view.airlocks().stream().anyMatch(status -> !status.sealed()))
                .orElse(false);
    }

    /** Whether any lock on this ship is reporting a stall, for a caller that wants one boolean. */
    public boolean stalled(ShipKey ship) {
        return inspect(ship)
                .map(view -> view.airlocks().stream()
                        .anyMatch(status -> status.stall() != AirlockStall.NONE))
                .orElse(false);
    }
}
