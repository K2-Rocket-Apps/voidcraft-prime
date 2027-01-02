package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import net.minecraft.network.chat.Component;

/**
 * What the Tractor console shows at one moment (tractor v2): the ship's groups, her emitters and the ships round her,
 * with what this seat picked. Numbers only; {@link TractorConsoleWords} has the words and
 * {@link TractorHoloPage} draws.
 *
 * @param level how much the ship's tractor computer does by itself
 * @param groups what she holds or is about to, one row each
 * @param group the picked group's place in {@code groups}, or -1
 * @param tiles her emitters, T1 first
 * @param tile the picked emitter's place in {@code tiles}, or -1 when the keys act for the whole group
 * @param page which page of the emitters shows, from 0
 * @param blips the ships this seat's own sensors hold
 * @param cones where her emitters reach
 * @param mapRange how far the map shows, metres
 * @param strength how strong the beams are set, percent
 * @param length how long the tow is set, metres, when there is one
 * @param cameIn the emitter that last came in to help, while that is news
 * @param live the keys that do something now
 * @param lit the keys whose switch is on, or whose mode is the picked one's
 * @param signal whether the ship reports at all
 * @param watching whether the live picture has something to show
 * @param replay whether it shows what was, not what is
 * @param aimedAt the contact this seat designates, by the name the seat knows her by ("#2"), when it designates one
 * @param reaching how many of her working emitters bear on that contact now, by range and engage cone, as this client
 *     knows where they are and face; -1 when it cannot tell (no designation with a place, or no emitter's place)
 * @param refusal why the newest order this seat gave on that contact was refused, in plain words, while that is news
 *     (about ten seconds, until an order succeeds, a beam holds her, or the designation changes)
 * @param emitters how many emitters she has, those the report has no row for too; {@code tiles} holds at most the
 *     report's rows
 * @param refusalCount which refusal {@code refusal} is: it changes when an order is refused again, for the same reason
 *     or another, so a page can show it as new
 */
