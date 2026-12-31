package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.Objects;
import java.util.Optional;

/**
 * What a tractor key asks for (ADR-0072 D8, issue #275): the one mapping from a press to a station
 * envelope that the Tactical console's tractor view (Tractor T4), {@code ScriptedCrew} and any future
 * crew use, so a person, a script and an AI press the same keys into the same pipeline.
 *
 * <p>Hold, Pull and Push aim at the seat's designation when it has one it can still see, and down the
 * emitter's own axis otherwise (the owner allowed boresight grabs); the choice is the seat's, made
 * here, and the envelope carries only the choice — never a ship. Whether the designation still
 * resolves, and whether the seat holds a guiding lock on it, is decided on the server when the engage
 * is resolved; this only saves a press that could not aim at anything from pretending otherwise.
 * Release needs no aim.
 *
 * <p>Nothing here decides an outcome: the line, the lock, the range, the power and the protection are
 * all still the server's.
 */
public final class TractorPresets {

    /** The ship has no tractor emitter in the slot the key names. */
    public static final String NO_TRACTOR_EMITTER = "NO_TRACTOR_EMITTER";

    /** The local refusal a group or catch key names when the seat designates no hull (tractor v2). */
    public static final String NO_TRACTOR_DESIGNATION = "NO_TRACTOR_DESIGNATION";

    /** How far one strength step moves the setting, in permille. */
    public static final int STRENGTH_STEP_PERMILLE = 100;

    /** How far one tow length step moves the setting, in metres (ADR-0081). */
    public static final int TOW_STEP_METRES = 5;

    private TractorPresets() {
    }

