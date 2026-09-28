package dev.voidcraft.domain.transit;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.transit.TurboliftStop;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;

/**
 * A ship's turbolift stops, read from the component index when a car is opened (Issue #281).
 *
 * <p>Nothing here is kept between reads and nothing scans the ship: the pads are the ship's
 * components carrying {@link TurboliftTypes#TURBOLIFT_CAPABILITY}, which the registry already
 * indexes, so a read costs one pass over the pads and nothing else.
 *
 * <p>Decks are numbered the way a starship numbers them, from 1 at the top: every distinct height
 * that holds a pad is a deck, counted down from the highest. A pad a builder named is shown by that
 * name after its deck; an unnamed pad is told apart from the others on its deck by where it sits
 * among them — fore, aft, port, starboard or midships, with the bow on +Z and port on +X as
 * everywhere else in Voidcraft (ADR-0062).
 */
public final class TurboliftDirectory {

    /** The most stops one car lists; a ship with more pads offers the {@value} nearest decks. */
    public static final int MAX_STOPS = TurboliftStop.MAX_STOPS_PER_CAR;

    /** How far from the middle of its deck's pads a pad must be to be called fore, aft, port or starboard. */
    static final double QUALIFY_METRES = 3.0;

    private final ComponentRegistry components;
    private final TurboliftNames names;

    /**
     * @param components the authoritative component index
     * @param names where a pad's given name is read from
     */
    public TurboliftDirectory(ComponentRegistry components, TurboliftNames names) {
        this.components = Objects.requireNonNull(components, "components");
        this.names = Objects.requireNonNull(names, "names");
    }

    /**
     * Whether a pad can be ridden from or to.
     *
     * @param pad the pad's component
     * @return true while it has integrity and is not knocked out
     */
    public static boolean inService(ComponentRecord pad) {
        return pad.health().isIntact()
                && pad.operatingState() != ComponentOperatingState.DESTROYED
                && pad.operatingState() != ComponentOperatingState.INOPERATIVE;
    }

    /**
     * The pad at a ship-local cell.
     *
     * @param ship the ship
     * @param cell the cell
     * @return its component, empty when no pad is registered there
     */
    public Optional<ComponentRecord> padAt(ShipKey ship, BlockCell cell) {
        Objects.requireNonNull(cell, "cell");
        return components.byCapability(ship, TurboliftTypes.TURBOLIFT_CAPABILITY).stream()
                .filter(pad -> pad.placement().cell().equals(cell))
                .findFirst();
    }

    /**
     * The pad with a component key, in service or not.
     *
     * @param ship the ship
     * @param padKey the pad's component key
     * @return its component, empty when the ship has no pad with that key
     */
    public Optional<ComponentRecord> padKeyed(ShipKey ship, long padKey) {
        return components.byCapability(ship, TurboliftTypes.TURBOLIFT_CAPABILITY).stream()
                .filter(pad -> pad.key().value() == padKey)
                .findFirst();
    }

