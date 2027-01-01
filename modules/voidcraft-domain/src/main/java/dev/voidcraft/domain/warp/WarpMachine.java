package dev.voidcraft.domain.warp;

import dev.voidcraft.model.warp.Warp.Check;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Intent;
import dev.voidcraft.model.warp.Warp.Kind;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import dev.voidcraft.model.warp.WarpFactors;
import dev.voidcraft.model.alert.ShipAlertKind;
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
 *
 * <p>ADR-0171 Amendment 5, the emergency override: EMERGENCY (the Captain's, or a Helm with no Captain seated) arms
 * the route's leg, or switches a warp already being prepared without losing its field, into emergency mode for that
 * one attempt. The attempt then skips every {@link Refusal#overridable() procedural} restriction (Engineering's
 * confirmation, critical condition, a mission kill, damaged coils, reactor heat warnings, the cooldown threshold) and
 * keeps every physical one, counts only the coils that work, is checked again through the spin-up, and in transit drops
 * out when its last working coil is lost. The same lifecycle, the same field, the same power, heat and hazards.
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

    /**
     * Who on her may order what, beyond the station pipeline's role and lease (ADR-0171 D4 and Amendment 5).
     *
     * @param helmConfirms whether the Helm may confirm: nobody sits at Engineering or in the Captain's chair
     * @param helmCommands whether the Helm may authorise an emergency warp: nobody sits in the Captain's chair
     */
    public record Authority(boolean helmConfirms, boolean helmCommands) {
        public Authority {
            if (helmConfirms && !helmCommands) {
                throw new IllegalArgumentException("nobody at Engineering or in the chair means nobody in the chair");
            }
        }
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
        // Nobody at Engineering or in the chair: the Helm may confirm and authorise. Otherwise the Helm authorises
        // nothing, which is the conservative reading of a caller that does not say whether the chair is taken.
        return command(record, intent, actor, new Authority(helmConfirms, helmConfirms), facts, tick);
    }

    /**
     * Applies one crew command (ADR-0171 Amendment 5's form, which says who may authorise an emergency warp).
     *
     * @param record the ship's drive
     * @param intent what was asked
     * @param actor who asked
     * @param authority what her Helm may do, from who sits where on her
     * @param facts the tick's facts
     * @param tick the server tick
     * @return the result; a refusal leaves the record unchanged except for its last refusal
     */
    public Step command(WarpRecord record, Intent intent, Actor actor, Authority authority, WarpFacts facts,
            long tick) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(intent, "intent");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(authority, "authority");
        Objects.requireNonNull(facts, "facts");
        if (!allowed(intent, actor, authority, record)) {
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
            case EMERGENCY -> emergency(record, facts, tick);
            case NORMAL, TRANSWARP, RIPTIDE -> select(record, intent.kind(), facts);
        };
    }

    /**
     * ADR-0185: sets the warp factor she flies at, from the Helm or the Captain. Accepted before she spins up and in
     * transit, where only the rest of the lane is flown at the new factor; refused while she spins up, drops out or
     * arrives. A factor past her top (her coils', held to her core's) is refused, never quietly lowered.
     *
     * @param record the ship's drive
     * @param factor the factor asked for, 1 to 9
     * @param actor who asked
     * @param facts the tick's facts
     * @param tick the server tick
     * @return the result
     */
    public Step factor(WarpRecord record, int factor, Actor actor, WarpFacts facts, long tick) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(facts, "facts");
        if (factor < WarpFactors.MIN || factor > WarpFactors.MAX) {
            throw new IllegalArgumentException("a warp factor is 1 to 9, not " + factor);
        }
        if (actor == Actor.ENGINEERING) {
            return refuse(record, Refusal.NOT_AUTHORISED);
        }
        if (record.state() == State.RECOVERING || record.state() == State.QUARANTINED) {
            return refuse(record, Refusal.UNAVAILABLE);
        }
        if (!facts.enabled()) {
            return refuse(record, Refusal.DISABLED);
        }
        if (record.state() == State.ENGAGING || record.state() == State.DROPPING_OUT
                || record.state() == State.ARRIVING) {
            return refuse(record, Refusal.TOO_LATE);
        }
        if (factor > facts.topFactor(record.way())) {
            return refuse(record, Refusal.FACTOR_TOO_HIGH);
        }
        if (record.factor() == factor) {
            return new Step(record, Refusal.NONE, List.of());
        }
        int before = effectiveFactor(record, facts);
        WarpRecord.Builder b = record.edit();
        b.factor = factor;
        if (record.state() == State.TRANSIT && before != factor) {
            long total = Math.max(1, record.transitTicks());
            long remaining = total - Math.min(total, Math.max(0, tick - record.transitStartTick()));
            rebase(b, record, tick, Math.max(1, Math.round(remaining * WarpFactors.speed(before)
                    / WarpFactors.speed(factor))));
        }
        return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.Alert("Warp factor " + factor + ".")));
    }

    /**
     * ADR-0185: the factor she flies at: her crew's, or her top when they chose none, never past her top.
     *
     * @param record the ship's drive
     * @param facts the tick's facts
     * @return the factor, 1 to 9
     */
    public static int effectiveFactor(WarpRecord record, WarpFacts facts) {
        return WarpFactors.clamp(record.factor(), facts.topFactor(record.way()));
    }

    private static boolean allowed(Intent intent, Actor actor, Authority authority, WarpRecord record) {
        if (actor == Actor.SERVER) {
            return true;
        }
        return switch (intent) {
            case ARM, RESUME, RETURN -> actor == Actor.HELM;
            case NORMAL, TRANSWARP, RIPTIDE -> actor == Actor.HELM || actor == Actor.CAPTAIN;
            // The Captain who authorised an emergency warp may also take her into it (a bridge with nobody at the
            // Helm); an ordinary warp is engaged by the Helm alone.
            case ENGAGE -> actor == Actor.HELM || (actor == Actor.CAPTAIN && record.emergency());
            case CONFIRM -> actor == Actor.ENGINEERING || actor == Actor.CAPTAIN
                    || (actor == Actor.HELM && authority.helmConfirms());
            case ABORT -> true;
            // A command decision: the Captain's, or the Helm's on a ship with nobody in the Captain's chair. Never
            // Engineering's, whose sign-off is the thing being overridden.
            case EMERGENCY -> actor == Actor.CAPTAIN || (actor == Actor.HELM && authority.helmCommands());
        };
    }

    /**
     * Picks the way she goes to warp, between warps only (ADR-0185: a field is charged for one drive, so the drive
     * cannot change once she is armed). Transwarp and Riptide need their working core.
     */
    private Step select(WarpRecord record, Kind kind, WarpFacts facts) {
        if (record.state().inWarp()) {
            return refuse(record, Refusal.TOO_LATE);
        }
        if (record.kind() == kind) {
            return new Step(record, Refusal.NONE, List.of());
        }
        if (record.state().busy()) {
            return refuse(record, Refusal.BUSY);
        }
        if (!facts.driveCores().available(kind)) {
            return refuse(record, Refusal.NO_DRIVE_CORE);
        }
        WarpRecord.Builder b = record.edit();
        b.kind = kind;
        return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.Alert(switch (kind) {
            case NORMAL -> "Warp drive set to normal warp.";
            case TRANSWARP -> "Warp drive set to transwarp.";
            case RIPTIDE -> "Warp drive set to Riptide.";
        } + (record.emergency() ? " This emergency warp stays a normal one." : ""))));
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
        if (!facts.driveCores().available(record.kind())) {
            return refuse(record, Refusal.NO_DRIVE_CORE);
        }
        if (!facts.laneFlownBy(facts.route().warpLeg().orElseThrow(), record.kind())) {
            return refuse(record, Refusal.NEEDS_TRANSWARP);
        }
        return begin(record, facts.route().warpLeg().orElseThrow(), facts, tick);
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
        if (!facts.driveCores().available(record.kind())) {
            return refuse(record, Refusal.NO_DRIVE_CORE);
        }
        WarpLeg dropped = record.interrupted().orElseThrow();
        WarpLeg leg = back ? dropped.returnedFrom(dropped.startPermille()) : dropped;
        if (!facts.laneFlownBy(leg, record.kind())) {
            // ADR-0194: out on a lane only Transwarp flies, she goes on or back by Transwarp alone.
            return refuse(record, Refusal.NEEDS_TRANSWARP);
        }
        return begin(record, leg, facts, tick);
    }

    /**
     * Starts an attempt: the next request, the leg, and (ADR-0185) the class of the core her chosen drive goes by,
     * empty for Warp, or for an emergency warp whose drive has no working core, which then goes by Warp.
     */
    private Step begin(WarpRecord record, WarpLeg leg, WarpFacts facts, long tick) {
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
        b.emergency = false;
        b.coreAtArm = facts.driveCores().grade(record.kind());
        return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.Alert(
                "Warp drive armed for " + leg.toName() + ". Checking her systems.")));
    }

    /**
     * ADR-0171 Amendment 5: the emergency override. From IDLE or COOLDOWN (the cooldown's threshold is procedure; the
     * coils' heat limit is still checked) it arms the route's leg in emergency mode. While a warp is being prepared
     * (VALIDATING, CHARGING, READY) it switches that attempt to emergency mode where it stands: the field it holds is
     * kept. It is refused for anything physical, so the crew hear at once what still stops her.
     */
    private Step emergency(WarpRecord record, WarpFacts facts, long tick) {
        switch (record.state()) {
            case IDLE, COOLDOWN -> {
                Refusal route = routeRefusal(facts);
                if (route != Refusal.NONE) {
                    return refuse(record, route);
                }
                Refusal block = physicalBlock(record, facts);
                if (block != Refusal.NONE) {
                    return refuse(record, block);
                }
                if (!facts.laneFlownBy(facts.route().warpLeg().orElseThrow(), record.kind())) {
                    // ADR-0194: an emergency warp that would go by Warp for want of a core cannot take this lane.
                    return refuse(record, Refusal.NEEDS_TRANSWARP);
                }
                Step armed = begin(record, facts.route().warpLeg().orElseThrow(), facts, tick);
                WarpRecord.Builder b = armed.record().edit();
                b.emergency = true;
                List<WarpEffect> effects = new ArrayList<>(authorised(record, facts));
                effects.add(new WarpEffect.Alert("Emergency warp armed for " + armed.record().leg().orElseThrow()
                        .toName() + ". Checking what she has left."));
                return new Step(b.build(), Refusal.NONE, effects);
            }
            case VALIDATING, CHARGING, READY -> {
                if (record.emergency()) {
                    // Already authorised for this attempt: nothing to change, nothing to repeat.
                    return new Step(record, Refusal.NONE, List.of());
                }
                Refusal block = physicalBlock(record, facts);
                if (block != Refusal.NONE) {
                    return refuse(record, block);
                }
                if (record.leg().isPresent() && !facts.laneFlownBy(record.leg().get(), record.kind())) {
                    // ADR-0194: her core is gone and the fallback, Warp, does not fly this lane.
                    return refuse(record, Refusal.NEEDS_TRANSWARP);
                }
                WarpRecord.Builder b = record.edit();
                b.emergency = true;
                b.refusal = Refusal.NONE;
                b.lowPower = 0;
                if (!facts.driveCores().available(record.kind())) {
                    // ADR-0185: her chosen drive's core is gone, so this emergency warp goes by Warp.
                    b.coreAtArm = Optional.empty();
                }
                List<WarpEffect> effects = new ArrayList<>(authorised(record, facts));
                if (record.state() == State.CHARGING) {
                    effects.add(new WarpEffect.Alarm(ShipAlertKind.EMERGENCY_WARP_CHARGING));
                    effects.add(new WarpEffect.Alert("EMERGENCY WARP FIELD CHARGING. The field she holds is kept."));
                } else if (record.state() == State.READY) {
                    effects.add(new WarpEffect.Alert("The emergency warp field is charged. The Helm may engage."));
                }
                return new Step(b.build(), Refusal.NONE, effects);
            }
            default -> {
                return refuse(record, Refusal.BUSY);
            }
        }
    }

    /** The authorisation's alarms and lines: always the warning, the override when Engineering had not confirmed. */
    private static List<WarpEffect> authorised(WarpRecord record, WarpFacts facts) {
        List<WarpEffect> effects = new ArrayList<>();
        effects.add(new WarpEffect.Alarm(ShipAlertKind.EMERGENCY_WARP_AUTHORIZED));
        effects.add(new WarpEffect.Alert("WARNING: EMERGENCY WARP AUTHORIZED. Safety procedures are overridden for"
                + " this warp; her physical limits are not."));
        if (!record.confirmed()) {
            effects.add(new WarpEffect.Alarm(ShipAlertKind.ENGINEERING_CONFIRMATION_OVERRIDDEN));
            effects.add(new WarpEffect.Alert("ENGINEERING CONFIRMATION OVERRIDDEN."));
        }
        List<Refusal> overridden = overridden(record, facts);
        if (!overridden.isEmpty()) {
            StringBuilder text = new StringBuilder("Overriding: ");
            for (int i = 0; i < overridden.size(); i++) {
                text.append(i == 0 ? "" : "; ").append(overridden.get(i).text());
            }
            effects.add(new WarpEffect.Alert(text.append('.').toString()));
        }
        return effects;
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
                case VALIDATING, CHARGING -> full(record, facts) && !facts.linedUp() ? Refusal.NOT_LINED_UP
                        : Refusal.NOT_CHARGED;
                default -> Refusal.BUSY;
            };
            return refuse(record, why);
        }
        Refusal held = record.emergency() ? emergencyReadiness(record, facts) : readiness(record, facts);
        if (held != Refusal.NONE) {
            return refuse(record, held);
        }
        WarpRecord.Builder b = record.edit().to(State.ENGAGING, tick);
        b.spent = record.chargeWattTicks();
        b.charge = 0;
        b.refusal = Refusal.NONE;
        WarpLeg leg = record.leg().orElseThrow();
        b.transitTicks = Math.max(1, facts.drive().transitTicks());
        if (record.emergency()) {
            return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.BeginEngage(b.request, b.spent),
                    new WarpEffect.Alarm(ShipAlertKind.EMERGENCY_WARP_ENGAGING),
                    new WarpEffect.Alert("ENGAGING EMERGENCY WARP. Warp to " + leg.toName() + ".")));
        }
        return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.BeginEngage(b.request, b.spent),
                new WarpEffect.Alert("Engaging. Warp to " + leg.toName() + ".")));
    }

    private Step abort(WarpRecord record, long tick) {
        return switch (record.state()) {
            case IDLE, COOLDOWN -> refuse(record, Refusal.NOTHING_TO_ABORT);
            case VALIDATING, CHARGING, READY -> standDown(record, Refusal.NONE, tick, "Warp aborted. The field is "
                    + "bleeding off.");
            case ENGAGING -> {
                if (tick - record.sinceTick() >= tuning.spinUpTicks(record.way())) {
                    yield refuse(record, Refusal.TOO_LATE);
                }
                // Spun down before the bubble formed: the spent field vents, it is not refunded.
                WarpRecord.Builder b = record.edit().to(State.COOLDOWN, tick);
                b.confirmed = false;
                b.emergency = false;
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
        Optional<WarpEffect> fellBack = Optional.empty();
        if (record.emergency() && record.coreAtArm().isPresent() && !facts.driveCores().available(record.kind())
                && (record.state() == State.VALIDATING || record.state() == State.CHARGING
                || record.state() == State.READY || record.state() == State.ENGAGING)) {
            // ADR-0185: an emergency warp that loses its drive's core before she leaves ordinary space (the spin-up
            // included, where she is still under fire) goes by Warp, rather than standing down as an ordinary one
            // does or dropping out on her first tick of transit: it is carried by whatever she has left.
            WarpRecord.Builder b = record.edit();
            b.coreAtArm = Optional.empty();
            record = b.build();
            fellBack = Optional.of(new WarpEffect.Alert("EMERGENCY WARP: her " + record.kind().word()
                    + " core is lost. She goes by Warp."));
        }
        Step step = switch (record.state()) {
            case IDLE -> idle(record, facts);
            case VALIDATING -> validating(record, facts, tick);
            case CHARGING, READY -> charging(record, facts, tick);
            case ENGAGING -> engaging(record, facts, tick);
            case TRANSIT -> transit(record, facts, tick);
            case COOLDOWN -> cooldown(record, facts, tick);
            case DROPPING_OUT, ARRIVING, RECOVERING, QUARANTINED -> new Step(record, Refusal.NONE, List.of());
        };
        if (fellBack.isEmpty()) {
            return step;
        }
        List<WarpEffect> effects = new ArrayList<>(step.effects());
        effects.add(0, fellBack.get());
        return new Step(step.record(), step.refusal(), effects);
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
        if (record.emergency()) {
            Refusal held = emergencyContinuing(record, facts);
            if (held == Refusal.NONE) {
                held = physicalShipRefusal(record, facts);
            }
            if (held != Refusal.NONE) {
                return emergencyFailed(standDown(record, held, tick, "Emergency warp cannot arm: " + held.text()
                        + "."), held);
            }
            WarpRecord.Builder b = record.edit().to(State.CHARGING, tick);
            return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.DemandPower(facts.drive().chargeWatts()),
                    new WarpEffect.Alarm(ShipAlertKind.EMERGENCY_WARP_CHARGING),
                    new WarpEffect.Alert(String.format(java.util.Locale.ROOT, "EMERGENCY WARP FIELD CHARGING on %d"
                            + " of %d coils.", facts.drive().functional(), facts.drive().coils()))));
        }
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
        boolean emergency = record.emergency();
        Refusal stop = emergency ? emergencyContinuing(record, facts) : continuing(record, facts);
        if (stop != Refusal.NONE) {
            Step down = standDown(record, stop, tick, (emergency ? "Emergency warp" : "Warp drive") + " stood down: "
                    + stop.text() + ".");
            return emergency ? emergencyFailed(down, stop) : down;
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
        Refusal held = emergency ? physicalShipRefusal(record, facts) : shipRefusal(record, facts);
        if (held == Refusal.NONE && b.heat >= WarpRecord.HEAT_LIMIT) {
            held = Refusal.COIL_OVERHEATED;
        }
        List<WarpEffect> effects = new ArrayList<>();
        if (held != Refusal.NONE) {
            // A soft hold: no power is drawn, the field bleeds, and the crew sees why. A confirmation does not
            // survive a change in what it confirmed. An emergency authorisation does: it was given for this attempt
            // whatever happens to her, and only something physical holds it (ADR-0171 Amendment 5).
            if (b.refusal != held) {
                effects.add(new WarpEffect.Alert((emergency ? "EMERGENCY WARP HOLDING: " : "Warp drive holding: ")
                        + held.text() + "."));
            }
            b.lowPower = 0;
            b.refusal = held;
            b.confirmed = false;
            bleed(b, facts);
            if (b.state == State.READY && b.charge < required) {
                b.to(State.CHARGING, tick);
            }
            return new Step(b.build(), Refusal.NONE, effects);
        }
        b.refusal = Refusal.NONE;
        if (emergency && b.charge < required) {
            // ADR-0171 Amendment 5: the same low-power measure transit drops out on. Charging goes on with whatever is
            // served; the crew are told once that the field is starved, and the panel shows it until power returns.
            b.lowPower = served < tuning.lowPowerFraction() * facts.drive().chargeWatts() ? b.lowPower + 1 : 0;
            if (b.lowPower == tuning.lowPowerDropTicks()) {
                effects.add(new WarpEffect.Alert("EMERGENCY WARP FIELD STARVED: INSUFFICIENT POWER. The coils are"
                        + " served under half their draw; raise reactor output or shed loads."));
            }
            if (b.lowPower >= tuning.lowPowerDropTicks()) {
                b.refusal = Refusal.INSUFFICIENT_POWER;
            }
        } else {
            b.lowPower = 0;
        }
        if (b.charge >= required) {
            // A full field waits for her bow: an ordinary warp is READY once she points down her lane. An emergency
            // warp is not held for it; she is swung hard onto it as she engages.
            if (b.state != State.READY && (emergency || facts.linedUp())) {
                b.to(State.READY, tick);
                effects.add(new WarpEffect.Alert(emergency ? "Emergency warp field charged. The Helm may engage."
                        : "Warp field charged. Awaiting Engineering's confirmation."));
            }
            // A full field is held by the sustain load; short of it, it bleeds.
            effects.add(new WarpEffect.DemandPower(facts.drive().sustainWatts()));
            if (facts.drive().servedWatts() < tuning.lowPowerFraction() * facts.drive().sustainWatts()) {
                bleed(b, facts);
                b.to(State.CHARGING, tick);
            }
        } else {
            // Mass or available coils can change while a full field waits for the Helm.
            if (b.state == State.READY) {
                b.confirmed = false;
                b.to(State.CHARGING, tick);
            }
            effects.add(new WarpEffect.DemandPower(facts.drive().chargeWatts()));
        }
        return new Step(b.build(), Refusal.NONE, effects);
    }

    private Step engaging(WarpRecord record, WarpFacts facts, long tick) {
        if (record.emergency() && record.coreAtArm().isEmpty() && record.kind() != Kind.NORMAL
                && facts.drive().transitTicks() > 0 && facts.drive().transitTicks() != record.transitTicks()) {
            // ADR-0185: an emergency warp that fell back to Warp in the spin-up was timed at ENGAGE by the drive it
            // was armed for; the facts are now Warp's, so her trip is timed by the drive she goes by.
            WarpRecord.Builder b = record.edit();
            b.transitTicks = facts.drive().transitTicks();
            record = b.build();
        }
        if (record.emergency() && tick - record.sinceTick() < tuning.spinUpTicks(record.way())) {
            // ADR-0171 Amendment 5: she is still in ordinary space and under fire through the spin-up, so what she
            // needs to leave is checked on every tick of it, before the corridor move is ever named. What fails here
            // vents the spent field, as an abort in the spin-up does; once the move is named nothing is undone.
            Refusal lost = spinUpLoss(record, facts);
            if (lost != Refusal.NONE) {
                WarpRecord.Builder b = record.edit().to(State.COOLDOWN, tick);
                b.confirmed = false;
                b.emergency = false;
                b.refusal = lost;
                return emergencyFailed(new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.Alert(
                        "Emergency warp lost in the spin-up: " + lost.text() + ". The field vented."))), lost);
            }
        }
        if (!facts.inSpace()) {
            // A crossing or an operator move can finish on the very tick the drive would depart.
            WarpRecord.Builder b = record.edit().to(State.COOLDOWN, tick);
            b.confirmed = false;
            b.emergency = false;
            b.refusal = Refusal.NOT_IN_SPACE;
            Step vent = new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.Alert(
                    "Warp lost in the spin-up: " + Refusal.NOT_IN_SPACE.text() + ". The field vented.")));
            return record.emergency() ? emergencyFailed(vent, Refusal.NOT_IN_SPACE) : vent;
        }
        // Named on every tick from the end of the spin-up until she has departed, so one tick the drive was not
        // stepped on is not a spin-up stuck for ever; the runtime queues the move once (Issue #43 review).
        if (tick - record.sinceTick() >= tuning.spinUpTicks(record.way())) {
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
        // ADR-0185: a core that is not served is as short of power as coils that are not.
        boolean shortPower = served < tuning.lowPowerFraction() * sustain
                || !facts.driveCores().powered(tuning.lowPowerFraction());
        b.lowPower = shortPower ? b.lowPower + 1 : 0;
        b.reached = reachedAt(record, tick);
        DropCause cause = DropCause.NONE;
        if (facts.drive().coils() == 0 || (record.emergency() && facts.drive().functional() == 0)) {
            // An emergency warp is carried by its working coils alone: the last of them lost is the drive lost.
            cause = DropCause.COIL_LOST;
        } else if (coreLost(record, facts)) {
            cause = DropCause.DRIVE_CORE_LOST;
        } else if (facts.core().scrammed() || !facts.core().producing()) {
            cause = DropCause.CORE_LOST;
        } else if (b.heat >= WarpRecord.HEAT_LIMIT) {
            cause = DropCause.COIL_OVERHEAT;
        } else if (b.lowPower >= tuning.lowPowerDropTicks()) {
            cause = DropCause.POWER_LOST;
        }
        // ADR-0187 C5: a guest rides her host's field, not her own: what fails of her drive is nothing to her
        // transit, which ends when his does (hostDropped).
        if (cause != DropCause.NONE && b.reached < 1000 && record.bubble().isEmpty()) {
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
     * ADR-0187 C5: the bubble she rode as a guest is gone, and she drops out of it, alone, at {@code atPermille}: where
     * her host dropped, or where she is when how his warp ended is not known. One drop, as every drop is: once she is
     * out of transit nothing changes.
     *
     * @param record the guest's drive
     * @param atPermille where along the lane she comes out; held short of the lane's end, as every drop is
     * @param tick the server tick
     * @return the drop-out, or no change when she is not in transit
     */
    public Step hostDropped(WarpRecord record, int atPermille, long tick) {
        if (record.state() != State.TRANSIT) {
            return new Step(record, Refusal.NONE, List.of());
        }
        WarpRecord.Builder b = record.edit();
        b.reached = Math.max(0, Math.min(999, atPermille));
        return dropOut(b.build(), DropCause.HOST_DROPPED, tick);
    }

    /**
     * The master plan's section 9, step 5: a guest flying inside her host's bubble went past its edge, and drops out
     * of it alone, where she is on the lane. She is nobody's guest from then on, so his ending is not hers. One drop,
     * as every drop is.
     *
     * @param record the guest's drive
     * @param tick the server tick
     * @return the drop-out, or no change when she is not in transit
     */
    public Step leftBubble(WarpRecord record, long tick) {
        if (record.state() != State.TRANSIT) {
            return new Step(record, Refusal.NONE, List.of());
        }
        WarpRecord.Builder b = record.edit();
        b.reached = reachedAt(record, tick);
        b.bubble = Optional.empty();
        return dropOut(b.build(), DropCause.LEFT_BUBBLE, tick);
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
     * A ship of a group, timed to come out on her beat after its leader (the owner's order of 2026-12-29): the rest of
     * her transit is made to end on {@code endTick}. As a drag does, her leg is rebased at the fraction she has reached
     * and transit restarts on this tick, so her place is the same on this tick and progress never runs backwards.
     *
     * @param record the ship's drive
     * @param endTick the tick her transit is to end on
     * @param tick the server tick
     * @return the record timed so; unchanged when she is not in transit, already ends then, or the tick has gone
     */
    public Step retime(WarpRecord record, long endTick, long tick) {
        if (record.state() != State.TRANSIT || endTick <= tick
                || record.transitStartTick() + Math.max(1, record.transitTicks()) == endTick) {
            return new Step(record, Refusal.NONE, List.of());
        }
        WarpLeg leg = record.leg().orElseThrow();
        int reached = reachedAt(record, tick);
        // At 999 she still has her last permille to fly: a ship chased whose arrival waits for a break-in is held
        // there (ADR-0187 D20). At 1000 she is out.
        if (reached >= 1000) {
            return new Step(record, Refusal.NONE, List.of());
        }
        WarpRecord.Builder b = record.edit();
        b.leg = Optional.of(new WarpLeg(leg.lane(), leg.from(), leg.to(), leg.routeDigest(), leg.distanceMetres(),
                reached, leg.fromName(), leg.toName()));
        b.transitStart = tick;
        b.transitTicks = endTick - tick;
        b.reached = reached;
        return new Step(b.build(), Refusal.NONE, List.of());
    }

    /**
     * ADR-0187 D20: a chaser holding station beside the ship she chases: her leg is rebased at {@code permille} (never
     * behind where she is) on this tick, and the rest of her transit ends on {@code endTick}, her quarry's own end.
     *
     * @param record the chaser's drive
     * @param permille where she is put
     * @param endTick the tick her transit is to end on
     * @param tick the server tick
     * @return the record kept so; unchanged when she is not in transit, already is so, or the tick has gone
     */
    public Step keep(WarpRecord record, int permille, long endTick, long tick) {
        if (record.state() != State.TRANSIT || endTick <= tick) {
            return new Step(record, Refusal.NONE, List.of());
        }
        int reached = reachedAt(record, tick);
        int at = Math.max(reached, Math.min(999, permille));
        if (reached >= 1000 || record.transitStartTick() == tick && record.leg().orElseThrow().startPermille() == at
                && record.transitTicks() == endTick - tick) {
            return new Step(record, Refusal.NONE, List.of());
        }
        WarpLeg leg = record.leg().orElseThrow();
        WarpRecord.Builder b = record.edit();
        b.leg = Optional.of(new WarpLeg(leg.lane(), leg.from(), leg.to(), leg.routeDigest(), leg.distanceMetres(),
                at, leg.fromName(), leg.toName()));
        b.transitStart = tick;
        b.transitTicks = endTick - tick;
        b.reached = at;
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
        rebase(b, record, tick, Math.max(1, remaining + remaining * Math.min(200, percent) / 100));
        return new Step(b.build(), Refusal.NONE, List.of());
    }

    /**
     * Rebases a transit at her place on this tick: the leg starts where she is, transit restarts now, and the rest
     * lasts {@code remainingTicks}. Her place is the same on this tick and runs on from it, so it never runs back.
     * Not done this close to the end, where there is no rest left to change.
     */
    private static void rebase(WarpRecord.Builder b, WarpRecord record, long tick, long remainingTicks) {
        WarpLeg leg = record.leg().orElseThrow();
        int reached = reachedAt(record, tick);
        if (reached >= 999) {
            return;
        }
        b.leg = Optional.of(new WarpLeg(leg.lane(), leg.from(), leg.to(), leg.routeDigest(), leg.distanceMetres(),
                reached, leg.fromName(), leg.toName()));
        b.transitStart = tick;
        b.transitTicks = remainingTicks;
        b.reached = reached;
    }

    /**
     * ADR-0185: whether the core this attempt was armed with is gone. Only an attempt armed with one can lose it, so
     * a transit saved before cores existed is never dropped for a core it never had.
     */
    private static boolean coreLost(WarpRecord record, WarpFacts facts) {
        return record.coreAtArm().isPresent() && !facts.driveCores().available(record.kind());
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
        b.emergency = false;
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
        if (record.emergency()) {
            return emergencyChecklist(record, facts);
        }
        boolean midLane = record.leg().map(leg -> leg.routeDigest() == 0).orElse(false);
        List<Check> checks = new ArrayList<>();
        if (!midLane) {
            Refusal route = routeRefusal(facts);
            checks.add(new Check(Refusal.NO_ROUTE, route == Refusal.NONE));
        }
        laneCheck(record, facts, checks);
        checks.add(new Check(Refusal.NO_DRIVE, facts.drive().coils() > 0 && facts.drive().damaged() == 0));
        if (record.way() != Kind.NORMAL) {
            checks.add(coreCheck(record, facts));
        }
        checks.add(new Check(Refusal.CORE_OFFLINE, facts.core().producing() && !facts.core().overheated()
                && !facts.core().coolingFailed()));
        // A full field that waits for her bow asks for its sustain load alone.
        boolean full = full(record, facts);
        checks.add(new Check(Refusal.INSUFFICIENT_POWER, !record.state().busy() || record.state() == State.READY
                || facts.drive().servedWatts() >= tuning.lowPowerFraction()
                        * (full ? facts.drive().sustainWatts() : facts.drive().chargeWatts())));
        checks.add(new Check(Refusal.COIL_OVERHEATED, record.heatMicro() < WarpRecord.HEAT_LIMIT));
        checks.add(new Check(Refusal.NAVIGATION_LOST, facts.navigationOk()));
        checks.add(new Check(Refusal.UNSAFE_CONDITION, !facts.critical() && !facts.destroyed()));
        checks.add(new Check(Refusal.BLOCKED, facts.blockers().isEmpty() && !facts.policyHold()));
        checks.add(new Check(Refusal.IN_GRAVITY_WELL, facts.inSpace() && !facts.inGravityWell()));
        checks.add(new Check(Refusal.DESTINATION_UNAVAILABLE, facts.destinationAvailable()));
        checks.add(new Check(Refusal.NOT_CHARGED, full));
        checks.add(new Check(Refusal.NOT_LINED_UP, record.state() == State.READY || facts.linedUp()));
        checks.add(new Check(Refusal.TOO_FAST, facts.speedMetresPerSecond() <= tuning.maxEngageSpeed()));
        checks.add(new Check(Refusal.NOT_CONFIRMED, record.confirmed()));
        return checks;
    }

    /**
     * ADR-0194: on a lane that needs a drive, a line saying whether she flies it: the leg in hand, else the route's.
     * An ordinary lane has no such line.
     */
    private static void laneCheck(WarpRecord record, WarpFacts facts, List<Check> checks) {
        Optional<WarpLeg> leg = record.leg().isPresent() && record.state().busy() ? record.leg()
                : facts.route().warpLeg();
        leg.filter(l -> facts.laneRules().requiredDrive(l.lane()).isPresent()).ifPresent(l -> checks.add(
                new Check(Refusal.NEEDS_TRANSWARP, facts.laneFlownBy(l, record.state().busy() ? record.way()
                        : record.kind()))));
    }

    /** ADR-0185: the check her chosen drive's core passes when it works and is served. */
    private Check coreCheck(WarpRecord record, WarpFacts facts) {
        return new Check(Refusal.NO_DRIVE_CORE, facts.driveCores().available(record.way())
                && facts.driveCores().powered(tuning.lowPowerFraction()));
    }

    /** Whether a drive that is charging has all the field her leg takes. */
    private static boolean full(WarpRecord record, WarpFacts facts) {
        return (record.state() == State.CHARGING || record.state() == State.READY)
                && record.chargeWattTicks() >= Math.max(1, facts.drive().requiredWattTicks());
    }

    /**
     * ADR-0171 Amendment 5: an emergency attempt's checklist is its physical requirements only, in the order the drive
     * applies them. What it overrides is not a check it fails; {@link #overridden} lists it separately.
     */
    private List<Check> emergencyChecklist(WarpRecord record, WarpFacts facts) {
        boolean midLane = record.leg().map(leg -> leg.routeDigest() == 0).orElse(false);
        List<Check> checks = new ArrayList<>();
        if (!midLane) {
            checks.add(new Check(Refusal.NO_ROUTE, routeRefusal(facts) == Refusal.NONE));
        }
        laneCheck(record, facts, checks);
        checks.add(new Check(Refusal.NO_FUNCTIONAL_COIL, facts.drive().functional() > 0
                && facts.drive().chargeWatts() > 0));
        if (record.way() != Kind.NORMAL) {
            checks.add(coreCheck(record, facts));
        }
        checks.add(new Check(Refusal.CORE_OFFLINE, facts.core().producing()));
        checks.add(new Check(Refusal.INSUFFICIENT_POWER, record.refusal() != Refusal.INSUFFICIENT_POWER
                && (!record.state().busy() || record.state() == State.READY
                || facts.drive().servedWatts() >= tuning.lowPowerFraction() * facts.drive().chargeWatts())));
        checks.add(new Check(Refusal.COIL_OVERHEATED, record.heatMicro() < WarpRecord.HEAT_LIMIT));
        checks.add(new Check(Refusal.NAVIGATION_LOST, facts.navigationOk()));
        checks.add(new Check(Refusal.DESTROYED, !facts.wrecked()));
        checks.add(new Check(Refusal.BLOCKED, facts.blockers().isEmpty() && !facts.policyHold()));
        checks.add(new Check(Refusal.IN_GRAVITY_WELL, facts.inSpace() && !facts.inGravityWell()));
        checks.add(new Check(Refusal.DESTINATION_UNAVAILABLE, facts.destinationAvailable()));
        checks.add(new Check(Refusal.NOT_CHARGED, record.state() == State.READY && full(record, facts)));
        checks.add(new Check(Refusal.TOO_FAST, facts.speedMetresPerSecond() <= tuning.maxEngageSpeed()));
        return checks;
    }

    /**
     * ADR-0171 Amendment 5: the procedural restrictions failing now that an emergency warp overrides, or would if
     * authorised: each is {@link Refusal#overridable()}. An ordinary warp is held by every one of them.
     *
     * @param record the ship's drive
     * @param facts the tick's facts
     * @return the overridden restrictions, at most {@link dev.voidcraft.model.warp.Warp.Progress#MAX_OVERRIDES}
     */
    public static List<Refusal> overridden(WarpRecord record, WarpFacts facts) {
        List<Refusal> out = new ArrayList<>();
        if (!record.confirmed()) {
            out.add(Refusal.NOT_CONFIRMED);
        }
        if (facts.critical()) {
            out.add(Refusal.UNSAFE_CONDITION);
        }
        if (facts.destroyed() && facts.missionKilledOnly()) {
            out.add(Refusal.MISSION_KILLED);
        }
        if (facts.drive().damaged() > 0) {
            out.add(Refusal.COIL_DAMAGED);
        }
        if (facts.core().overheated()) {
            out.add(Refusal.CORE_OVERHEATED);
        }
        if (facts.core().coolingFailed()) {
            out.add(Refusal.COOLING_FAILED);
        }
        if (record.state() == State.COOLDOWN) {
            out.add(Refusal.COOLDOWN);
        }
        return out;
    }

    /**
     * ADR-0171 Amendment 5: the first physical restriction that would stop an emergency warp from here now, or NONE
     * when one is physically possible (the field charging is progress, not a restriction). Never an overridable
     * refusal.
     *
     * @param record the ship's drive
     * @param facts the tick's facts
     * @return what stops an emergency warp, or {@link Refusal#NONE}
     */
    public Refusal emergencyBlock(WarpRecord record, WarpFacts facts) {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(facts, "facts");
        if (record.state() == State.RECOVERING || record.state() == State.QUARANTINED) {
            return Refusal.UNAVAILABLE;
        }
        if (record.state().inWarp()) {
            return Refusal.BUSY;
        }
        if (record.leg().isEmpty() || !record.state().busy()) {
            Refusal route = routeRefusal(facts);
            if (route != Refusal.NONE) {
                return route;
            }
        }
        Refusal block = physicalBlock(record, facts);
        if (block != Refusal.NONE) {
            return block;
        }
        if (record.state() == State.READY && facts.bubbleFull()) {
            return Refusal.BUBBLE_FULL;
        }
        if (facts.speedMetresPerSecond() > tuning.maxEngageSpeed()) {
            return Refusal.TOO_FAST;
        }
        return Refusal.NONE;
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
            // A mission kill stands an ordinary warp down as destruction always has; it is named for what it is, so
            // the crew can tell that an emergency warp would take her.
            return facts.wrecked() ? Refusal.DESTROYED : Refusal.MISSION_KILLED;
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
        if (coreLost(record, facts)) {
            return Refusal.NO_DRIVE_CORE;
        }
        WarpLeg leg = record.leg().orElseThrow();
        if (!facts.laneFlownBy(leg, record.way())) {
            return Refusal.NEEDS_TRANSWARP;
        }
        if (leg.routeDigest() == 0) {
            return Refusal.NONE;
        }
        Refusal route = routeRefusal(facts);
        if (route != Refusal.NONE) {
            return route;
        }
        WarpLeg offered = facts.route().warpLeg().orElseThrow();
        // An in-system jump starts from wherever she is, which the route reads afresh each tick (she drifts out of a
        // body's approach while charging): only its lane and destination must still be the route's.
        boolean sameLane = offered.lane().equals(leg.lane()) && offered.to().equals(leg.to())
                && (leg.inSystem() || offered.from().equals(leg.from()));
        return sameLane ? Refusal.NONE : Refusal.ROUTE_SUPERSEDED;
    }

    /**
     * ADR-0171 Amendment 5: {@link #continuing} for an emergency attempt. The same stops except that only her
     * destruction, not a mission kill, stands her down; with no leg in hand yet (an arm) the route is not read here.
     */
    private static Refusal emergencyContinuing(WarpRecord record, WarpFacts facts) {
        if (!facts.enabled()) {
            return Refusal.DISABLED;
        }
        if (facts.wrecked()) {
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
        if (record.leg().isPresent() && record.state().busy()
                && !facts.laneFlownBy(record.leg().get(), record.way())) {
            return Refusal.NEEDS_TRANSWARP;
        }
        if (record.leg().isEmpty() || !record.state().busy() || record.leg().get().routeDigest() == 0) {
            return Refusal.NONE;
        }
        WarpLeg leg = record.leg().get();
        Refusal route = routeRefusal(facts);
        if (route != Refusal.NONE) {
            return route;
        }
        WarpLeg offered = facts.route().warpLeg().orElseThrow();
        boolean sameLane = offered.lane().equals(leg.lane()) && offered.to().equals(leg.to())
                && (leg.inSystem() || offered.from().equals(leg.from()));
        return sameLane ? Refusal.NONE : Refusal.ROUTE_SUPERSEDED;
    }

    /**
     * ADR-0171 Amendment 5: {@link #shipRefusal} for an emergency attempt, the physical holds only. Damaged coils are
     * not a hold, but a drive with no working coil is (repair may bring one back); reactor heat warnings and critical
     * condition are not, but a reactor that produces nothing is. Every overridable refusal is absent here by design.
     */
    private Refusal physicalShipRefusal(WarpRecord record, WarpFacts facts) {
        // Minimum values must not make a drive out of nothing: a zero draw gives a field of one watt-tick, so a drive
        // with no working coil, or one whose coils draw nothing, is held here before any field is counted.
        if (facts.drive().functional() == 0 || facts.drive().chargeWatts() == 0) {
            return Refusal.NO_FUNCTIONAL_COIL;
        }
        if (record.heatMicro() >= WarpRecord.HEAT_LIMIT) {
            return Refusal.COIL_OVERHEATED;
        }
        if (!facts.core().producing()) {
            return Refusal.CORE_OFFLINE;
        }
        if (!facts.driveCores().powered(tuning.lowPowerFraction())) {
            return Refusal.NO_DRIVE_CORE;
        }
        if (!facts.navigationOk()) {
            return Refusal.NAVIGATION_LOST;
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

    /** Both of an emergency attempt's physical checks, as the authorisation is judged. */
    private Refusal physicalBlock(WarpRecord record, WarpFacts facts) {
        Refusal stop = emergencyContinuing(record, facts);
        return stop != Refusal.NONE ? stop : physicalShipRefusal(record, facts);
    }

    /**
     * ADR-0171 Amendment 5: what lost in an emergency spin-up means she cannot leave: destroyed, out of space, held by
     * the server or the game mode, no working coil, no reactor producing (or one scrammed), or coils past their limit.
     */
    private static Refusal spinUpLoss(WarpRecord record, WarpFacts facts) {
        if (!facts.enabled()) {
            return Refusal.DISABLED;
        }
        if (facts.wrecked()) {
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
        if (facts.drive().functional() == 0 || facts.drive().chargeWatts() == 0) {
            return Refusal.NO_FUNCTIONAL_COIL;
        }
        if (!facts.core().producing() || facts.core().scrammed()) {
            return Refusal.CORE_OFFLINE;
        }
        if (record.heatMicro() >= WarpRecord.HEAT_LIMIT) {
            return Refusal.COIL_OVERHEATED;
        }
        return Refusal.NONE;
    }

    /** What holds the drive where it is (it does not stand down), or NONE. */
    private Refusal shipRefusal(WarpRecord record, WarpFacts facts) {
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
        if (!facts.driveCores().powered(tuning.lowPowerFraction())) {
            // ADR-0185: her drive's core holds the field until it is served, as unserved coils would.
            return Refusal.NO_DRIVE_CORE;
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

    /** ADR-0171 Amendment 5: ENGAGE for an emergency attempt: the physical stops, the field, the bubble and speed. */
    private Refusal emergencyReadiness(WarpRecord record, WarpFacts facts) {
        Refusal block = physicalBlock(record, facts);
        if (block != Refusal.NONE) {
            return block;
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
        List<WarpEffect> effects = new ArrayList<>();
        effects.add(new WarpEffect.Alert("Emergency drop out of warp: " + describe(cause) + "."));
        if (record.emergency() && cause != DropCause.ABORTED) {
            boolean power = cause == DropCause.POWER_LOST || cause == DropCause.CORE_LOST;
            effects.add(new WarpEffect.Alarm(power ? ShipAlertKind.EMERGENCY_WARP_POWER_FAILED
                    : ShipAlertKind.EMERGENCY_WARP_FAILED));
            effects.add(new WarpEffect.Alert(power ? "EMERGENCY WARP FAILED: INSUFFICIENT POWER."
                    : "EMERGENCY WARP FAILED: " + describe(cause) + "."));
        }
        effects.add(new WarpEffect.MoveToLanePoint(record.request(), b.reached, false, cause));
        return new Step(b.build(), Refusal.NONE, effects);
    }

    private Step standDown(WarpRecord record, Refusal why, long tick, String text) {
        WarpRecord.Builder b = record.edit().to(State.IDLE, tick);
        b.confirmed = false;
        b.emergency = false;
        b.refusal = why;
        return new Step(b.build(), Refusal.NONE, List.of(new WarpEffect.Alert(text)));
    }

    /** An emergency attempt that ended without leaving: its alarm, power's own when power is why. */
    private static Step emergencyFailed(Step step, Refusal why) {
        boolean power = why == Refusal.CORE_OFFLINE || why == Refusal.INSUFFICIENT_POWER;
        List<WarpEffect> effects = new ArrayList<>(step.effects());
        effects.add(new WarpEffect.Alarm(power ? ShipAlertKind.EMERGENCY_WARP_POWER_FAILED
                : ShipAlertKind.EMERGENCY_WARP_FAILED));
        effects.add(new WarpEffect.Alert(power ? "EMERGENCY WARP FAILED: INSUFFICIENT POWER."
                : "EMERGENCY WARP FAILED: " + why.text() + "."));
        return new Step(step.record(), step.refusal(), effects);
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
            case DRIVE_CORE_LOST -> "the drive core was lost";
            case HOST_DROPPED -> "the bubble we rode collapsed";
            case LEFT_BUBBLE -> "we flew out of the bubble we rode";
        };
    }
}
