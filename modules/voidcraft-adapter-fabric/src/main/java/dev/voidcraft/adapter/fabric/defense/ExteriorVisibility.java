package dev.voidcraft.adapter.fabric.defense;

import java.util.Objects;
import java.util.UUID;
import java.util.function.BiPredicate;
import net.minecraft.server.level.ServerPlayer;

/**
 * The server's one answer to "may this player be told what this ship's exterior is doing?" (ADR-0148 D10), asked by
 * every broadcast that shows a ship from outside: thruster plumes, hull impact sparks and the like. A camouflaged or
 * cloaked ship's exterior is withheld from every player the server does not count aboard her. The composition root
 * installs the rule; until it does, and between server runs, nothing is withheld.
 */
public final class ExteriorVisibility {

    private static volatile BiPredicate<Long, UUID> hidden = (engineId, player) -> false;

    private ExteriorVisibility() {
    }

    /**
     * Installs the rule. Called once per server start.
     *
     * @param rule whether a ship (by engine id) is hidden from a player
     */
    public static void install(BiPredicate<Long, UUID> rule) {
        hidden = Objects.requireNonNull(rule, "rule");
    }

    /** Withholds nothing, between server runs. */
    public static void reset() {
        hidden = (engineId, player) -> false;
    }

    /**
     * @param engineId the ship's client-facing id
     * @param player the player who would be told
     * @return true when nothing of her exterior may be sent to them
     */
    public static boolean hiddenFrom(long engineId, ServerPlayer player) {
        return hidden.test(engineId, player.getUUID());
    }
}