    /**
     * Every stop a car at one pad offers, itself included, in deck order.
     *
     * @param ship the ship
     * @param dimension the dimension the ship's blocks are stored in, for the pads' given names
     * @param from the cell of the pad the car is at, which is always listed
     * @return the stops, at most {@link #MAX_STOPS}
     */
    public List<TurboliftStop> stops(ShipKey ship, DimensionKey dimension, BlockCell from) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(from, "from");
        List<ComponentRecord> pads = new ArrayList<>();
        for (ComponentRecord pad : components.byCapability(ship, TurboliftTypes.TURBOLIFT_CAPABILITY)) {
            if (inService(pad) || pad.placement().cell().equals(from)) {
                pads.add(pad);
            }
        }
        TreeSet<Integer> heights = new TreeSet<>(Comparator.reverseOrder());
        for (ComponentRecord pad : pads) {
            heights.add(pad.placement().cell().y());
        }
        Map<Integer, Integer> deckOf = new HashMap<>();
        int deck = 1;
        for (int height : heights) {
            deckOf.put(height, deck++);
        }
        if (pads.size() > MAX_STOPS) {
            // Keep the pads whose decks are nearest the rider's; a car's panel is for the
            // decks around it before the far end of a ship with more pads than it can list.
            int here = from.y();
            pads.sort(Comparator.comparing((ComponentRecord pad) -> !pad.placement().cell().equals(from))
                    .thenComparingInt(pad -> Math.abs(pad.placement().cell().y() - here))
                    .thenComparingLong(pad -> pad.key().value()));
            pads = new ArrayList<>(pads.subList(0, MAX_STOPS));
        }
        Map<Integer, List<ComponentRecord>> byDeck = new HashMap<>();
        for (ComponentRecord pad : pads) {
            byDeck.computeIfAbsent(pad.placement().cell().y(), y -> new ArrayList<>()).add(pad);
        }
        List<TurboliftStop> stops = new ArrayList<>();
        for (ComponentRecord pad : pads) {
            BlockCell cell = pad.placement().cell();
            int number = deckOf.get(cell.y());
            String place = names.nameOf(ship, dimension, cell)
                    .map(String::strip)
                    .filter(name -> !name.isEmpty())
                    .orElseGet(() -> positionOnDeck(cell, byDeck.get(cell.y())));
            stops.add(new TurboliftStop(pad.key().value(), cell, number, label(number, place)));
        }
        stops.sort(Comparator.comparingInt(TurboliftStop::deck)
                .thenComparing(TurboliftStop::label)
                .thenComparingLong(TurboliftStop::padKey));
        return disambiguate(stops);
    }

    static String label(int deck, String place) {
        String label = place.isEmpty() ? "Deck " + deck : "Deck " + deck + " · " + place;
        return label.length() <= TurboliftStop.MAX_LABEL_LENGTH ? label
                : label.substring(0, TurboliftStop.MAX_LABEL_LENGTH);
    }

    static String positionOnDeck(BlockCell cell, List<ComponentRecord> deckPads) {
        if (deckPads.size() < 2) {
            return "";
        }
        double cx = 0;
        double cz = 0;
        for (ComponentRecord pad : deckPads) {
            cx += pad.placement().cell().x();
            cz += pad.placement().cell().z();
        }
        double dx = cell.x() - cx / deckPads.size();
        double dz = cell.z() - cz / deckPads.size();
        if (Math.abs(dz) >= Math.abs(dx) && Math.abs(dz) >= QUALIFY_METRES) {
            // The bow is +Z (ADR-0062), as the Endeavour's nose, bridge and bow camera are.
            return dz > 0 ? "Fore" : "Aft";
        }
        if (Math.abs(dx) >= QUALIFY_METRES) {
            return dx > 0 ? "Port" : "Starboard";
        }
        return "Midships";
    }

    private static List<TurboliftStop> disambiguate(List<TurboliftStop> stops) {
        Map<String, Integer> seen = new HashMap<>();
        Map<String, Long> total = new HashMap<>();
        for (TurboliftStop stop : stops) {
            total.merge(stop.label(), 1L, Long::sum);
        }
        List<TurboliftStop> named = new ArrayList<>(stops.size());
        for (TurboliftStop stop : stops) {
            if (total.get(stop.label()) == 1L) {
                named.add(stop);
                continue;
            }
            int ordinal = seen.merge(stop.label(), 1, Integer::sum);
            String suffix = " " + ordinal;
            String base = stop.label();
            if (base.length() + suffix.length() > TurboliftStop.MAX_LABEL_LENGTH) {
                base = base.substring(0, TurboliftStop.MAX_LABEL_LENGTH - suffix.length());
            }
            named.add(new TurboliftStop(stop.padKey(), stop.cell(), stop.deck(), base + suffix));
        }
        return List.copyOf(named);
    }
}
