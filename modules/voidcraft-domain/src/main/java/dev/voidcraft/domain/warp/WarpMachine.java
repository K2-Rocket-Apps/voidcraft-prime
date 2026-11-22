package dev.voidcraft.domain.warp;

import dev.voidcraft.model.warp.Warp.Check;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Intent;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #43's warp state machine (ADR-0171 D3), one ship at a time and pure: a record and the tick's facts in, a new
 * record and the effects for the runtime out. Nothing here touches the engine, the power system or a clock: the
 * runtime gathers {@link WarpFacts}, carries out {@link WarpEffect}s, and reports a move's completion with
 * {@link #departed} and {@link #placed}. That is what lets every guard, transition, abort and recovery be tested
 * without a server.
 *
 * <p>The life of a warp: ARM checks the route and the ship (VALIDATING), then the coils draw power into the field
 * (CHARGING) until it is full (READY). ENGAGE needs the field full, a slow ship and the crew's confirmation (the
 * bubble turns her down the lane itself); it spends the field once and spins up (ENGAGING), and then the bubble
 * carries her into the corridor (TRANSIT). Transit runs on the clock; at its end, or when it must stop, she is
 * placed at the lane point reached (ARRIVING or DROPPING_OUT), and the coils vent (COOLDOWN).
 */
public final class WarpMachine {

    private final WarpTuning tuning;

    /**
     * @param tuning the machine's numbers
     */
    public WarpMachine(WarpTuning tuning) {
        this.tuning = Objects.requireNonNull(tuning, "tuning");
    }

    /** @return the machine's numbers */
    public WarpTuning tuning() {
        return tuning;
    }

    /** Who pressed: the station role a command came from, as the station pipeline admitted it. */
    public enum Actor {
        /** The Helm (or a seat holding the Helm's NAVIGATION domain, such as a Conn seat). */
        HELM,
        /** Engineering (or a seat holding POWER). */
        ENGINEERING,
        /** The Captain's chair (COMMAND). */
        CAPTAIN,
        /** A server seat: the developer command, automation acting through the pipeline's own server grant. */
        SERVER
    }

    /** A transition's result: the new record, why a command was refused, and what the runtime is to do. */
    public record Step(WarpRecord record, Refusal refusal, List<WarpEffect> effects) {
        public Step {
            Objects.requireNonNull(record, "record");
            Objects.requireNonNull(refusal, "refusal");
            effects = List.copyOf(Objects.requireNonNull(effects, "effects"));
        }

        /** @return whether the command was accepted */
        public boolean accepted() {
            return refusal == Refusal.NONE;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Commands

    /**
     * Applies one crew command.
     *
     * @param record the ship's drive
     * @param intent what was asked
     * @param actor who asked
     * @param helmConfirms whether the Helm may confirm (the ship has no Engineering or Captain station to)
     * @param facts the tick's facts
     * @param tick the server tick
     * @return the result; a refusal leaves the record unchanged except for its last refusal
     */
    public Step command(WarpRecord record, Intent intent, Actor actor, boolean helmConfirms, WarpFacts facts,
            long tick) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(intent, "intent");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(facts, "facts");
        if (!allowed(intent, actor, helmConfirms)) {
            return refuse(record, Refusal.NOT_AUTHORISED);
        }
        if (record.state() == State.RECOVERING || record.state() == State.QUARANTINED) {
            return refuse(record, Refusal.UNAVAILABLE);
        }
        if (!facts.enabled() && intent != Intent.ABORT) {
            return refuse(record, Refusal.DISABLED);
        }
        return switch (intent) {
            case ARM -> arm(record, facts, tick);
            case RESUME, RETURN -> resume(record, intent == Intent.RETURN, facts, tick);
            case CONFIRM -> confirm(record, facts);
            case ENGAGE -> engage(record, facts, tick);
            case ABORT -> abort(record, tick);
        };
    }

    private static boolean allowed(Intent intent, Actor actor, boolean helmConfirms) {
        if (actor == Actor.SERVER) {
            return true;
        }
        return switch (intent) {
            case ARM, ENGAGE, RESUME, RETURN -> actor == Actor.HELM;
            case CONFIRM -> actor == Actor.ENGINEERING || actor == Actor.CAPTAIN
                    || (actor == Actor.HELM && helmConfirms);
            case ABORT -> true;
        };
    }

