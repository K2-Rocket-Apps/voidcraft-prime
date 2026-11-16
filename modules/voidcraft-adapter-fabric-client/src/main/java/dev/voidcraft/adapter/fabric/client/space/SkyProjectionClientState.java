package dev.voidcraft.adapter.fabric.client.space;

import dev.voidcraft.contract.space.SkyProjection;
import java.util.Objects;

/**
 * Client-thread store of the sky this player was last sent (ADR-0025 D6).
 *
 * <p>It holds exactly what the server sent and computes nothing: a client cannot place itself in
 * space, so it has no sky until the server says so. The renderer that draws it is Issue #38's;
 * until then this is what that renderer, the F3 overlay and a live-run witness read.
 */
public final class SkyProjectionClientState {

    private static SkyProjection current = SkyProjection.omitted();
    private static long received;
    private static String refusal;

    private SkyProjectionClientState() {
    }

    /** @param sky the projection the server sent */
    public static void accept(SkyProjection sky) {
        current = Objects.requireNonNull(sky, "sky");
        received++;
        // A sky was read: whatever refused the one before it is over.
        refusal = null;
    }

    /** Forget the sky, on join and disconnect. */
    public static void reset() {
        current = SkyProjection.omitted();
        received = 0L;
        refusal = null;
    }

    /** @param reason why the last sky the server sent could not be read, for the sky diagnostics */
    public static void refused(String reason) {
        refusal = Objects.requireNonNull(reason, "reason");
    }

    /** @return why the last sky the server sent could not be read, if it could not */
    public static java.util.Optional<String> refusal() {
        return java.util.Optional.ofNullable(refusal);
    }

    /** @return the last sky the server sent, omitted when it has sent none */
    public static SkyProjection current() {
        return current;
    }

    /** @return how many projections arrived since the last join */
    public static long received() {
        return received;
    }
}
