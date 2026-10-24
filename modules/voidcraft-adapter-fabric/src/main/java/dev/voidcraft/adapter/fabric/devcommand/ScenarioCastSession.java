package dev.voidcraft.adapter.fabric.devcommand;

import dev.voidcraft.application.devcommand.ScenarioRoleOption;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.function.IntUnaryOperator;

/**
 * One pending "which ship plays each part?" question (ADR-0136): the scenario a player asked for, where they asked
 * from, the roles it casts with the ships each offers, held on the server until they launch, cancel, or it expires.
 *
 * <p>As with the ship picker (ADR-0074), a client only ever sends a button id: a choice of one ship for one role,
 * Launch or Cancel. The server keeps what each role is set to, and builds the cast from that at Launch; everything
 * else the start needs is what it recorded when the player typed the command, and the permission is checked again
 * at every press.
 *
 * @param scenario the scenario's name
 * @param title what the picker calls the scenario
 * @param dimension where the player asked from
 * @param origin where they stood
 * @param yawDegrees which way they faced
 * @param size the number they typed after the name, if any
 * @param roles the roles it casts, each with its ships, the default first
 * @param openedTick the server tick the picker opened
 */
public record ScenarioCastSession(String scenario, String title, DimensionKey dimension, WorldPoint origin,
        float yawDegrees, OptionalInt size, List<ScenarioRoleOption> roles, long openedTick) {

    /** How long a picker waits for a launch before the request lapses: one minute. */
    public static final long EXPIRY_TICKS = ScenarioPickerSession.EXPIRY_TICKS;

    /** The button that closes the picker without starting anything. */
    public static final int CANCEL_BUTTON = ScenarioPickerSession.CANCEL_BUTTON;

    /** The button that starts the scenario with the cast as it stands. */
    public static final int LAUNCH_BUTTON = 101;

    /** The most roles one picker casts: six rows of {@link #MAX_OPTIONS} ids fit under {@link #CANCEL_BUTTON}. */
    public static final int MAX_ROLES = 6;

    /** The most ships one role offers. */
    public static final int MAX_OPTIONS = 16;

    public ScenarioCastSession {
        Objects.requireNonNull(scenario, "scenario");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(size, "size");
        roles = List.copyOf(roles);
        if (roles.isEmpty() || roles.size() > MAX_ROLES) {
            throw new IllegalArgumentException("a cast picker casts 1.." + MAX_ROLES + " roles, got " + roles.size());
        }
        for (ScenarioRoleOption role : roles) {
            if (role.options().isEmpty() || role.options().size() > MAX_OPTIONS) {
                throw new IllegalArgumentException("role " + role.id() + " offers 1.." + MAX_OPTIONS + " ships, got "
                        + role.options().size());
            }
        }
    }

    /**
     * The button that sets one role to one of its ships.
     *
     * @param role the role's index
     * @param option the ship's index within it
     * @return the button id, 0..95
     */
    public static int selectButton(int role, int option) {
        return role * MAX_OPTIONS + option;
    }

    /** What a press on the picker does. */
    public sealed interface Decision {

        /** Set a role to one of its ships. */
        record Select(int role, int option) implements Decision {
        }

        /** Start the scenario with this cast: every role's ship id, by role id. */
        record Start(Map<String, String> cast) implements Decision {
            public Start {
                cast = Map.copyOf(cast);
            }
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
     * @param selection which ship each role is set to, by role index, as the server holds it
     * @return what to do
     */
    public Decision decide(int button, long tick, boolean permitted, IntUnaryOperator selection) {
        if (button == CANCEL_BUTTON) {
            return new Decision.Cancel();
        }
        if (!permitted) {
            return new Decision.Refuse("you may no longer start developer scenarios");
        }
        if (!live(tick)) {
            return new Decision.Refuse("that choice lapsed; run /voidcraftdev scenario " + scenario + " again");
        }
        if (button == LAUNCH_BUTTON) {
            Map<String, String> cast = new LinkedHashMap<>();
            for (int index = 0; index < roles.size(); index++) {
                ScenarioRoleOption role = roles.get(index);
                int chosen = selection.applyAsInt(index);
                if (chosen < 0 || chosen >= role.options().size()) {
                    return new Decision.Refuse("no such ship for " + role.label());
                }
                cast.put(role.id(), role.options().get(chosen).id());
            }
            return new Decision.Start(cast);
        }
        int role = button / MAX_OPTIONS;
        int option = button % MAX_OPTIONS;
        if (button < 0 || role >= roles.size() || option >= roles.get(role).options().size()) {
            return new Decision.Refuse("no such ship");
        }
        return new Decision.Select(role, option);
    }
}
