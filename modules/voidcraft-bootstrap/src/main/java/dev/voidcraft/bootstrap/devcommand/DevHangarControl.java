package dev.voidcraft.bootstrap.devcommand;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The {@code /voidcraftdev hangar} verbs (ADR-0076), as the gateway reaches them.
 *
 * <p>An interface rather than the hangar service itself so this package does not depend on the
 * scenario package that depends on it; the composition root supplies the live one. Every refusal is
 * a {@link DevCommandException}.
 */
public interface DevHangarControl {

    /** The control a server without hangars has: every verb says so. */
    DevHangarControl NONE = new DevHangarControl() {
        @Override
        public List<String> status() {
            return List.of("no hangar bays are registered on this server");
        }

        @Override
        public List<String> act(int bay, String action, Optional<UUID> player) {
            throw new DevCommandException("no hangar bays are registered on this server");
        }
    };

    /** @return one line per registered bay: its carrier, state, craft and door */
    List<String> status();

    /**
     * One action at a bay, with the command's own permission standing in for a console's reach.
     *
     * @param bay the bay's number, as {@link #status()} lists it
     * @param action {@code launch}, {@code board}, {@code recover} or {@code pod}
     * @param player the player who typed it, whom {@code board} moves aboard; empty from the console
     * @return what was started
     * @throws DevCommandException when the bay, the action or a precondition refuses
     */
    List<String> act(int bay, String action, Optional<UUID> player);
}
