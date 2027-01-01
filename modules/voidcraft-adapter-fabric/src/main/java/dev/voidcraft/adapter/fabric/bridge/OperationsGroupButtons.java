package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorEmitterSwitch;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorShipSettings;
import java.util.Objects;
import java.util.Optional;

/**
 * The Operations console's tractor v2 keys: the group's Engage and Release for the seat's designated hull, the ship's
 * level, the crew's switches on every emitter and on the two emitters the page shows, and the auto catch list.
 *
 * <p>Ids {@value #FIRST} to {@value #LAST}, all on the Operations page: they never meet the master keys
 * ({@code 1..6}), the designation keys ({@code 37, 38}), the viewer's ({@code 110..121}), Next Emitters
 * ({@code 127}) or the per-emitter keys' negative ids ({@code OperationsGroupButtonsTest} pins them). What a press
 * asks for is {@link TractorPresets}' answer; what happens is the server's.
 *
 * <table>
 * <caption>The keys</caption>
 * <tr><th>Ids</th><th>Keys</th></tr>
 * <tr><td>60..65</td><td>group Engage in {@link #GROUP_MODES} order, the last Release</td></tr>
 * <tr><td>66..68</td><td>level, in {@link TractorAutoLevel} order</td></tr>
 * <tr><td>69..76</td><td>a switch on every emitter: {@code 69 + 2 * switch + (on ? 1 : 0)}</td></tr>
 * <tr><td>77..92</td><td>a switch on a shown emitter: {@code 77 + 8 * row + 2 * switch + (on ? 1 : 0)}, row 0 or 1
 * plus the page's emitter offset</td></tr>
 * <tr><td>93..97</td><td>put the designated hull on the catch list in {@link #CATCH_MODES} order</td></tr>
 * <tr><td>98..105</td><td>take list place 1 to 8 off</td></tr>
 * </table>
 */
public final class OperationsGroupButtons {

    /** The group keys' modes, in id order: Release last. */
    public static final TractorMode[] GROUP_MODES = {
        TractorMode.HOLD, TractorMode.PULL, TractorMode.PUSH, TractorMode.TOW, TractorMode.DOCK, TractorMode.RELEASE,
    };

    /** The modes a ship can be put on the catch list in, in id order. */
    public static final TractorMode[] CATCH_MODES = {
        TractorMode.HOLD, TractorMode.PULL, TractorMode.PUSH, TractorMode.TOW, TractorMode.DOCK,
    };

    /** How many emitter rows the page shows switch keys for at once. */
    public static final int SWITCH_ROWS = 2;

    /** The first key's id: group Hold. */
    public static final int FIRST = 60;
    /** The first level key's id (Manual). */
    public static final int LEVEL_FIRST = FIRST + GROUP_MODES.length;
    /** The first every-emitter switch key's id. */
    public static final int SHIP_SWITCH_FIRST = LEVEL_FIRST + TractorAutoLevel.values().length;
    /** The first shown-emitter switch key's id. */
    public static final int ROW_SWITCH_FIRST = SHIP_SWITCH_FIRST + 2 * TractorEmitterSwitch.values().length;
    /** The first catch-list add key's id. */
    public static final int CATCH_FIRST = ROW_SWITCH_FIRST + SWITCH_ROWS * 2 * TractorEmitterSwitch.values().length;
    /** The first catch-list remove key's id (place 1). */
    public static final int UNCATCH_FIRST = CATCH_FIRST + CATCH_MODES.length;
    /** The last key's id (take place 8 off). */
    public static final int LAST = UNCATCH_FIRST + TractorShipSettings.MAXIMUM_CATCHES - 1;

    private OperationsGroupButtons() {
    }

    /**
     * @param mode a group mode
     * @return its group key's id
     */
    public static int groupId(TractorMode mode) {
        return FIRST + indexOf(GROUP_MODES, mode);
    }

    /**
     * @param level a level
     * @return its key's id
     */
    public static int levelId(TractorAutoLevel level) {
        return LEVEL_FIRST + Objects.requireNonNull(level, "level").ordinal();
    }

