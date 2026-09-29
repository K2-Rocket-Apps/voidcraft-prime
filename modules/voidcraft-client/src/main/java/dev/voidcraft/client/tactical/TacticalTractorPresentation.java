package dev.voidcraft.client.tactical;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.contract.tactical.PowerFeed;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.TractorEmitterReadiness;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Decides the Tactical console's Tractor page (Issue #276, tractor T4; ADR-0073) from this seat's own
 * projections: the tractor rows of its readiness report and its target read-out.
 *
 * <p>Pure and engine-agnostic, on {@link TacticalBanksPresentation}'s rules: every word is a lang key,
 * every value is something the server sent this seat, and nothing is predicted. A held hull is named only
 * as the report names it — this seat's own contact token, or UNKNOWN (no contact). Hold, Pull and Push are
 * live when the emitter can act; their tooltip says what the press will aim at, which is this seat's own
 * designation when it holds one and the emitter's axis when it holds none — the choice the server makes
 * for the press, read here only to say it. Whether a beam latches, and why not, is the server's answer,
 * shown on the emitter's own last-reason line when it comes back.
 */
public final class TacticalTractorPresentation {

    /** A strength key moves the setting by this much, permille: one tenth. */
    public static final int STRENGTH_STEP_PERMILLE = 100;

    private TacticalTractorPresentation() {
    }

    /**
     * The Tractor page.
     *
     * @param readiness this seat's readiness report, empty before one has arrived
     * @param target this seat's target read-out
     * @return the page
     */
    public static TacticalTractorView viewOf(Optional<TacticalReadinessProjection> readiness, TargetStatus target) {
        Objects.requireNonNull(readiness, "readiness");
        Objects.requireNonNull(target, "target");
        List<ConsoleText> header = TacticalBanksPresentation.headerOf(target);
        boolean designated = target.target().isPresent() && target.targetHeld();
        ConsoleState targetState = designated ? ConsoleState.SELECTED : ConsoleState.DISABLED;
        TacticalReading aim = designated
                ? TacticalReading.known(ConsoleText.of("voidcraft.tactical.tractor.aim.designated",
                        target.target().orElseThrow().value()), ConsoleState.SELECTED)
                : TacticalReading.known(ConsoleText.of("voidcraft.tactical.tractor.aim.boresight"),
                        ConsoleState.NORMAL);
        if (readiness.isEmpty()) {
            return new TacticalTractorView(header, targetState, aim, List.of(),
                    ConsoleText.of("voidcraft.tactical.tractor.no_report"), 0, 0, false);
        }
        TacticalReadinessProjection report = readiness.get();
        List<TacticalTractorView.EmitterRow> rows = new ArrayList<>(report.tractors().size());
        // An emitter past T2 holding a hull counts too: the cue is for every beam, not only the keyed ones.
        boolean engaged = report.omittedTractorsHolding() > 0;
        for (TractorEmitterReadiness emitter : report.tractors()) {
            rows.add(rowOf(emitter, designated));
            engaged |= emitter.linkMode().isPresent();
        }
        return new TacticalTractorView(header, targetState, aim, rows,
                ConsoleText.of("voidcraft.tactical.tractor.none"), report.omittedTractors(),
                report.omittedTractorsHolding(), engaged);
    }

    /** One emitter's rows and keys. */
    static TacticalTractorView.EmitterRow rowOf(TractorEmitterReadiness emitter, boolean designated) {
        boolean holding = emitter.linkMode().isPresent();
        return new TacticalTractorView.EmitterRow(
                emitter.slot(),
                TacticalBanksPresentation.glyph(emitter.grade()),
                ConsoleText.of("voidcraft.tactical.tractor.name", emitter.slot()),
                stateOf(emitter),
                heldOf(emitter),
                holding
                        ? TacticalReading.known(ConsoleText.of("voidcraft.tactical.tractor.range",
                                emitter.beamMetres()), ConsoleState.NORMAL)
                        : word("voidcraft.tactical.tractor.range.none", ConsoleState.DISABLED),
                holding
                        ? TacticalReading.known(ConsoleText.of("voidcraft.tactical.tractor.strain",
                                emitter.strainPermille() / 10), strainState(emitter.strainPermille()))
                        : word("voidcraft.tactical.tractor.strain.none", ConsoleState.DISABLED),
                TacticalReading.known(ConsoleText.of("voidcraft.tactical.tractor.strength",
                        emitter.strengthPermille() / 10), ConsoleState.NORMAL),
                TacticalReading.known(ConsoleText.of("voidcraft.tactical.tractor.power",
                        ConsoleText.of(keyOf("voidcraft.tactical.power", emitter.power().name()))),
                        powerState(emitter.power())),
                TacticalReading.known(ConsoleText.of("voidcraft.tactical.tractor.heat",
                        ConsoleText.of(keyOf("voidcraft.tactical.tractor.alarm", emitter.alarm().name()))),
                        alarmState(emitter.alarm())),
                lastOf(emitter),
                keysOf(emitter, designated));
    }

    /** The one word for what an emitter is doing, most urgent first. */
    static TacticalReading stateOf(TractorEmitterReadiness emitter) {
        if (!emitter.operational()) {
            return word("voidcraft.tactical.tractor.state.offline", ConsoleState.CRITICAL);
        }
        if (emitter.linkMode().isPresent()) {
            TractorMode mode = emitter.linkMode().get();
            return word(keyOf("voidcraft.tactical.tractor.state", mode.name()), ConsoleState.SELECTED);
        }
        if (overheated(emitter)) {
            return word("voidcraft.tactical.tractor.state.overheated", ConsoleState.CRITICAL);
        }
        if (emitter.engaging()) {
            return word("voidcraft.tactical.tractor.state.engaging", ConsoleState.WARNING);
        }
        return word("voidcraft.tactical.tractor.state.idle", ConsoleState.NORMAL);
    }