    private Step arm(WarpRecord record, WarpFacts facts, long tick) {
        if (record.state() == State.COOLDOWN) {
            return refuse(record, Refusal.COOLDOWN);
        }
        if (record.state().busy()) {
            return refuse(record, Refusal.BUSY);
        }
        Refusal route = routeRefusal(facts);
        if (route != Refusal.NONE) {
            return refuse(record, route);
        }
        return begin(record, facts.route().warpLeg().orElseThrow(), tick);
    }

    private Step resume(WarpRecord record, boolean back, WarpFacts facts, long tick) {
        if (record.state() == State.COOLDOWN) {
            return refuse(record, Refusal.COOLDOWN);
        }
        if (record.state().busy()) {
            return refuse(record, Refusal.BUSY);
        }
        if (record.interrupted().isEmpty()) {
            return refuse(record, Refusal.NOTHING_TO_RESUME);
        }
        WarpLeg dropped = record.interrupted().orElseThrow();
        WarpLeg leg = back ? dropped.returnedFrom(dropped.startPermille()) : dropped;
        return begin(record, leg, tick);
    }

    private Step begin(WarpRecord record, WarpLeg leg, long tick) {
        WarpRecord.Builder b = record.edit().to(State.VALIDATING, tick);
        b.request = record.request() + 1;
        b.leg = Optional.of(leg);
        b.confirmed = false;
        b.transitStart = 0;
        b.transitTicks = 0;
        b.reached = leg.startPermille();
        b.dropCause = DropCause.NONE;
        b.refusal = Refusal.NONE;
        b.lowPower = 0;
        b.spent = 0;
        return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.Alert(
                "Warp drive armed for " + leg.toName() + ". Checking her systems.")));
    }

    private Step confirm(WarpRecord record, WarpFacts facts) {
        if (record.state() != State.VALIDATING && record.state() != State.CHARGING
                && record.state() != State.READY) {
            return refuse(record, record.state().busy() ? Refusal.TOO_LATE : Refusal.NOTHING_ARMED);
        }
        Refusal held = shipRefusal(record, facts);
        if (held != Refusal.NONE) {
            return refuse(record, held);
        }
        WarpRecord.Builder b = record.edit();
        b.confirmed = true;
        b.refusal = Refusal.NONE;
        return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.Alert("Engineering confirms the warp drive.")));
    }

    private Step engage(WarpRecord record, WarpFacts facts, long tick) {
        if (record.state() != State.READY) {
            Refusal why = switch (record.state()) {
                case IDLE -> Refusal.NO_ROUTE;
                case COOLDOWN -> Refusal.COOLDOWN;
                case VALIDATING, CHARGING -> Refusal.NOT_CHARGED;
                default -> Refusal.BUSY;
            };
            return refuse(record, why);
        }
        Refusal held = readiness(record, facts);
        if (held != Refusal.NONE) {
            return refuse(record, held);
        }
        WarpRecord.Builder b = record.edit().to(State.ENGAGING, tick);
        b.spent = record.chargeWattTicks();
        b.charge = 0;
        b.refusal = Refusal.NONE;
        WarpLeg leg = record.leg().orElseThrow();
        b.transitTicks = Math.max(1, facts.drive().transitTicks());
        return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.BeginEngage(b.request, b.spent),
                new WarpEffect.Alert("Engaging. Warp to " + leg.toName() + ".")));
    }

    private Step abort(WarpRecord record, long tick) {
        return switch (record.state()) {
            case IDLE, COOLDOWN -> refuse(record, Refusal.NOTHING_TO_ABORT);
            case VALIDATING, CHARGING, READY -> standDown(record, Refusal.NONE, tick, "Warp aborted. The field is "
                    + "bleeding off.");
            case ENGAGING -> {
                if (tick - record.sinceTick() >= tuning.spinUpTicks()) {
                    yield refuse(record, Refusal.TOO_LATE);
                }
                // Spun down before the bubble formed: the spent field vents, it is not refunded.
                WarpRecord.Builder b = record.edit().to(State.COOLDOWN, tick);
                b.confirmed = false;
                b.refusal = Refusal.NONE;
                yield new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.Alert(
                        "Warp aborted during spin-up. The field vented.")));
            }
            case TRANSIT -> {
                WarpRecord.Builder b = record.edit();
                b.reached = reachedAt(record, tick);
                yield dropOut(b.build(), DropCause.ABORTED, tick);
            }
            default -> refuse(record, Refusal.TOO_LATE);
        };
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The tick

    /**
     * Advances the drive by one tick.
     *
     * @param record the ship's drive
     * @param facts the tick's facts, including what the coils were served on the last solve
     * @param tick the server tick
     * @return the result (its refusal is always {@link Refusal#NONE}; a held drive names why in its record)
     */
    public Step tick(WarpRecord record, WarpFacts facts, long tick) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(facts, "facts");
        return switch (record.state()) {
            case IDLE -> idle(record, facts);
            case VALIDATING -> validating(record, facts, tick);
            case CHARGING, READY -> charging(record, facts, tick);
            case ENGAGING -> engaging(record, tick);
            case TRANSIT -> transit(record, facts, tick);
            case COOLDOWN -> cooldown(record, facts, tick);
            case DROPPING_OUT, ARRIVING, RECOVERING, QUARANTINED -> new Step(record, Refusal.NONE, List.of());
        };
    }

    private Step idle(WarpRecord record, WarpFacts facts) {
        if (record.chargeWattTicks() == 0 && record.heatMicro() == 0) {
            return new Step(record, Refusal.NONE, List.of());
        }
        WarpRecord.Builder b = record.edit();
        bleed(b, facts);
        cool(b, facts, tuning.idleCoolingFactor());
        return new Step(b.build(), Refusal.NONE, List.of());
    }

    private Step validating(WarpRecord record, WarpFacts facts, long tick) {
        Refusal held = continuing(record, facts);
        if (held == Refusal.NONE) {
            held = shipRefusal(record, facts);
        }
        if (held != Refusal.NONE) {
            return standDown(record, held, tick, "Warp drive cannot arm: " + held.text() + ".");
        }
        WarpRecord.Builder b = record.edit().to(State.CHARGING, tick);
        return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.DemandPower(facts.drive().chargeWatts()),
                new WarpEffect.Alert("Warp coils charging.")));
    }

    private Step charging(WarpRecord record, WarpFacts facts, long tick) {
        Refusal stop = continuing(record, facts);
        if (stop != Refusal.NONE) {
            return standDown(record, stop, tick, "Warp drive stood down: " + stop.text() + ".");
        }
        WarpRecord.Builder b = record.edit();
        long required = Math.max(1, facts.drive().requiredWattTicks());
        long served = facts.drive().servedWatts();
        // Credit only what was served, never what was asked, and never past a full field.
        long credited = Math.min(served, Math.max(0, required - b.charge));
        b.charge += credited;
        b.served += served;
        heat(b, served, facts);
        cool(b, facts, 1);
        Refusal held = shipRefusal(record, facts);
        if (held == Refusal.NONE && b.heat >= WarpRecord.HEAT_LIMIT) {
            held = Refusal.COIL_OVERHEATED;
        }
        List<WarpEffect> effects = new ArrayList<>();
        if (held != Refusal.NONE) {
            // A soft hold: no power is drawn, the field bleeds, and the crew sees why. A confirmation does not
            // survive a change in what it confirmed.
            if (b.refusal != held) {
                effects.add(new WarpEffect.Alert("Warp drive holding: " + held.text() + "."));
            }
            b.refusal = held;
            b.confirmed = false;
            bleed(b, facts);
            if (b.state == State.READY && b.charge < required) {
                b.to(State.CHARGING, tick);
            }
            return new Step(b.build(), Refusal.NONE, effects);
        }
        b.refusal = Refusal.NONE;
        if (b.charge >= required) {
            if (b.state != State.READY) {
                b.to(State.READY, tick);
                effects.add(new WarpEffect.Alert("Warp field charged. Awaiting Engineering's confirmation."));
            }
            // A full field is held by the sustain load; short of it, it bleeds.
            effects.add(new WarpEffect.DemandPower(facts.drive().sustainWatts()));
            if (facts.drive().servedWatts() < tuning.lowPowerFraction() * facts.drive().sustainWatts()) {
                bleed(b, facts);
                b.to(State.CHARGING, tick);
            }
        } else {
            effects.add(new WarpEffect.DemandPower(facts.drive().chargeWatts()));
        }
        return new Step(b.build(), Refusal.NONE, effects);
    }

    private Step engaging(WarpRecord record, long tick) {
        if (tick - record.sinceTick() == tuning.spinUpTicks()) {
            return new Step(record, Refusal.NONE, List.of(new WarpEffect.MoveToCorridor(record.request())));
        }
        return new Step(record, Refusal.NONE, List.of());
    }

    private Step transit(WarpRecord record, WarpFacts facts, long tick) {
        WarpRecord.Builder b = record.edit();
        long sustain = facts.drive().sustainWatts();
        long served = facts.drive().servedWatts();
        b.served += served;
        heat(b, served, facts);
        cool(b, facts, 1);
        b.lowPower = served < tuning.lowPowerFraction() * sustain ? b.lowPower + 1 : 0;
        b.reached = reachedAt(record, tick);
        DropCause cause = DropCause.NONE;
        if (facts.drive().coils() == 0) {
            cause = DropCause.COIL_LOST;
        } else if (facts.core().scrammed() || !facts.core().producing()) {
            cause = DropCause.CORE_LOST;
        } else if (b.heat >= WarpRecord.HEAT_LIMIT) {
            cause = DropCause.COIL_OVERHEAT;
        } else if (b.lowPower >= tuning.lowPowerDropTicks()) {
            cause = DropCause.POWER_LOST;
        }
        if (cause != DropCause.NONE && b.reached < 1000) {
            return dropOut(b.build(), cause, tick);
        }
        if (b.reached >= 1000) {
            if (!facts.destinationAvailable()) {
                return dropOut(b.build(), DropCause.DESTINATION_LOST, tick);
            }
            b.to(State.ARRIVING, tick);
            b.reached = 1000;
            return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.MoveToLanePoint(record.request(), 1000,
                    true, DropCause.NONE)));
        }
        return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.DemandPower(sustain)));
    }

    private Step cooldown(WarpRecord record, WarpFacts facts, long tick) {
        WarpRecord.Builder b = record.edit();
        cool(b, facts, tuning.idleCoolingFactor());
        bleed(b, facts);
        if (b.heat <= tuning.cooldownHeatMicro()) {
            b.to(State.IDLE, tick);
            return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.Alert("Warp coils cooled. The drive is "
                    + "ready to arm.")));
        }
        return new Step(b.build(), Refusal.NONE, List.of());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Interdiction and the runtime's reports

    /**
     * A hazard or interdiction hook pulls her out of transit now.
     *
     * @param record the ship's drive
     * @param tick the server tick
     * @return the drop-out, or no change when she is not in transit
     */
    public Step interdict(WarpRecord record, long tick) {
        if (record.state() != State.TRANSIT) {
            return new Step(record, Refusal.NONE, List.of());
        }
        WarpRecord.Builder b = record.edit();
        b.reached = reachedAt(record, tick);
        return dropOut(b.build(), DropCause.INTERDICTED, tick);
    }

    /**
     * Records that she has passed her hazards up to a fraction of the lane (Issue #43, ADR-0171 D7): a hazard fires
     * once, when her run crosses it, and this is what was crossed. Saved with the hazard's own effect.
     *
     * @param record the ship's drive
     * @param reached how far along the lane her hazards have fired, permille
     * @return the record; unchanged when she is not in transit or has already passed that far
     */
    public WarpRecord passed(WarpRecord record, int reached) {
        if (record.state() != State.TRANSIT || reached <= record.reachedPermille()) {
            return record;
        }
        WarpRecord.Builder b = record.edit();
        b.reached = Math.min(1000, reached);
        return b.build();
    }

    /**
     * Turbulence (Issue #43, ADR-0171 D7): the field shakes and her coils take heat at once, up to the record's
     * ceiling. Past the coils' limit, her next tick drops her out as an overheat would.
     *
     * @param record the ship's drive
     * @param heatMicro the heat taken, millionths of the coils' limit
     * @return the record with the heat; unchanged when she is not in transit
     */
    public Step turbulence(WarpRecord record, long heatMicro) {
        if (record.state() != State.TRANSIT || heatMicro <= 0) {
            return new Step(record, Refusal.NONE, List.of());
        }
        WarpRecord.Builder b = record.edit();
        b.heat = Math.min(WarpRecord.HEAT_CEILING, record.heatMicro() + heatMicro);
        return new Step(b.build(), Refusal.NONE, List.of());
    }

    /**
     * Drag (Issue #43, ADR-0171 D7): the rest of the transit lasts {@code percent} longer. Her place on the lane is
     * kept: the leg is rebased at the fraction she has reached, transit restarts on this tick, and only what remains
     * is lengthened, so progress never runs backwards.
     *
     * @param record the ship's drive
     * @param percent how much longer, 1 to 200
     * @param tick the server tick
     * @return the record with the longer transit; unchanged when she is not in transit
     */
    public Step drag(WarpRecord record, int percent, long tick) {
        if (record.state() != State.TRANSIT || percent <= 0) {
            return new Step(record, Refusal.NONE, List.of());
        }
        WarpLeg leg = record.leg().orElseThrow();
        long total = Math.max(1, record.transitTicks());
        long elapsed = Math.min(total, Math.max(0, tick - record.transitStartTick()));
        int reached = reachedAt(record, tick);
        if (reached >= 999) {
            return new Step(record, Refusal.NONE, List.of());
        }
        // The leg is rebased at her place: it starts where she is, transit restarts on this tick, and only the rest
        // is lengthened. Her place is the same on this tick and runs on from it, so progress never runs backwards.
        long remaining = total - elapsed;
        WarpRecord.Builder b = record.edit();
        b.leg = Optional.of(new WarpLeg(leg.lane(), leg.from(), leg.to(), leg.routeDigest(), leg.distanceMetres(),
                reached, leg.fromName(), leg.toName()));
        b.transitStart = tick;
        b.transitTicks = Math.max(1, remaining + remaining * Math.min(200, percent) / 100);
        b.reached = reached;
        return new Step(b.build(), Refusal.NONE, List.of());
    }

    /**
     * The runtime moved her into her corridor slot: transit begins on this tick.
     *
     * @param record the ship's drive
     * @param request the warp the move was for
     * @param tick the server tick
     * @return the record in transit; unchanged when the report is for another warp or she is not engaging
     */
    public Step departed(WarpRecord record, long request, long tick) {
        if (record.state() != State.ENGAGING || record.request() != request) {
            return new Step(record, Refusal.NONE, List.of());
        }
        WarpRecord.Builder b = record.edit().to(State.TRANSIT, tick);
        b.transitStart = tick;
        b.lowPower = 0;
        return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.Alert("We are at warp.")));
    }

    /**
     * The runtime placed her at her lane point: the warp is over, and the coils vent.
     *
     * @param record the ship's drive
     * @param request the warp the move was for
     * @param tick the server tick
     * @return the record cooling down; unchanged when the report is for another warp or she is not being placed
     */
    public Step placed(WarpRecord record, long request, long tick) {
        if ((record.state() != State.ARRIVING && record.state() != State.DROPPING_OUT)
                || record.request() != request) {
            return new Step(record, Refusal.NONE, List.of());
        }
        boolean arrived = record.state() == State.ARRIVING;
        WarpRecord.Builder b = record.edit().to(State.COOLDOWN, tick);
        b.confirmed = false;
        WarpLeg leg = record.leg().orElseThrow();
        b.interrupted = arrived ? Optional.empty() : Optional.of(leg.resumedAt(record.reachedPermille()));
        String text = arrived ? "Dropping out of warp. Welcome to " + leg.toName() + "."
                : String.format(java.util.Locale.ROOT, "Out of warp %d%% along the lane to %s (%s).",
                        record.reachedPermille() / 10, leg.toName(), describe(record.dropCause()));
        return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.Alert(text)));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Guards

    /**
     * The guards checklist the crew sees, for a drive holding a leg (or about to arm one).
     *
     * @param record the ship's drive
     * @param facts the tick's facts
     * @return every check, in the order the drive applies them
     */
    public List<Check> checklist(WarpRecord record, WarpFacts facts) {
        boolean midLane = record.leg().map(leg -> leg.routeDigest() == 0).orElse(false);
        List<Check> checks = new ArrayList<>();
        if (!midLane) {
            Refusal route = routeRefusal(facts);
            checks.add(new Check(Refusal.NO_ROUTE, route == Refusal.NONE));
        }
        checks.add(new Check(Refusal.NO_DRIVE, facts.drive().coils() > 0 && facts.drive().damaged() == 0));
        checks.add(new Check(Refusal.CORE_OFFLINE, facts.core().producing() && !facts.core().overheated()
                && !facts.core().coolingFailed()));
        checks.add(new Check(Refusal.INSUFFICIENT_POWER, !record.state().busy() || record.state() == State.READY
                || facts.drive().servedWatts() >= tuning.lowPowerFraction() * facts.drive().chargeWatts()));
        checks.add(new Check(Refusal.COIL_OVERHEATED, record.heatMicro() < WarpRecord.HEAT_LIMIT));
        checks.add(new Check(Refusal.NAVIGATION_LOST, facts.navigationOk()));
        checks.add(new Check(Refusal.UNSAFE_CONDITION, !facts.critical() && !facts.destroyed()));
        checks.add(new Check(Refusal.BLOCKED, facts.blockers().isEmpty() && !facts.policyHold()));
        checks.add(new Check(Refusal.IN_GRAVITY_WELL, facts.inSpace() && !facts.inGravityWell()));
        checks.add(new Check(Refusal.DESTINATION_UNAVAILABLE, facts.destinationAvailable()));
        checks.add(new Check(Refusal.NOT_CHARGED, record.state() == State.READY));
        checks.add(new Check(Refusal.TOO_FAST, facts.speedMetresPerSecond() <= tuning.maxEngageSpeed()));
        checks.add(new Check(Refusal.NOT_CONFIRMED, record.confirmed()));
        return checks;
    }

    /** What is wrong with the route for arming, or NONE: its status, then whether it offers a leg from here. */
    static Refusal routeRefusal(WarpFacts facts) {
        WarpFacts.RouteFact route = facts.route();
        return switch (route.status()) {
            case NONE -> Refusal.NO_ROUTE;
            case STALE -> Refusal.ROUTE_STALE;
            case SUPERSEDED -> Refusal.ROUTE_SUPERSEDED;
            case CURRENT -> !route.hasWarpLeg() ? Refusal.NO_WARP_LEG
                    : route.warpLeg().isEmpty() ? Refusal.NOT_AT_LEG_START : Refusal.NONE;
        };
    }

    /**
     * What stops a leg in hand from going on at all, or NONE: the route has gone or changed lane (a mid-lane leg needs
     * no route), she has no drive or left open space, or she is destroyed or held by policy. These stand the drive
     * down; everything else only holds it.
     */
    private static Refusal continuing(WarpRecord record, WarpFacts facts) {
        if (!facts.enabled()) {
            return Refusal.DISABLED;
        }
        if (facts.destroyed()) {
            return Refusal.DESTROYED;
        }
        if (facts.policyHold()) {
            return Refusal.POLICY;
        }
        if (!facts.inSpace()) {
            return Refusal.NOT_IN_SPACE;
        }
        if (facts.drive().coils() == 0) {
            return Refusal.NO_DRIVE;
        }
        WarpLeg leg = record.leg().orElseThrow();
        if (leg.routeDigest() == 0) {
            return Refusal.NONE;
        }
        Refusal route = routeRefusal(facts);
        if (route != Refusal.NONE) {
            return route;
        }
        WarpLeg offered = facts.route().warpLeg().orElseThrow();
        boolean sameLane = offered.lane().equals(leg.lane()) && offered.from().equals(leg.from())
                && offered.to().equals(leg.to());
        return sameLane ? Refusal.NONE : Refusal.ROUTE_SUPERSEDED;
    }

    /** What holds the drive where it is (it does not stand down), or NONE. */
    private static Refusal shipRefusal(WarpRecord record, WarpFacts facts) {
        if (facts.drive().damaged() > 0) {
            return Refusal.COIL_DAMAGED;
        }
        if (record.heatMicro() >= WarpRecord.HEAT_LIMIT) {
            return Refusal.COIL_OVERHEATED;
        }
        if (!facts.core().producing()) {
            return Refusal.CORE_OFFLINE;
        }
        if (facts.core().coolingFailed()) {
            return Refusal.COOLING_FAILED;
        }
        if (facts.core().overheated()) {
            return Refusal.CORE_OVERHEATED;
        }
        if (!facts.navigationOk()) {
            return Refusal.NAVIGATION_LOST;
        }
        if (facts.critical()) {
            return Refusal.UNSAFE_CONDITION;
        }
        if (!facts.blockers().isEmpty()) {
            return Refusal.BLOCKED;
        }
        if (facts.inGravityWell()) {
            return Refusal.IN_GRAVITY_WELL;
        }
        if (!facts.destinationAvailable()) {
            return Refusal.DESTINATION_UNAVAILABLE;
        }
        return Refusal.NONE;
    }

    /** What stops ENGAGE now, or NONE: the holds, then the field, the bubble, speed and confirmation. */
    private Refusal readiness(WarpRecord record, WarpFacts facts) {
        Refusal stop = continuing(record, facts);
        if (stop != Refusal.NONE) {
            return stop;
        }
        Refusal held = shipRefusal(record, facts);
        if (held != Refusal.NONE) {
            return held;
        }
        if (record.chargeWattTicks() < Math.max(1, facts.drive().requiredWattTicks())) {
            return Refusal.NOT_CHARGED;
        }
        if (facts.bubbleFull()) {
            return Refusal.BUBBLE_FULL;
        }
        if (facts.speedMetresPerSecond() > tuning.maxEngageSpeed()) {
            return Refusal.TOO_FAST;
        }
        if (!record.confirmed()) {
            return Refusal.NOT_CONFIRMED;
        }
        return Refusal.NONE;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Helpers

    /**
     * How far along her leg's lane the drive has got by a tick in transit: her leg's start, plus the share of the rest
     * the elapsed ticks are of the whole transit. A pure function of the journal's start tick, so a restart gives the
     * same answer.
     *
     * @param record a drive in transit
     * @param tick the server tick
     * @return permille along the lane, from its start system
     */
    public static int reachedAt(WarpRecord record, long tick) {
        WarpLeg leg = record.leg().orElseThrow();
        long elapsed = Math.max(0, tick - record.transitStartTick());
        long total = Math.max(1, record.transitTicks());
        if (elapsed >= total) {
            return 1000;
        }
        return (int) Math.min(1000, leg.startPermille() + (1000L - leg.startPermille()) * elapsed / total);
    }

    /**
     * @param record a drive in transit
     * @param tick the server tick
     * @return ticks left to arrival, never negative
     */
    public static long ticksLeft(WarpRecord record, long tick) {
        return Math.max(0, record.transitStartTick() + record.transitTicks() - tick);
    }

    private Step dropOut(WarpRecord record, DropCause cause, long tick) {
        WarpRecord.Builder b = record.edit().to(State.DROPPING_OUT, tick);
        b.dropCause = cause;
        b.reached = Math.min(999, record.reachedPermille());
        return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.Alert("Emergency drop out of warp: "
                + describe(cause) + "."), new WarpEffect.MoveToLanePoint(record.request(), b.reached, false, cause)));
    }

    private Step standDown(WarpRecord record, Refusal why, long tick, String text) {
        WarpRecord.Builder b = record.edit().to(State.IDLE, tick);
        b.confirmed = false;
        b.refusal = why;
        return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.Alert(text)));
    }

    private void bleed(WarpRecord.Builder b, WarpFacts facts) {
        long required = Math.max(1, facts.drive().requiredWattTicks());
        long perTick = Math.max(1, required * tuning.bleedPermillePerSecond() / 1000 / 20);
        b.charge = Math.max(0, b.charge - perTick);
    }

    private static void heat(WarpRecord.Builder b, long servedWatts, WarpFacts facts) {
        long rated = Math.max(1, facts.drive().chargeWatts());
        long added;
        try {
            added = Math.multiplyExact(servedWatts, facts.drive().heatMicroAtRated()) / rated;
        } catch (ArithmeticException overflow) {
            added = WarpRecord.HEAT_CEILING;
        }
        b.heat = Math.min(WarpRecord.HEAT_CEILING, b.heat + Math.min(added, WarpRecord.HEAT_CEILING));
    }

    private static void cool(WarpRecord.Builder b, WarpFacts facts, int factor) {
        b.heat = Math.max(0, b.heat - facts.drive().coolingMicroPerTick() * factor);
    }

    private static Step refuse(WarpRecord record, Refusal refusal) {
        return new Step(record, refusal, List.of());
    }

    /**
     * @param cause why a transit ended early
     * @return a few words for the crew
     */
    public static String describe(DropCause cause) {
        return switch (cause) {
            case NONE -> "arrived";
            case ABORTED -> "aborted from the bridge";
            case POWER_LOST -> "the coils lost power";
            case COIL_OVERHEAT -> "the coils overheated";
            case COIL_LOST -> "a warp coil was lost";
            case CORE_LOST -> "the warp core went offline";
            case INTERDICTED -> "something pulled us out";
            case RECOVERY -> "the drive was restarted";
            case DESTINATION_LOST -> "the destination could not take us";
        };
    }
}
