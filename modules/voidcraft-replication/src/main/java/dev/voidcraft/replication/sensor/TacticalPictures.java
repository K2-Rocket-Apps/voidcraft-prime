package dev.voidcraft.replication.sensor;

import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TacticalPictureProjection;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.StationRoles;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongPredicate;

/**
 * ADR-0066's two decisions about the bridge tactical picture, as pure functions: whose picture a
 * ship's screens show, and who is shown it.
 *
 * <p><b>Whose picture.</b> The ship's Tactical seat's: of the observers seated in the Tactical role on
 * the ship, the one with the lowest observer id, which is the session opened first. The picture is that
 * seat's own report, reduced by {@link TacticalPictureProjection#of}. It is never a merge of several
 * seats, never another role's picture and never re-derived, so the Tactical console and the screens
 * cannot disagree about which contact is designated or locked: they are the same report under the same
 * tokens. A ship with no Tactical seat shows {@link TacticalPictureProjection#UNMANNED}.
 *
 * <p>A single-seat ship has no Tactical console: its one {@code voidcraft:conn} seat (ADR-0126) holds the
 * Tactical domains itself, so on a ship with no Tactical observer the first-seated Conn observer is the
 * source. A Tactical seat, where one exists, always wins over a Conn seat on the same hull.
 *
 * <p><b>Who is shown it.</b> An online player standing aboard the ship (the same ship-space rule the
 * alert HUD and the station proximity check use) who can read one of its main viewscreens: within
 * {@link #DISPLAY_READ_RADIUS_METRES} of a screen tile the ship's own server tick last reported as
 * showing a picture. The screen is a physical display; this is who can see it. Nobody else — not the
 * rest of the crew elsewhere on the hull, not a player on another ship — is sent a byte of it.
 */
public final class TacticalPictures {

    /**
     * How near a live screen a player must be to be shown its picture: the distance within which a
     * client renders a viewscreen at all ({@code ViewscreenRenderPlan.MAX_DISTANCE_METRES}, pinned
     * equal by {@code TacticalPicturesTest}). Past it the screen is not drawn, so its picture is not
     * sent.
     */
    public static final double DISPLAY_READ_RADIUS_METRES = 48.0;

    /**
     * How near an occupied command chair a crew member stands to read its shared projections (plan §6.5, D14): six
     * metres, the projections' own size, against a wall screen's forty-eight.
     */
    public static final double CHAIR_READ_RADIUS_METRES = TacticalPictureProjection.CHAIR_READ_RADIUS_METRES;

    private TacticalPictures() {
    }

    /**
     * Each ship's picture source: its first-seated Tactical observer, or its first-seated Conn observer
     * when it has no Tactical one.
     *
     * @param observers every observer holding knowledge this tick
     * @return the source observer's context per ship, for ships that have one
     */
    public static Map<ShipKey, ObserverContext> sources(Iterable<ObserverContext> observers) {
        Objects.requireNonNull(observers, "observers");
        Map<ShipKey, ObserverContext> sources = new LinkedHashMap<>();
        for (ObserverContext observer : observers) {
            if (rank(observer) < 0) {
                continue;
            }
            sources.merge(observer.ship(), observer, (held, candidate) -> {
                int byRole = Integer.compare(rank(candidate), rank(held));
                if (byRole != 0) {
                    return byRole > 0 ? candidate : held;
                }
                return candidate.id().value() < held.id().value() ? candidate : held;
            });
        }
        return sources;
    }

    /** 2 for a Tactical seat, 1 for a Conn seat, -1 for a seat that is never a picture source. */
    private static int rank(ObserverContext observer) {
        if (StationRoles.TACTICAL.equals(observer.role())) {
            return 2;
        }
        return StationRoles.CONN.equals(observer.role()) ? 1 : -1;
    }

    /**
     * Every active ship's picture.
     *
     * @param activeShips the ships being published
     * @param sources each ship's source observer, from {@link #sources}
     * @param reportOf the report each source observer was built this tick
     * @return one picture per active ship, {@link TacticalPictureProjection#UNMANNED} where no source
     */
    public static Map<ShipKey, TacticalPictureProjection> pictures(
            Iterable<ShipKey> activeShips,
            Map<ShipKey, ObserverContext> sources,
            Function<ObserverContext, ScienceProjection> reportOf) {
        Objects.requireNonNull(activeShips, "activeShips");
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(reportOf, "reportOf");
        Map<ShipKey, TacticalPictureProjection> pictures = new LinkedHashMap<>();
        for (ShipKey ship : activeShips) {
            ObserverContext source = sources.get(ship);
            pictures.put(ship, source == null
                    ? TacticalPictureProjection.UNMANNED
                    : TacticalPictureProjection.of(reportOf.apply(source)));
        }
        return pictures;
    }