record TractorConsoleView(Level level, List<Group> groups, int group, List<Tile> tiles, int tile, int page,
        List<Blip> blips, List<Cone> cones, double mapRange, int strength, OptionalInt length, OptionalInt cameIn,
        Set<Key> live, Set<Key> lit, boolean signal, boolean watching, boolean replay, Optional<Component> aimedAt,
        int reaching, Optional<Component> refusal, int emitters, int refusalCount) {

    static final TractorConsoleView NO_SIGNAL = new TractorConsoleView(Level.MANUAL, List.of(), -1, List.of(), -1, 0,
            List.of(), List.of(), 500.0, 100, OptionalInt.empty(), OptionalInt.empty(), Set.of(), Set.of(), false,
            false, false);

    TractorConsoleView {
        java.util.Objects.requireNonNull(aimedAt, "aimedAt");
        java.util.Objects.requireNonNull(refusal, "refusal");
    }

    /** A view whose ship has only the emitters it has rows for, and whose refusal is the first. */
    TractorConsoleView(Level level, List<Group> groups, int group, List<Tile> tiles, int tile, int page,
            List<Blip> blips, List<Cone> cones, double mapRange, int strength, OptionalInt length, OptionalInt cameIn,
            Set<Key> live, Set<Key> lit, boolean signal, boolean watching, boolean replay, Optional<Component> aimedAt,
            int reaching, Optional<Component> refusal) {
        this(level, groups, group, tiles, tile, page, blips, cones, mapRange, strength, length, cameIn, live, lit,
                signal, watching, replay, aimedAt, reaching, refusal, tiles.size(), 0);
    }

    /** A view with nothing said of the seat's designation: none aimed at, reach unknown, no refusal. */
    TractorConsoleView(Level level, List<Group> groups, int group, List<Tile> tiles, int tile, int page,
            List<Blip> blips, List<Cone> cones, double mapRange, int strength, OptionalInt length, OptionalInt cameIn,
            Set<Key> live, Set<Key> lit, boolean signal, boolean watching, boolean replay) {
        this(level, groups, group, tiles, tile, page, blips, cones, mapRange, strength, length, cameIn, live, lit,
                signal, watching, replay, Optional.empty(), -1, Optional.empty());
    }

    /** How much the tractor computer does by itself. */
    enum Level { MANUAL, GROUP, CATCH }

    /** What an emitter is to its group. */
    enum Role { NONE, LEAD, LINKED, STANDBY, CALLED }

    /** What there is to say of a group beyond its numbers. */
    enum Status { NONE, UNDER_CAP, CANT_HOLD, SYNC }

    /** Whose a ship on the map is. */
    enum Relation { FRIEND, NEUTRAL, HOSTILE, UNKNOWN }

    /** The console's keys. */
    enum Key {
        HOLD, PULL, PUSH, TOW, DOCK, RELEASE, NEXT_TARGET, WEAKER, STRONGER,
        ARM, DISARM, STAY_ARMED, AUTO_RELATCH, RELEASE_ALL, DROP_TARGET, SHORTER, LONGER,
        REPLAY, FULL_SCREEN
    }

    /**
     * @param number its number aboard
     * @param target the ship, as this seat knows her
     * @param mode what it does with her
     * @param linked how many beams hold her
     * @param total how many emitters it has
     * @param force what its beams can pull now, kilonewtons
     * @param need what holding her takes
     * @param strain the worst link's, of 20
     * @param heat the hottest emitter's, of 1000
     * @param status what else there is to say
     * @param seconds how long until they fire together, for {@link Status#SYNC}
     * @param members its emitters' places in {@link TractorConsoleView#tiles}, the lead first
     * @param designated whether the ship it holds is this seat's designation
     */
    record Group(int number, Component target, TractorMode mode, int linked, int total, int force, int need,
            int strain, int heat, Status status, double seconds, List<Integer> members, boolean designated) {

        /** A group on the seat's designation. */
        Group(int number, Component target, TractorMode mode, int linked, int total, int force, int need,
                int strain, int heat, Status status, double seconds, List<Integer> members) {
            this(number, target, mode, linked, total, force, need, strain, heat, status, seconds, members, true);
        }
    }

    /**
     * @param number T1 is 1
     * @param grade 0 light to 4 strategic
     * @param phase where it is in its cycle
     * @param progress how far through that, 0 to 1
     * @param seconds how long that still takes
     * @param quick whether it is the quick start
     * @param again whether it latches again by itself
     * @param mode what its beam does, or is about to
     * @param strain of 20
     * @param heat of 1000
     * @param role what it is to its group
     * @param stayArmed its Stay armed switch
     * @param autoRelatch its Auto re-latch switch
     * @param fault why it last let go or refused; over, and so not held, once it works again
     */
    record Tile(int number, int grade, TractorEmitterPhase phase, double progress, double seconds, boolean quick,
            boolean again, TractorMode mode, int strain, int heat, Role role, boolean stayArmed, boolean autoRelatch,
            Optional<Component> fault) {

        Tile {
            fault = works(phase) ? Optional.empty() : fault;
        }

        /** @return whether it is on its way to a hull or has one */
        private static boolean works(TractorEmitterPhase phase) {
            return switch (phase) {
                case BOOTING, CHARGING, LATCHING, HOLDING -> true;
                case OFFLINE, COLD, READY, WARM, CLOSING, TRIPPED, NO_POWER -> false;
            };
        }
    }

    /**
     * A ship on the map.
     *
     * @param name what this seat calls her
     * @param right metres to starboard of own ship
     * @param ahead metres ahead of her
     * @param relation whose she is
     * @param group the group that holds her, or 0
     * @param picked whether she is this seat's target
     * @param listed whether she may be caught without an order
     */
    record Blip(Component name, double right, double ahead, Relation relation, int group, boolean picked,
            boolean listed) {
    }

    /**
     * Where one emitter reaches, 45 degrees each side of where it faces.
     *
     * @param right where it is, metres to starboard of the middle of the ship
     * @param ahead metres ahead of it
     * @param bearing where it faces, radians clockwise from the bow
     * @param range how far it reaches, metres
     * @param picked whether it is of the picked group
     */
    record Cone(double right, double ahead, double bearing, double range, boolean picked) {
    }

    Optional<Group> pickedGroup() {
        return group >= 0 && group < groups.size() ? Optional.of(groups.get(group)) : Optional.empty();
    }

    /**
     * Whether {@link #refusal} is about what the page shows: no group is picked, or the picked group holds the
     * designation the refusal was for. A group on another hull, picked by hand, is not told it.
     *
     * @return true when the refusal may be shown beside the picked group
     */
    boolean refusalIsForPicked() {
        return pickedGroup().map(Group::designated).orElse(true);
    }

    Optional<Tile> pickedTile() {
        return tile >= 0 && tile < tiles.size() ? Optional.of(tiles.get(tile)) : Optional.empty();
    }
}
