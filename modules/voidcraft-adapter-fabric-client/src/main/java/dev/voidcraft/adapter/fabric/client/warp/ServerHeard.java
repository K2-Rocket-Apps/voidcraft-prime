package dev.voidcraft.adapter.fabric.client.warp;

/**
 * When this client last heard anything at all from its server, stamped on the network thread by {@code
 * ConnectionServerHeardMixin} and read on the client thread. A server whose tick stands still goes on being heard (the
 * engine's own packets, keep-alives); one that is really gone is not.
 */
public final class ServerHeard {

    private static volatile long last = Long.MIN_VALUE;

    private ServerHeard() {
    }

    /** A packet from the server arrived now. */
    public static void stamp() {
        last = System.nanoTime();
    }

    /** @return the client's monotonic clock when the server was last heard, or {@link Long#MIN_VALUE} */
    public static long last() {
        return last;
    }
}
