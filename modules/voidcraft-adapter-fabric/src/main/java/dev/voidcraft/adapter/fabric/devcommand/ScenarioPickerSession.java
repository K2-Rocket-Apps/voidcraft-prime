package dev.voidcraft.adapter.fabric.devcommand;

import dev.voidcraft.application.devcommand.ScenarioShipOption;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * One pending "which ship is yours?" question (ADR-0074): the scenario a player asked for, where they
 * asked from, and the ships it offers, held on the server until they choose, cancel, or it expires.
 *
 * <p>A client only ever sends a button id. Everything the start needs — the scenario, its size, where
 * to survey the arena, the dimension — is what the server recorded when the player typed the
 * command, and the permission is checked again at the press.
 *
 * @param scenario the scenario's name
 * @param title what the picker calls the scenario
 * @param dimension where the player asked from
 * @param origin where they stood
 * @param yawDegrees which way they faced
 * @param size the number they typed after the name, if any
 * @param options the ships offered, the default first
 * @param openedTick the server tick the picker opened
 */
public record ScenarioPickerSession(String scenario, String title, DimensionKey dimension, WorldPoint origin,
        float yawDegrees, OptionalInt size, List<ScenarioShipOption> options, long openedTick) {

    /** How long a picker waits for a choice before the request lapses: one minute. */
    public static final long EXPIRY_TICKS = 1_200L;

    /** The button that closes the picker without starting anything. */
    public static final int CANCEL_BUTTON = 100;

    /** The most ships one picker offers; a button id is a signed byte. */
    public static final int MAX_OPTIONS = 16;

    public ScenarioPickerSession {
        Objects.requireNonNull(scenario, "scenario");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(size, "size");
        options = List.copyOf(options);
        if (options.isEmpty() || options.size() > MAX_OPTIONS) {
            throw new IllegalArgumentException("a picker offers 1.." + MAX_OPTIONS + " ships, got " + options.size());
        }
    }

    /** What a press on the picker does. */
    public sealed interface Decision {

        /** Start the scenario with this ship. */
        record Start(ScenarioShipOption ship) implements Decision {
        }

        /** Close the picker; nothing starts. */
        record Cancel() implements Decision {
        }

        /** Nothing starts, and the player is told why. */
        record Refuse(String reason) implements Decision {
        }
    }

    /**
     * @param tick the server tick now
     * @return true while the request has not lapsed
     */
    public boolean live(long tick) {
        return tick >= openedTick && tick - openedTick < EXPIRY_TICKS;
    }

    /**
     * Decides a press.
     *
     * @param button the button id the client sent
     * @param tick the server tick now
     * @param permitted whether the presser may still start developer scenarios
     * @return what to do
     */
    public Decision decide(int button, long tick, boolean permitted) {
        if (button == CANCEL_BUTTON) {
            return new Decision.Cancel();
        }
        if (!permitted) {
            return new Decision.Refuse("you may no longer start developer scenarios");
        }
        if (!live(tick)) {
            return new Decision.Refuse("that choice lapsed; run /voidcraftdev scenario " + scenario + " again");
        }
        if (button < 0 || button >= options.size()) {
            return new Decision.Refuse("no such ship");
        }
        return new Decision.Start(options.get(button));
    }
}
