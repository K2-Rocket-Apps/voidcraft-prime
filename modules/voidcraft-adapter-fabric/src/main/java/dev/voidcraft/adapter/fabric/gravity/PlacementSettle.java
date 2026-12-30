package dev.voidcraft.adapter.fabric.gravity;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * For a short while after the server has put a player aboard a moved ship, a move between two places far apart is not
 * swept through her hull (the Cosco hang, 2026-12-29).
 *
 * <p>The server places her riders the moment her move settles, and their clients hear of the placement before her new
 * transform: Valkyrien Skies sends that at the tick's end. Meanwhile a client still counting its player on her sends
 * Valkyrien Skies' {@code PacketPlayerShipMotion}, its position in her frame worked out with the transform it still
 * holds, and the server puts the player at that point through her new one ({@code VSGamePackets}: {@code setPos},
 * no sweep): after her ENGAGE turn, which changes only her rotation, that is the placement carried round her by the
 * turn a second time, 239.5 m away in the live run. The same happens the other way when the client's dragger carries
 * its player by the turn after the placement. Either way the next vanilla movement packet asks the server to move the
 * player between the two places, and Valkyrien Skies 2.4.11 switches vanilla's movement checks off
 * ({@code enableMovementChecks=false}: "moved too quickly" and "moved wrongly" are skipped in
 * {@code handleMovePlayer}), so {@code Entity.move} sweeps his body through her blocks. That sweep is the likeliest
 * cause of the 8 s the server thread was not heard from; it was not reproduced without a game window, because a
 * headless client tells the server of no ship it holds and Valkyrien Skies refuses its move before any sweep.
 *
 * <p>While a player settles, a move longer than {@link #MAX_METRES} is answered as vanilla answers a move too quick,
 * by a teleport, never by a sweep: to whichever of its two ends is nearer where the server placed them
 * ({@link #sendTo}). A tick's walk is 0.3 m and a tick's fall under 4 m; her move held her still, so nothing carries
 * them in the window.
 *
 * <p>The window is {@link #SETTLE_NANOS} of wall time from the end of the tick that placed them, since that is when
 * her transform leaves: the tick that placed the Cosco's pilot took 2.6 s itself.
 *
 * <p>Server thread only. Bounded by the players placed in the last few seconds.
 */
public final class PlacementSettle {

    /** The longest one move of a settling player may be and still be moved rather than teleported. */
    public static final double MAX_METRES = 8.0;

    /** How long, after the tick that placed a player has ended, their moves are checked. */
    public static final long SETTLE_NANOS = 3_000_000_000L;

    /**
     * {@code -Dvoidcraft.placementSettle=off} leaves every move to Valkyrien Skies, as before: the before half of a
     * measured run ({@code snapshots/cosco-hang.sh ... drag2}).
     */
    public static final boolean ENABLED = !"off".equalsIgnoreCase(System.getProperty("voidcraft.placementSettle"));

    /** Where a player was placed, and when their window closes ({@link Long#MIN_VALUE} until the tick has ended). */
    private record Placed(double x, double y, double z, long closes) { }

    private final Map<UUID, Placed> placed = new HashMap<>();

    /** The server's own, used by the movement handler. */
    private static final PlacementSettle SERVER = new PlacementSettle();

    /** @return the server's settle book */
    public static PlacementSettle server() {
        return SERVER;
    }

    /**
     * The server has just put a player aboard a ship.
     *
     * @param player who
     * @param x where, world metres
     * @param y ditto
     * @param z ditto
     */
    public void placed(UUID player, double x, double y, double z) {
        placed.put(player, new Placed(x, y, z, Long.MIN_VALUE));
    }

    /**
     * Once a tick, after the tick's placements: a window whose placing tick has ended starts now, and a closed one
     * is forgotten. Calling it more than once a tick changes nothing.
     *
     * @param now {@link System#nanoTime()}
     */
    public void tick(long now) {
        if (placed.isEmpty()) {
            return;
        }
        var entries = placed.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            Placed p = entry.getValue();
            if (p.closes() == Long.MIN_VALUE) {
                entry.setValue(new Placed(p.x(), p.y(), p.z(), now + SETTLE_NANOS));
            } else if (now - p.closes() > 0) {
                entries.remove();
            }
        }
    }

    /**
     * @param player who
     * @param now {@link System#nanoTime()}
     * @return whether their moves are still checked; a closed window is forgotten
     */
    public boolean settling(UUID player, long now) {
        return open(player, now).isPresent();
    }

    private Optional<Placed> open(UUID player, long now) {
        Placed p = placed.get(player);
        if (p == null) {
            return Optional.empty();
        }
        if (p.closes() != Long.MIN_VALUE && now - p.closes() > 0) {
            placed.remove(player);
            return Optional.empty();
        }
        return Optional.of(p);
    }

    /**
     * Whether a settling player's move is refused.
     *
     * @param player who
     * @param fromX where the server holds them
     * @param fromY ditto
     * @param fromZ ditto
     * @param toX where their client says they are
     * @param toY ditto
     * @param toZ ditto
     * @param now {@link System#nanoTime()}
     * @return true when they are settling and the move is longer than {@link #MAX_METRES}; a report that is not finite
     *     is left to vanilla, which disconnects for it
     */
    public boolean refuses(UUID player, double fromX, double fromY, double fromZ, double toX, double toY, double toZ,
            long now) {
        double squared = squared(fromX - toX, fromY - toY, fromZ - toZ);
        return Double.isFinite(squared) && squared > MAX_METRES * MAX_METRES && settling(player, now);
    }

    /**
     * Where a refused move puts the player: whichever end of it is nearer where they were placed. When the client was
     * carried round her a second time, that is where the server holds them; when Valkyrien Skies' report in her frame
     * put them there on the server, it is where their client says they are.
     *
     * @param player who
     * @param fromX where the server holds them
     * @param fromY ditto
     * @param fromZ ditto
     * @param toX where their client says they are
     * @param toY ditto
     * @param toZ ditto
     * @param now {@link System#nanoTime()}
     * @return {x, y, z}; the server's position when they are not settling
     */
    public double[] sendTo(UUID player, double fromX, double fromY, double fromZ, double toX, double toY, double toZ,
            long now) {
        Optional<Placed> p = open(player, now);
        if (p.isEmpty()) {
            return new double[] {fromX, fromY, fromZ};
        }
        Placed at = p.get();
        double server = squared(fromX - at.x(), fromY - at.y(), fromZ - at.z());
        double client = squared(toX - at.x(), toY - at.y(), toZ - at.z());
        return client < server ? new double[] {toX, toY, toZ} : new double[] {fromX, fromY, fromZ};
    }

    private static double squared(double dx, double dy, double dz) {
        return dx * dx + dy * dy + dz * dz;
    }

    /** Forgets everyone, at server stop. */
    public void clear() {
        placed.clear();
    }
}
