package dev.voidcraft.adapter.vs.player;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ADR-0145: one Valkyrien Skies identity per connected player, across respawns.
 *
 * <p>Valkyrien Skies 2.4.11 wraps every {@code Player} entity in a {@code MinecraftPlayer}, which its server ship world
 * tracks ships for. It compares wrappers by the UUID the wrapper copied when it was built. That happens in a field
 * initializer of Valkyrien Skies' {@code Player} mixin, which runs inside the {@code Player} constructor before
 * vanilla's constructor body replaces the entity's random UUID with the profile's, so every wrapper holds a random UUID
 * of its own. A respawn replaces the {@code ServerPlayer}, and its new wrapper compares unequal to the old one. The
 * server ship world therefore drops the old "player" without telling the client to remove anything, and treats the new
 * one as holding nothing. Ships the client still holds are sent again ({@code Received ship create packet for already
 * loaded ship?!}), the rest of that create is lost, and those ships stay invisible to that client until it reconnects.
 *
 * <p>The two mixins that call this class put that right:
 * <ul>
 *   <li>{@link #settledUuid}: the first time anything asks a wrapper for its identity, the wrapper takes the UUID its
 *       entity holds by then, which is the profile's (or the one loaded from the player's save). It makes logs and
 *       Valkyrien Skies' UDP mapping name the player correctly.</li>
 *   <li>{@link #succeed}: when a respawn copies the old {@code ServerPlayer} into the new one, the new wrapper adopts
 *       the old wrapper's identity, so the two are equal by construction whatever UUID either entity held. The old
 *       wrapper is also linked to the new one, and every wrapper resolves its entity (and its force-watched ships)
 *       through the newest one ({@link #newest}). Valkyrien Skies keeps the first wrapper it was given as the key of
 *       its maps and in its chunk-watcher sets, so without the link a respawned player would be represented there by
 *       a removed entity.</li>
 * </ul>
 */
public final class VsPlayerContinuity {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/vs-player");

    /** A chain never has more links than respawns in a session; the bound only stops a cycle made elsewhere. */
    static final int MAX_HOPS = 1 << 16;

    private VsPlayerContinuity() {
    }

    /** What a wrapper exposes to this class: implemented by {@code MinecraftPlayerIdentityMixin}. */
    public interface Link {

        /** @return the wrapper this one was replaced by at a respawn, or {@code null} */
        Link voidcraft$successor();

        /** Records the wrapper that replaced this one. */
        void voidcraft$setSuccessor(Link successor);

        /** @return this wrapper's identity, settling it first if nothing has asked for it yet */
        UUID voidcraft$identity();

        /** Makes {@code identity} this wrapper's identity for good. Only before anything has hashed the wrapper. */
        void voidcraft$adoptIdentity(UUID identity);
    }

    /**
     * The identity a wrapper settles on the first time it is asked.
     *
     * @param captured the UUID the wrapper copied when it was built
     * @param entityUuid the UUID its entity holds now, or {@code null} if the entity is gone
     * @return the UUID to keep, never {@code null}
     */
    public static UUID settledUuid(UUID captured, UUID entityUuid) {
        return entityUuid == null ? captured : entityUuid;
    }

    /**
     * Continues a player's identity from the wrapper of the {@code ServerPlayer} a respawn copied from to the wrapper
     * of the one that replaces it. The new wrapper adopts the old one's identity and the end of the old one's chain is
     * linked to it. A link that is already there, would overwrite another, or would make a cycle is refused.
     *
     * @param previous the old player's wrapper
     * @param next the new player's wrapper, which nothing may have hashed yet
     * @return whether the link was made
     */
    public static boolean succeed(Link previous, Link next) {
        if (previous == null || next == null || previous == next) {
            return false;
        }
        Link tail = newest(previous);
        if (tail == next) {
            return false;
        }
        if (next.voidcraft$successor() != null || chainContains(next, previous)) {
            LOGGER.warn("Valkyrien Skies player wrapper continuity: refused a link that would overwrite another "
                    + "wrapper's successor or make a cycle");
            return false;
        }
        next.voidcraft$adoptIdentity(previous.voidcraft$identity());
        tail.voidcraft$setSuccessor(next);
        return true;
    }

    /**
     * Follows a wrapper's successors to the one that stands for the live entity, and shortens the walk for next time.
     *
     * @param start any wrapper of the player
     * @return the newest wrapper, {@code start} itself if it was never replaced
     */
    public static Link newest(Link start) {
        Link current = start;
        for (int hop = 0; hop < MAX_HOPS; hop++) {
            Link next = current.voidcraft$successor();
            if (next == null) {
                if (hop > 1) {
                    // Only ever shortens the chain: every wrapper on it already resolves to this one.
                    start.voidcraft$setSuccessor(current);
                }
                return current;
            }
            current = next;
        }
        throw new IllegalStateException("Valkyrien Skies player wrapper successors do not end");
    }

    private static boolean chainContains(Link start, Link wanted) {
        Link current = start;
        for (int hop = 0; hop < MAX_HOPS && current != null; hop++) {
            if (current == wanted) {
                return true;
            }
            current = current.voidcraft$successor();
        }
        return current != null;
    }
}
