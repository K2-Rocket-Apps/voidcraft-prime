package dev.voidcraft.adapter.vs.player;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ADR-0145: one Valkyrien Skies identity per connected player, across respawns.
 *
 * <p>Valkyrien Skies 2.4.11 wraps every {@code Player} entity in a {@code MinecraftPlayer} that its server ship world
 * tracks ships for, and compares wrappers by the UUID the wrapper copied when it was built. It is built by a field
 * initializer of Valkyrien Skies' {@code Player} mixin, which runs inside the {@code Player} constructor before
 * vanilla's constructor body replaces the entity's random UUID with the profile's, so every wrapper holds a random UUID
 * of its own. A respawn replaces the {@code ServerPlayer}: its new wrapper compares unequal to the old one, so the
 * server ship world drops the old "player" without telling the client to remove anything and treats the new one as
 * having nothing. Ships the client still holds are sent again ({@code Received ship create packet for already loaded
 * ship?!}), the rest of that create batch is lost, and those ships are invisible to that client until it reconnects.
 *
 * <p>The two mixins that call this class put that right in two steps, neither of which writes anything Valkyrien Skies
 * reads except the wrapper's own fields:
 * <ul>
 *   <li>{@link #settledUuid}: the first time anything asks a wrapper for its identity, the wrapper takes the UUID its
 *       entity has <i>by then</i> (the profile's). Nothing has hashed the wrapper before that first question, so no map
 *       holds it under the random UUID.</li>
 *   <li>{@link #newest}: when a respawn copies the old {@code ServerPlayer} into the new one, the old wrapper is linked
 *       to the new wrapper, and every wrapper resolves its entity (and its force-watched ships) through the newest one.
 *       Valkyrien Skies keeps the first wrapper it was given as the key in its maps, so without the link a respawned
 *       player would be represented there by a removed entity.</li>
 * </ul>
 */
public final class VsPlayerContinuity {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/vs-player");

    /** A wrapper never has more successors than respawns; the bound only stops a cycle someone else created. */
    static final int MAX_HOPS = 1 << 16;

    private VsPlayerContinuity() {
    }

    /** What a wrapper exposes to this class: implemented by {@code MinecraftPlayerIdentityMixin}. */
    public interface Link {

        /** @return the wrapper this one was replaced by at a respawn, or {@code null} */
        Link voidcraft$successor();

        /** Records the wrapper that replaced this one. */
        void voidcraft$setSuccessor(Link successor);
    }

    /**
     * The identity a wrapper should answer with.
     *
     * @param captured the UUID the wrapper copied when it was built
     * @param entityUuid the UUID its entity holds now, or {@code null} if the entity is gone
     * @param entityConstructed whether the entity's constructor has finished, so its UUID is the profile's and will
     *     not change again
     * @return the UUID to keep, never {@code null}
     */
    public static UUID settledUuid(UUID captured, UUID entityUuid, boolean entityConstructed) {
        if (!entityConstructed || entityUuid == null) {
            return captured;
        }
        return entityUuid;
    }

    /**
     * Whether this answer is final, so the wrapper need never look at its entity again.
     *
     * @param entityPresent whether the wrapper's entity is still reachable
     * @param entityConstructed whether its constructor has finished
     * @return {@code true} once the identity cannot change any more
     */
    public static boolean settled(boolean entityPresent, boolean entityConstructed) {
        return !entityPresent || entityConstructed;
    }

    /**
     * Links a respawned player's old wrapper to its new one.
     *
     * @param previous the wrapper of the {@code ServerPlayer} the respawn copied from
     * @param next the wrapper of the {@code ServerPlayer} that replaces it
     */
    public static void succeed(Link previous, Link next) {
        if (previous == null || next == null || previous == next) {
            return;
        }
        if (newest(next) == previous) {
            // A link back to an older wrapper would make a cycle; respawns only ever move forward.
            LOGGER.warn("Valkyrien Skies player wrapper continuity: refused a link that would form a cycle");
            return;
        }
        previous.voidcraft$setSuccessor(next);
    }

    /**
     * Follows a wrapper's successors to the one that stands for the live entity.
     *
     * @param start any wrapper of the player
     * @return the newest wrapper, {@code start} itself if it was never replaced
     */
    public static Link newest(Link start) {
        Link current = start;
        for (int hop = 0; hop < MAX_HOPS; hop++) {
            Link next = current.voidcraft$successor();
            if (next == null) {
                return current;
            }
            current = next;
        }
        throw new IllegalStateException("Valkyrien Skies player wrapper successors do not end");
    }
}