    /**
     * A mode key for one emitter slot (T1 is slot 1, by component-key order).
     *
     * @param source the server's bridge status
     * @param session the seat's session
     * @param ship the ship the console is on
     * @param role the seat's role
     * @param slot the emitter slot, 1-based
     * @param mode the mode the key sets
     * @return the envelope body, or a named refusal
     */
    public static TacticalFirePresets.Press mode(
            BridgeStatusSource source, SessionKey session, ShipKey ship, StationRole role, int slot, TractorMode mode) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(mode, "mode");
        Optional<Long> emitter = source.tractorEmitterComponentKey(ship, slot);
        if (emitter.isEmpty()) {
            return new TacticalFirePresets.Refused(NO_TRACTOR_EMITTER);
        }
        TractorAim aim = mode.engages() && source.designatedTarget(session, ship, role).isPresent()
                ? TractorAim.DESIGNATED
                : TractorAim.BORESIGHT;
        return new TacticalFirePresets.Submit(
                StationCommandKinds.TRACTOR_SET_MODE,
                new CommandTarget.OnComponent(new ComponentKey(emitter.orElseThrow())),
                new CommandPayload.TractorModePayload(mode, aim));
    }

    /**
     * A master mode key (ADR-0119 Amendment 1): one order for every emitter aboard, aimed as a single key's
     * would be — at the seat's designation when it has one, down each emitter's own axis otherwise. Which
     * emitters are in position to carry it out is the tractor system's decision on the server, never this one's.
     *
     * @param source the server's bridge status
     * @param session the seat's session
     * @param ship the ship the console is on
     * @param role the seat's role
     * @param mode the mode the key sets
     * @return the envelope body, or a named refusal when the ship has no emitter at all
     */
    public static TacticalFirePresets.Press modeAll(
            BridgeStatusSource source, SessionKey session, ShipKey ship, StationRole role, TractorMode mode) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(mode, "mode");
        if (source.tractorEmitterComponentKey(ship, 1).isEmpty()) {
            return new TacticalFirePresets.Refused(NO_TRACTOR_EMITTER);
        }
        TractorAim aim = mode.engages() && source.designatedTarget(session, ship, role).isPresent()
                ? TractorAim.DESIGNATED
                : TractorAim.BORESIGHT;
        return new TacticalFirePresets.Submit(
                StationCommandKinds.TRACTOR_SET_MODE_ALL,
                new CommandTarget.OnShip(ship),
                new CommandPayload.TractorModePayload(mode, aim));
    }

    /**
     * A strength setting for one emitter slot, clamped to the emitter's range.
     *
     * @param source the server's bridge status
     * @param ship the ship the console is on
     * @param slot the emitter slot, 1-based
     * @param permille the strength asked for; clamped into 100..1000
     * @return the envelope body, or a named refusal
     */
    public static TacticalFirePresets.Press strength(BridgeStatusSource source, ShipKey ship, int slot, int permille) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(ship, "ship");
        Optional<Long> emitter = source.tractorEmitterComponentKey(ship, slot);
        if (emitter.isEmpty()) {
            return new TacticalFirePresets.Refused(NO_TRACTOR_EMITTER);
        }
        int clamped = Math.max(TractorEmitterExtension.MIN_STRENGTH_PERMILLE,
                Math.min(TractorEmitterExtension.MAX_STRENGTH_PERMILLE, permille));
        return new TacticalFirePresets.Submit(
                StationCommandKinds.TRACTOR_SET_STRENGTH,
                new CommandTarget.OnComponent(new ComponentKey(emitter.orElseThrow())),
                new CommandPayload.TractorStrengthPayload(clamped));
    }

    /**
     * A tow length setting for one emitter slot (ADR-0081 D2), in metres, for a script or a command that
     * names a length. The server clamps it into the emitter's own standoff and range.
     *
     * @param source the server's bridge status
     * @param ship the ship the console is on
     * @param slot the emitter slot, 1-based
     * @param metres the length asked for
     * @return the envelope body, or a named refusal
     */
    public static TacticalFirePresets.Press towLength(BridgeStatusSource source, ShipKey ship, int slot,
            double metres) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(ship, "ship");
        Optional<Long> emitter = source.tractorEmitterComponentKey(ship, slot);
        if (emitter.isEmpty()) {
            return new TacticalFirePresets.Refused(NO_TRACTOR_EMITTER);
        }
        int decimetres = (int) Math.max(1, Math.min(TractorEmitterExtension.MAX_TOW_LENGTH_DECIMETRES,
                Math.round(metres * 10.0)));
        return new TacticalFirePresets.Submit(
                StationCommandKinds.TRACTOR_SET_LENGTH,
                new CommandTarget.OnComponent(new ComponentKey(emitter.orElseThrow())),
                new CommandPayload.TractorLengthPayload(decimetres));
    }

    /**
     * One of the crew's switches on one emitter slot (tractor v2): Arm, Stay armed, Auto re-latch or Power.
     *
     * @param source the server's bridge status
     * @param ship the ship the console is on
     * @param slot the emitter slot, 1-based
     * @param which the switch
     * @param on whether it is on
     * @return the envelope body, or a named refusal
     */
    public static TacticalFirePresets.Press setSwitch(BridgeStatusSource source, ShipKey ship, int slot,
            dev.voidcraft.model.tractor.TractorEmitterSwitch which, boolean on) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(which, "which");
        Optional<Long> emitter = source.tractorEmitterComponentKey(ship, slot);
        if (emitter.isEmpty()) {
            return new TacticalFirePresets.Refused(NO_TRACTOR_EMITTER);
        }
        return new TacticalFirePresets.Submit(
                StationCommandKinds.TRACTOR_SET_SWITCH,
                new CommandTarget.OnComponent(new ComponentKey(emitter.orElseThrow())),
                new CommandPayload.TractorSwitchPayload(which, on));
    }

    /**
     * One of the crew's switches on every emitter aboard at once (tractor v2).
     *
     * @param source the server's bridge status
     * @param ship the ship the console is on
     * @param which the switch
     * @param on whether it is on
     * @return the envelope body, or a named refusal when the ship has no emitter at all
     */
    public static TacticalFirePresets.Press setSwitchAll(BridgeStatusSource source, ShipKey ship,
            dev.voidcraft.model.tractor.TractorEmitterSwitch which, boolean on) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(which, "which");
        if (source.tractorEmitterComponentKey(ship, 1).isEmpty()) {
            return new TacticalFirePresets.Refused(NO_TRACTOR_EMITTER);
        }
        return new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_SET_SWITCH, new CommandTarget.OnShip(ship),
                new CommandPayload.TractorSwitchPayload(which, on));
    }

    /**
     * Engage or Release for the seat's designated hull (tractor v2, {@code tractor.group}): at Manual every emitter in
     * position, at an automatic level one lead and the help the group calls. Which emitters go is the server's.
     *
     * @param source the server's bridge status
     * @param session the seat's session
     * @param ship the ship the console is on
     * @param role the seat's role
     * @param mode the mode, or {@link TractorMode#RELEASE}
     * @return the envelope body, or a named refusal: no emitter aboard, or no designation to act on
     */
    public static TacticalFirePresets.Press group(
            BridgeStatusSource source, SessionKey session, ShipKey ship, StationRole role, TractorMode mode) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(mode, "mode");
        if (source.tractorEmitterComponentKey(ship, 1).isEmpty()) {
            return new TacticalFirePresets.Refused(NO_TRACTOR_EMITTER);
        }
        if (source.designatedTarget(session, ship, role).isEmpty()) {
            return new TacticalFirePresets.Refused(NO_TRACTOR_DESIGNATION);
        }
        return new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_GROUP, new CommandTarget.OnShip(ship),
                new CommandPayload.TractorModePayload(mode, TractorAim.DESIGNATED));
    }

    /**
     * Put the seat's designated hull on the ship's auto catch list in one mode (tractor v2). The server resolves the
     * designation when the command drains; the list takes only ships her crew may catch.
     *
     * @param source the server's bridge status
     * @param session the seat's session
     * @param ship the ship the console is on
     * @param role the seat's role
     * @param mode the mode she is caught in
     * @return the envelope body, or a named refusal when the seat designates nothing
     */
    public static TacticalFirePresets.Press catchDesignated(
            BridgeStatusSource source, SessionKey session, ShipKey ship, StationRole role, TractorMode mode) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(mode, "mode");
        if (source.designatedTarget(session, ship, role).isEmpty()) {
            return new TacticalFirePresets.Refused(NO_TRACTOR_DESIGNATION);
        }
        return new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_AUTO_CATCH, new CommandTarget.OnShip(ship),
                new CommandPayload.TractorAutoCatchPayload(CommandPayload.TractorAutoCatchPayload.DESIGNATED, 0,
                        Optional.of(mode)));
    }

    /**
     * Take one place off the ship's auto catch list (tractor v2), by its place on the list as the page shows it.
     *
     * @param ship the ship the console is on
     * @param slot the place, 1 first
     * @return the envelope body
     */
    public static TacticalFirePresets.Press uncatch(ShipKey ship, int slot) {
        Objects.requireNonNull(ship, "ship");
        return new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_AUTO_CATCH, new CommandTarget.OnShip(ship),
                new CommandPayload.TractorAutoCatchPayload(0L, slot, Optional.empty()));
    }

    /**
     * The ship's tractor level (tractor v2): Manual, Auto group or Auto catch.
     *
     * @param ship the ship the console is on
     * @param level the level
     * @return the envelope body
     */
    public static TacticalFirePresets.Press autoLevel(ShipKey ship,
            dev.voidcraft.model.tractor.TractorAutoLevel level) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(level, "level");
        return new TacticalFirePresets.Submit(StationCommandKinds.TRACTOR_SET_AUTO_LEVEL,
                new CommandTarget.OnShip(ship), new CommandPayload.TractorAutoLevelPayload(level));
    }

    /**
     * Tow length steps for one emitter slot, applied on the server to the setting the emitter holds when the
     * command drains (ADR-0081 D2), as strength steps are: the Tactical page's tow length keys.
     *
     * @param source the server's bridge status
     * @param ship the ship the console is on
     * @param slot the emitter slot, 1-based
     * @param steps how many {@link #TOW_STEP_METRES} steps, negative for shorter
     * @return the envelope body, or a named refusal
     */
    public static TacticalFirePresets.Press towLengthStep(BridgeStatusSource source, ShipKey ship, int slot,
            int steps) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(ship, "ship");
        Optional<Long> emitter = source.tractorEmitterComponentKey(ship, slot);
        if (emitter.isEmpty()) {
            return new TacticalFirePresets.Refused(NO_TRACTOR_EMITTER);
        }
        int span = TractorEmitterExtension.MAX_TOW_LENGTH_DECIMETRES;
        int step = Math.max(-span, Math.min(span, steps * TOW_STEP_METRES * 10));
        return new TacticalFirePresets.Submit(
                StationCommandKinds.TRACTOR_SET_LENGTH,
                new CommandTarget.OnComponent(new ComponentKey(emitter.orElseThrow())),
                new CommandPayload.TractorLengthPayload(step, true));
    }

    /**
     * Strength steps for one emitter slot, applied on the server to the setting the emitter holds when the
     * command drains (Issue #276's review): the Tactical page's Weaker and Stronger keys. Two pressed before
     * one drain are two steps, since the kind is an action and a step is not read from a stale setting.
     *
     * @param source the server's bridge status
     * @param ship the ship the console is on
     * @param slot the emitter slot, 1-based
     * @param steps how many {@link #STRENGTH_STEP_PERMILLE} steps, negative for weaker
     * @return the envelope body, or a named refusal
     */
    public static TacticalFirePresets.Press strengthStep(BridgeStatusSource source, ShipKey ship, int slot,
            int steps) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(ship, "ship");
        Optional<Long> emitter = source.tractorEmitterComponentKey(ship, slot);
        if (emitter.isEmpty()) {
            return new TacticalFirePresets.Refused(NO_TRACTOR_EMITTER);
        }
        int span = TractorEmitterExtension.MAX_STRENGTH_PERMILLE - TractorEmitterExtension.MIN_STRENGTH_PERMILLE;
        int step = Math.max(-span, Math.min(span, steps * STRENGTH_STEP_PERMILLE));
        return new TacticalFirePresets.Submit(
                StationCommandKinds.TRACTOR_SET_STRENGTH,
                new CommandTarget.OnComponent(new ComponentKey(emitter.orElseThrow())),
                new CommandPayload.TractorStrengthPayload(step, true));
    }
}