    /**
     * Who may read which ship's screens.
     *
     * @param aboard which ship each online player is standing on
     * @param online whether an actor id has a live connection
     * @param displaysOf the cells of a ship's screens currently showing a picture
     * @param canRead whether an actor is within {@link #DISPLAY_READ_RADIUS_METRES} of a cell on a ship
     * @return the ship each entitled actor is shown, in the order {@code aboard} lists them
     */
    public static Map<Long, ShipKey> recipients(
            Map<Long, ShipKey> aboard,
            LongPredicate online,
            Function<ShipKey, List<BlockCell>> displaysOf,
            Reach canRead) {
        Objects.requireNonNull(aboard, "aboard");
        Objects.requireNonNull(online, "online");
        Objects.requireNonNull(displaysOf, "displaysOf");
        Objects.requireNonNull(canRead, "canRead");
        Map<Long, ShipKey> recipients = new LinkedHashMap<>();
        for (Map.Entry<Long, ShipKey> standing : aboard.entrySet()) {
            long actor = standing.getKey();
            ShipKey ship = Objects.requireNonNull(standing.getValue(), "ship");
            if (actor <= 0L || !online.test(actor)) {
                continue;
            }
            for (BlockCell display : displaysOf.apply(ship)) {
                if (canRead.test(actor, ship, display)) {
                    recipients.put(actor, ship);
                    break;
                }
            }
        }
        return recipients;
    }

    /**
     * Who reads the ship's picture through an occupied command chair (plan §6.5, D14): an online player aboard that
     * ship, within {@link #CHAIR_READ_RADIUS_METRES} of one of its occupied chairs, who is not sitting in a chair
     * themselves. A seated player's own seat feeds already carry everything the picture would, so a chair adds no
     * reader there; anyone not aboard that ship reads nothing through it, however near they stand.
     *
     * <p><b>A chair narrows an entitlement, it never opens one.</b> Only a ship that already shows her picture on a
     * live screen ({@code liveDisplays}) has chair readers. A hull with no screen, such as a single-seat craft whose
     * only observer is the pilot's own seat, would otherwise send the pilot's own report to whoever stands beside
     * them: a disclosure no screen on that hull makes.
     *
     * @param aboard which ship each online player is standing on
     * @param online whether an actor id has a live connection
     * @param seated every actor sitting in a chair
     * @param liveDisplays the cells of a ship's screens currently showing her picture
     * @param chairsOf the cells of each ship's occupied chairs
     * @param canRead whether an actor is within {@link #CHAIR_READ_RADIUS_METRES} of a cell on a ship
     * @return the ship each entitled actor is shown, in the order {@code aboard} lists them
     */
    public static Map<Long, ShipKey> chairReaders(
            Map<Long, ShipKey> aboard,
            LongPredicate online,
            Set<Long> seated,
            Function<ShipKey, List<BlockCell>> liveDisplays,
            Map<ShipKey, List<BlockCell>> chairsOf,
            Reach canRead) {
        Objects.requireNonNull(seated, "seated");
        Objects.requireNonNull(liveDisplays, "liveDisplays");
        Objects.requireNonNull(chairsOf, "chairsOf");
        if (chairsOf.isEmpty()) {
            return Map.of();
        }
        return recipients(aboard, actor -> online.test(actor) && !seated.contains(actor),
                ship -> liveDisplays.apply(ship).isEmpty() ? List.of() : chairsOf.getOrDefault(ship, List.of()),
                canRead);
    }

    /** Whether an actor stands within the read radius of one display cell on one ship. */
    @FunctionalInterface
    public interface Reach {

        /**
         * @param actor the actor id
         * @param ship the ship the display is on
         * @param display the display's ship-local cell
         * @return true when the actor can read it
         */
        boolean test(long actor, ShipKey ship, BlockCell display);
    }
}