    /** What the beam holds, only as this seat knows it. */
    static TacticalReading heldOf(TractorEmitterReadiness emitter) {
        return switch (emitter.relation()) {
            case NONE -> word("voidcraft.tactical.tractor.held.none", ConsoleState.DISABLED);
            case DESIGNATED -> TacticalReading.known(ConsoleText.of("voidcraft.tactical.tractor.held.designated",
                    emitter.contact().orElseThrow().value()), ConsoleState.SELECTED);
            case OTHER_CONTACT -> TacticalReading.known(ConsoleText.of("voidcraft.tactical.tractor.held.other",
                    emitter.contact().orElseThrow().value()), ConsoleState.NORMAL);
            case UNIDENTIFIED -> word("voidcraft.tactical.tractor.held.unidentified", ConsoleState.WARNING);
        };
    }

    /** Why the emitter last refused or let go, in the fault's own words. */
    static TacticalReading lastOf(TractorEmitterReadiness emitter) {
        if (emitter.lastFault().isEmpty()) {
            return word("voidcraft.tactical.tractor.last.none", ConsoleState.DISABLED);
        }
        var fault = emitter.lastFault().get();
        ConsoleState state = fault.isFault()
                ? (fault.breaksLink() ? ConsoleState.CRITICAL : ConsoleState.WARNING)
                : ConsoleState.NORMAL;
        return TacticalReading.known(ConsoleText.of("voidcraft.tactical.tractor.last",
                ConsoleText.of(keyOf("voidcraft.tactical.tractor.fault", fault.name()))), state);
    }

    /** The six keys: whether each could do anything now, and what its tooltip says. */
    static List<TacticalTractorView.Command> keysOf(TractorEmitterReadiness emitter, boolean designated) {
        List<TacticalTractorView.Command> keys = new ArrayList<>(TacticalTractorView.KeyKind.values().length);
        boolean holding = emitter.linkMode().isPresent();
        ConsoleText blocked = !emitter.operational()
                ? ConsoleText.of("voidcraft.tactical.tractor.key.offline")
                : overheated(emitter) ? ConsoleText.of("voidcraft.tactical.tractor.key.overheated") : null;
        ConsoleText aim = holding
                ? ConsoleText.of("voidcraft.tactical.tractor.key.linked")
                : ConsoleText.of(designated ? "voidcraft.tactical.tractor.key.at_designation"
                        : "voidcraft.tactical.tractor.key.at_boresight");
        for (TractorMode mode : List.of(TractorMode.HOLD, TractorMode.PULL, TractorMode.PUSH)) {
            ConsoleText does = ConsoleText.of(keyOf("voidcraft.tactical.tractor.does", mode.name()));
            keys.add(blocked != null
                    ? new TacticalTractorView.Command(false, blocked)
                    : new TacticalTractorView.Command(true,
                            ConsoleText.of("voidcraft.tactical.tractor.key.engage", does, aim)));
        }
        boolean releasable = holding || emitter.engaging();
        keys.add(new TacticalTractorView.Command(releasable, ConsoleText.of(releasable
                ? "voidcraft.tactical.tractor.key.release.tooltip"
                : "voidcraft.tactical.tractor.key.release.nothing")));
        int strength = emitter.strengthPermille();
        keys.add(strengthKey(strength, Math.max(100, strength - STRENGTH_STEP_PERMILLE),
                "voidcraft.tactical.tractor.key.weaker.lowest"));
        keys.add(strengthKey(strength, Math.min(1000, strength + STRENGTH_STEP_PERMILLE),
                "voidcraft.tactical.tractor.key.stronger.highest"));
        return keys;
    }

    private static TacticalTractorView.Command strengthKey(int from, int to, String atLimitKey) {
        if (from == to) {
            return new TacticalTractorView.Command(false, ConsoleText.of(atLimitKey));
        }
        return new TacticalTractorView.Command(true,
                ConsoleText.of("voidcraft.tactical.tractor.key.strength.tooltip", from / 10, to / 10));
    }

    private static boolean overheated(TractorEmitterReadiness emitter) {
        return emitter.alarm() == ThermalAlarmLevel.CRITICAL || emitter.alarm() == ThermalAlarmLevel.DAMAGING;
    }

    private static ConsoleState strainState(int strainPermille) {
        if (strainPermille >= 800) {
            return ConsoleState.CRITICAL;
        }
        return strainPermille >= 500 ? ConsoleState.WARNING : ConsoleState.NORMAL;
    }

    private static ConsoleState powerState(PowerFeed power) {
        return switch (power) {
            case IDLE -> ConsoleState.DISABLED;
            case FED -> ConsoleState.NORMAL;
            case SHORT -> ConsoleState.WARNING;
            case UNFED -> ConsoleState.CRITICAL;
        };
    }

    private static ConsoleState alarmState(ThermalAlarmLevel alarm) {
        return switch (alarm) {
            case NOMINAL -> ConsoleState.NORMAL;
            case WARNING -> ConsoleState.WARNING;
            case CRITICAL, DAMAGING -> ConsoleState.CRITICAL;
        };
    }

    private static TacticalReading word(String key, ConsoleState state) {
        return TacticalReading.known(ConsoleText.of(key), state);
    }

    private static String keyOf(String prefix, String constant) {
        return prefix + "." + constant.toLowerCase(Locale.ROOT);
    }
}