    /**
     * @param which a switch
     * @param on whether the key turns it on
     * @return the every-emitter key's id
     */
    public static int shipSwitchId(TractorEmitterSwitch which, boolean on) {
        return SHIP_SWITCH_FIRST + 2 * Objects.requireNonNull(which, "which").ordinal() + (on ? 1 : 0);
    }

    /**
     * @param row the shown row, 0 or 1
     * @param which a switch
     * @param on whether the key turns it on
     * @return the shown emitter's key id
     */
    public static int rowSwitchId(int row, TractorEmitterSwitch which, boolean on) {
        if (row < 0 || row >= SWITCH_ROWS) {
            throw new IllegalArgumentException("row " + row);
        }
        return ROW_SWITCH_FIRST + 2 * TractorEmitterSwitch.values().length * row
                + 2 * Objects.requireNonNull(which, "which").ordinal() + (on ? 1 : 0);
    }

    /**
     * @param mode a catch mode
     * @return the key that lists the designated hull in it
     */
    public static int catchId(TractorMode mode) {
        return CATCH_FIRST + indexOf(CATCH_MODES, mode);
    }

    /**
     * @param place the list place, 1 first
     * @return the key that takes it off
     */
    public static int uncatchId(int place) {
        if (place < 1 || place > TractorShipSettings.MAXIMUM_CATCHES) {
            throw new IllegalArgumentException("place " + place);
        }
        return UNCATCH_FIRST + place - 1;
    }

    /**
     * @param buttonId a pressed id
     * @return whether it is one of these keys
     */
    public static boolean isKey(int buttonId) {
        return buttonId >= FIRST && buttonId <= LAST;
    }

    /**
     * The envelope body one press asks for, decided on the server.
     *
     * @param buttonId the pressed id
     * @param source the server's bridge status
     * @param session the pressing seat's session
     * @param ship the seat's own ship
     * @param role the seat's role
     * @param emitterOffset the page's emitter offset: row 0 is emitter {@code emitterOffset + 1}
     * @return the body or a named refusal; empty when the id is not one of these keys
     */
    public static Optional<TacticalFirePresets.Press> pressFor(int buttonId, BridgeStatusSource source,
            SessionKey session, ShipKey ship, StationRole role, int emitterOffset) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        if (!isKey(buttonId)) {
            return Optional.empty();
        }
        TractorEmitterSwitch[] switches = TractorEmitterSwitch.values();
        if (buttonId < LEVEL_FIRST) {
            return Optional.of(TractorPresets.group(source, session, ship, role, GROUP_MODES[buttonId - FIRST]));
        }
        if (buttonId < SHIP_SWITCH_FIRST) {
            return Optional.of(TractorPresets.autoLevel(ship, TractorAutoLevel.values()[buttonId - LEVEL_FIRST]));
        }
        if (buttonId < ROW_SWITCH_FIRST) {
            int index = buttonId - SHIP_SWITCH_FIRST;
            return Optional.of(TractorPresets.setSwitchAll(source, ship, switches[index / 2], index % 2 == 1));
        }
        if (buttonId < CATCH_FIRST) {
            int index = buttonId - ROW_SWITCH_FIRST;
            int row = index / (2 * switches.length);
            int within = index % (2 * switches.length);
            return Optional.of(TractorPresets.setSwitch(source, ship, Math.max(0, emitterOffset) + row + 1,
                    switches[within / 2], within % 2 == 1));
        }
        if (buttonId < UNCATCH_FIRST) {
            return Optional.of(TractorPresets.catchDesignated(source, session, ship, role,
                    CATCH_MODES[buttonId - CATCH_FIRST]));
        }
        return Optional.of(TractorPresets.uncatch(ship, buttonId - UNCATCH_FIRST + 1));
    }

    private static int indexOf(TractorMode[] modes, TractorMode mode) {
        Objects.requireNonNull(mode, "mode");
        for (int index = 0; index < modes.length; index++) {
            if (modes[index] == mode) {
                return index;
            }
        }
        throw new IllegalArgumentException("no key for " + mode);
    }
}
