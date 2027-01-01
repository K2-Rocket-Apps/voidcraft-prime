package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpMachine.Actor;
import dev.voidcraft.domain.warp.WarpMachine.Step;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Intent;
import dev.voidcraft.model.warp.Warp.Kind;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import dev.voidcraft.model.warp.WarpFactors;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** Issue #43, ADR-0171 D3: every transition and guard of the pure warp state machine. */
class WarpMachineTest {

    private static final ShipKey SHIP = new ShipKey(7);
    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");
    private static final CelestialKey CENTAURI = new CelestialKey("voidcraft", "centauri");
    private static final CelestialKey LANE = new CelestialKey("voidcraft", "lane/sol-centauri");
    private static final WarpLeg LEG = new WarpLeg(LANE, SOL, CENTAURI, 42L, 4.13e16, 0, "Sol", "Alpha Centauri");
    private static final long REQUIRED = 10_000;
    private static final long CHARGE_WATTS = 1_000;
    private static final long SUSTAIN_WATTS = 250;
    private static final long TRANSIT = 400;

    private final WarpMachine machine = new WarpMachine(WarpTuning.standard());

    /** Facts for a healthy, routed, aligned, slow ship whose coils are served what they ask. */
    private static WarpFacts good() {
        return facts(f -> f);
    }

    private static WarpFacts facts(UnaryOperator<Builder> edit) {
        return edit.apply(new Builder()).build();
    }

    /** A mutable fixture for the facts record. */
    static final class Builder {
        boolean enabled = true;
        WarpFacts.RouteFact route = new WarpFacts.RouteFact(WarpFacts.RouteStatus.CURRENT, Optional.of(LEG), true);
        int coils = 4;
        int damaged = 0;
        long required = REQUIRED;
        long served = CHARGE_WATTS;
        long cooling = 600;
        long heatAtRated = 1_000;
        boolean producing = true;
        boolean overheated = false;
        boolean coolingFailed = false;
        boolean scrammed = false;
        boolean nav = true;
        boolean critical = false;
        boolean destroyed = false;
        double speed = 5;
        boolean inSpace = true;
        boolean well = false;
        List<String> blockers = List.of();
        boolean policy = false;
        boolean destination = true;
        boolean bubbleFull = false;
        boolean linedUp = true;
        int coilTop = 7;
        Optional<ComponentGrade> transwarp = Optional.of(ComponentGrade.CAPITAL);
        Optional<ComponentGrade> riptide = Optional.of(ComponentGrade.CAPITAL);
        long coreServed = 0;
        long coreDemand = 0;
        long transit = TRANSIT;

        WarpFacts build() {
            return new WarpFacts(enabled, route, new WarpFacts.DriveFacts(coils, damaged, CHARGE_WATTS, SUSTAIN_WATTS,
                    served, cooling, heatAtRated, required, transit, coilTop),
                    new WarpFacts.CoreFacts(producing, overheated, coolingFailed, scrammed), nav, critical, destroyed,
                    speed, inSpace, well, blockers, policy, destination, bubbleFull, false, linedUp,
                    new WarpFacts.DriveCoreFacts(transwarp, riptide, coreServed, coreDemand));
        }
    }

    private Step arm(WarpRecord record, WarpFacts facts, long tick) {
        return machine.command(record, Intent.ARM, Actor.HELM, false, facts, tick);
    }

    /** Arms, validates and charges a ship to READY; returns the record and the tick reached. */
    private record At(WarpRecord record, long tick) { }

    private At ready() {
        return ready(WarpRecord.idle(SHIP));
    }

    private At ready(WarpRecord start) {
        WarpRecord r = arm(start, good(), 1).record();
        long tick = 2;
        while (r.state() != State.READY) {
            r = machine.tick(r, good(), tick++).record();
            if (tick > 1_000) {
                throw new AssertionError("never charged: " + r);
            }
        }
        return new At(r, tick);
    }

    @Test
    void aFullFieldWaitsForHerBowToComeOntoHerLane() {
        Builder turning = new Builder();
        turning.linedUp = false;
        WarpRecord r = arm(WarpRecord.idle(SHIP), turning.build(), 1).record();
        long tick = 2;
        while (tick < 600) {
            r = machine.tick(r, turning.build(), tick++).record();
        }
        assertEquals(State.CHARGING, r.state(), "she is still coming about");
        assertTrue(r.chargeWattTicks() >= REQUIRED, "her field is full meanwhile");
        // The crew are told what she waits for, and not that her power or her field is short.
        turning.served = SUSTAIN_WATTS;
        var checks = machine.checklist(r, turning.build());
        assertEquals(List.of(Refusal.NOT_LINED_UP, Refusal.NOT_CONFIRMED),
                checks.stream().filter(c -> !c.passes()).map(c -> c.check()).toList());
        assertEquals(Refusal.NOT_LINED_UP,
                machine.command(r, Intent.ENGAGE, Actor.HELM, false, turning.build(), tick).refusal());
        r = machine.tick(r, good(), tick++).record();
        assertEquals(State.READY, r.state(), "she is ready the tick her bow is on her lane");
        r = machine.tick(r, turning.build(), tick).record();
        assertEquals(State.READY, r.state(), "a knock off it does not take READY away; ENGAGE looks again");
    }

    @Test
    void aHeavierShipHasToFinishChargingBeforeSheIsReadyAgain() {
        At ready = ready();
        Builder heavier = new Builder();
        heavier.required = REQUIRED * 2;
        heavier.served = SUSTAIN_WATTS;
        Step more = machine.tick(ready.record(), heavier.build(), ready.tick() + 1);
        assertEquals(State.CHARGING, more.record().state());
        assertTrue(machine.checklist(more.record(), heavier.build()).stream()
                .anyMatch(check -> check.check() == Refusal.NOT_CHARGED && !check.passes()));
        assertTrue(more.effects().contains(new WarpEffect.DemandPower(CHARGE_WATTS)));
        WarpRecord current = more.record();
        heavier.served = CHARGE_WATTS;
        for (int i = 0; i < REQUIRED / CHARGE_WATTS + 1; i++) {
            current = machine.tick(current, heavier.build(), ready.tick() + 2 + i).record();
        }
        assertEquals(State.READY, current.state());
        assertEquals(heavier.required, current.chargeWattTicks());
    }

    @Test
    void aSpinUpThatSpaceEndsForVentsTheFieldEvenOnTheDepartureTick() {
        At ready = ready();
        WarpRecord confirmed = machine.command(ready.record(), Intent.CONFIRM, Actor.ENGINEERING, false, good(),
                ready.tick()).record();
        WarpRecord engaged = machine.command(confirmed, Intent.ENGAGE, Actor.HELM, false, good(),
                ready.tick()).record();
        WarpFacts landed = facts(f -> { f.inSpace = false; return f; });
        for (long delay : List.of(2L, (long) WarpTuning.standard().spinUpTicks())) {
            Step caught = machine.tick(engaged, landed, ready.tick() + delay);
            assertEquals(State.COOLDOWN, caught.record().state(), "delay " + delay);
            assertEquals(Refusal.NOT_IN_SPACE, caught.record().refusal());
            assertTrue(caught.effects().stream().anyMatch(WarpEffect.Alert.class::isInstance));
            assertTrue(caught.effects().stream().noneMatch(WarpEffect.MoveToCorridor.class::isInstance));
        }
    }

    private At inTransit() {
        At ready = ready();
        WarpRecord r = machine.command(ready.record(), Intent.CONFIRM, Actor.ENGINEERING, false, good(),
                ready.tick()).record();
        Step engaged = machine.command(r, Intent.ENGAGE, Actor.HELM, false, good(), ready.tick());
        assertTrue(engaged.accepted(), () -> "engage refused: " + engaged.refusal());
        r = engaged.record();
        long tick = ready.tick() + 1;
        boolean moved = false;
        while (!moved) {
            Step step = machine.tick(r, good(), tick);
            moved = step.effects().stream().anyMatch(e -> e instanceof WarpEffect.MoveToCorridor);
            r = step.record();
            tick++;
        }
        r = machine.departed(r, r.request(), tick).record();
        assertEquals(State.TRANSIT, r.state());
        return new At(r, tick);
    }

    @Test
    void theHappyPathGoesThroughEveryStateInOrder() {
        WarpRecord r = WarpRecord.idle(SHIP);
        Step armed = arm(r, good(), 1);
        assertTrue(armed.accepted());
        assertEquals(State.VALIDATING, armed.record().state());
        assertEquals(1, armed.record().request());
        Step validated = machine.tick(armed.record(), good(), 2);
        assertEquals(State.CHARGING, validated.record().state());
        assertTrue(validated.effects().contains(new WarpEffect.DemandPower(CHARGE_WATTS)));

        At ready = ready();
        assertEquals(REQUIRED, ready.record().chargeWattTicks());
        At transit = inTransit();
        WarpRecord t = transit.record();
        assertEquals(REQUIRED, t.spentWattTicks(), "the field is spent once, at ENGAGE");
        assertEquals(0, t.chargeWattTicks());
        long tick = transit.tick();
        Step step;
        do {
            step = machine.tick(t, good(), ++tick);
            t = step.record();
        } while (t.state() == State.TRANSIT);
        assertEquals(State.ARRIVING, t.state());
        assertTrue(step.effects().contains(new WarpEffect.MoveToLanePoint(t.request(), 1000, true, DropCause.NONE)));
        assertEquals(transit.tick() + TRANSIT, tick, "transit lasts exactly its ticks");
        Step placed = machine.placed(t, t.request(), tick + 1);
        assertEquals(State.COOLDOWN, placed.record().state());
        assertTrue(placed.record().interrupted().isEmpty());
        WarpRecord c = placed.record();
        long cool = tick + 2;
        while (c.state() == State.COOLDOWN) {
            c = machine.tick(c, good(), cool++).record();
            assertTrue(cool < tick + 100_000, "cooldown never ends");
        }
        assertEquals(State.IDLE, c.state());
        assertEquals(REQUIRED, c.spentWattTicks());
    }

    @Test
    void chargeCreditsOnlyWhatWasServedAndNeverMoreThanAFullField() {
        WarpRecord r = arm(WarpRecord.idle(SHIP), good(), 1).record();
        r = machine.tick(r, good(), 2).record();
        r = machine.tick(r, facts(f -> {
            f.served = 300;
            return f;
        }), 3).record();
        assertEquals(300, r.chargeWattTicks());
        assertEquals(300, r.servedWattTicks());
        for (long t = 4; t < 50; t++) {
            r = machine.tick(r, good(), t).record();
        }
        assertEquals(REQUIRED, r.chargeWattTicks(), "never past a full field");
    }

    @Test
    void everyArmRefusalNamesItsReason() {
        WarpRecord idle = WarpRecord.idle(SHIP);
        assertEquals(Refusal.NO_ROUTE, arm(idle, facts(f -> {
            f.route = WarpFacts.RouteFact.none();
            return f;
        }), 1).refusal());
        assertEquals(Refusal.ROUTE_STALE, arm(idle, facts(f -> {
            f.route = new WarpFacts.RouteFact(WarpFacts.RouteStatus.STALE, Optional.of(LEG), true);
            return f;
        }), 1).refusal());
        assertEquals(Refusal.ROUTE_SUPERSEDED, arm(idle, facts(f -> {
            f.route = new WarpFacts.RouteFact(WarpFacts.RouteStatus.SUPERSEDED, Optional.of(LEG), true);
            return f;
        }), 1).refusal());
        assertEquals(Refusal.NO_WARP_LEG, arm(idle, facts(f -> {
            f.route = new WarpFacts.RouteFact(WarpFacts.RouteStatus.CURRENT, Optional.empty(), false);
            return f;
        }), 1).refusal());
        assertEquals(Refusal.NOT_AT_LEG_START, arm(idle, facts(f -> {
            f.route = new WarpFacts.RouteFact(WarpFacts.RouteStatus.CURRENT, Optional.empty(), true);
            return f;
        }), 1).refusal());
        assertEquals(Refusal.DISABLED, arm(idle, facts(f -> {
            f.enabled = false;
            return f;
        }), 1).refusal());
        assertEquals(Refusal.NOT_AUTHORISED,
                machine.command(idle, Intent.ARM, Actor.ENGINEERING, false, good(), 1).refusal());
    }

    @Test
    void validationStandsTheDriveDownWithTheShipsReason() {
        record Case(Refusal expected, UnaryOperator<Builder> edit) { }
        List<Case> cases = List.of(
                new Case(Refusal.NO_DRIVE, f -> { f.coils = 0; return f; }),
                new Case(Refusal.COIL_DAMAGED, f -> { f.damaged = 1; return f; }),
                new Case(Refusal.CORE_OFFLINE, f -> { f.producing = false; return f; }),
                new Case(Refusal.COOLING_FAILED, f -> { f.coolingFailed = true; return f; }),
                new Case(Refusal.CORE_OVERHEATED, f -> { f.overheated = true; return f; }),
                new Case(Refusal.NAVIGATION_LOST, f -> { f.nav = false; return f; }),
                new Case(Refusal.UNSAFE_CONDITION, f -> { f.critical = true; return f; }),
                new Case(Refusal.DESTROYED, f -> { f.destroyed = true; return f; }),
                new Case(Refusal.BLOCKED, f -> { f.blockers = List.of("tractor"); return f; }),
                new Case(Refusal.POLICY, f -> { f.policy = true; return f; }),
                new Case(Refusal.NOT_IN_SPACE, f -> { f.inSpace = false; return f; }),
                new Case(Refusal.IN_GRAVITY_WELL, f -> { f.well = true; return f; }),
                new Case(Refusal.DESTINATION_UNAVAILABLE, f -> { f.destination = false; return f; }));
        for (Case c : cases) {
            WarpRecord armed = arm(WarpRecord.idle(SHIP), good(), 1).record();
            Step step = machine.tick(armed, facts(c.edit()), 2);
            assertEquals(State.IDLE, step.record().state(), c.expected().name());
            assertEquals(c.expected(), step.record().refusal(), c.expected().name());
            assertTrue(step.effects().stream().noneMatch(e -> e instanceof WarpEffect.DemandPower),
                    "no power is drawn for a refused arm: " + c.expected());
        }
    }

    @Test
    void aSoftHoldWhileChargingDrawsNothingBleedsTheFieldAndDropsTheConfirmation() {
        WarpRecord r = arm(WarpRecord.idle(SHIP), good(), 1).record();
        r = machine.tick(r, good(), 2).record();
        for (long t = 3; t < 8; t++) {
            r = machine.tick(r, good(), t).record();
        }
        r = machine.command(r, Intent.CONFIRM, Actor.ENGINEERING, false, good(), 8).record();
        assertTrue(r.confirmed());
        long before = r.chargeWattTicks();
        Step held = machine.tick(r, facts(f -> {
            f.overheated = true;
            return f;
        }), 9);
        assertEquals(State.CHARGING, held.record().state());
        assertEquals(Refusal.CORE_OVERHEATED, held.record().refusal());
        assertFalse(held.record().confirmed(), "a confirmation does not survive a change in what it confirmed");
        assertTrue(held.effects().stream().noneMatch(e -> e instanceof WarpEffect.DemandPower),
                "nothing is demanded while held");
        // What the last solve delivered was spent, so it is credited; with nothing asked, nothing more comes, and the
        // field bleeds.
        WarpRecord next = machine.tick(held.record(), facts(f -> {
            f.overheated = true;
            f.served = 0;
            return f;
        }), 10).record();
        assertTrue(next.chargeWattTicks() < held.record().chargeWattTicks(), "the field bleeds while held");
        assertTrue(held.record().chargeWattTicks() <= before + CHARGE_WATTS);
    }

    @Test
    void aRouteChangeToAnotherLaneStandsDownAndTheSameLaneKeepsTheCharge() {
        WarpRecord r = arm(WarpRecord.idle(SHIP), good(), 1).record();
        r = machine.tick(r, good(), 2).record();
        r = machine.tick(r, good(), 3).record();
        WarpLeg sameLaneNewDigest = new WarpLeg(LANE, SOL, CENTAURI, 99L, 4.13e16, 0, "Sol", "Alpha Centauri");
        WarpRecord kept = machine.tick(r, facts(f -> {
            f.route = new WarpFacts.RouteFact(WarpFacts.RouteStatus.CURRENT, Optional.of(sameLaneNewDigest), true);
            return f;
        }), 4).record();
        assertEquals(State.CHARGING, kept.state());
        assertTrue(kept.chargeWattTicks() > r.chargeWattTicks());
        WarpLeg otherLane = new WarpLeg(new CelestialKey("voidcraft", "lane/sol-barnard"), SOL,
                new CelestialKey("voidcraft", "barnard"), 7L, 5.6e16, 0, "Sol", "Barnard's Star");
        WarpRecord down = machine.tick(r, facts(f -> {
            f.route = new WarpFacts.RouteFact(WarpFacts.RouteStatus.CURRENT, Optional.of(otherLane), true);
            return f;
        }), 4).record();
        assertEquals(State.IDLE, down.state());
        assertEquals(Refusal.ROUTE_SUPERSEDED, down.refusal());
    }

    @Test
    void anInSystemJumpKeepsItsChargeAsSheDriftsOutOfTheBodySheLeft() {
        CelestialKey earth = new CelestialKey("voidcraft", "sol/earth");
        CelestialKey mars = new CelestialKey("voidcraft", "sol/mars");
        WarpLeg fromEarth = new WarpLeg(WarpLeg.IN_SYSTEM_LANE, earth, mars, 42L, 3.6e11, 0, "Earth", "Mars");
        assertTrue(fromEarth.inSystem());
        WarpRecord r = arm(WarpRecord.idle(SHIP), facts(f -> {
            f.route = new WarpFacts.RouteFact(WarpFacts.RouteStatus.CURRENT, Optional.of(fromEarth), true);
            return f;
        }), 1).record();
        r = machine.tick(r, facts(f -> {
            f.route = new WarpFacts.RouteFact(WarpFacts.RouteStatus.CURRENT, Optional.of(fromEarth), true);
            return f;
        }), 2).record();
        WarpLeg fromSol = new WarpLeg(WarpLeg.IN_SYSTEM_LANE, SOL, mars, 42L, 3.6e11, 0, "Sol", "Mars");
        WarpRecord kept = machine.tick(r, facts(f -> {
            f.route = new WarpFacts.RouteFact(WarpFacts.RouteStatus.CURRENT, Optional.of(fromSol), true);
            return f;
        }), 3).record();
        assertEquals(State.CHARGING, kept.state(), "Earth moved on; the jump to Mars is the same jump");
        WarpLeg toVenus = new WarpLeg(WarpLeg.IN_SYSTEM_LANE, SOL, new CelestialKey("voidcraft", "sol/venus"), 9L,
                2.3e11, 0, "Sol", "Venus");
        WarpRecord down = machine.tick(r, facts(f -> {
            f.route = new WarpFacts.RouteFact(WarpFacts.RouteStatus.CURRENT, Optional.of(toVenus), true);
            return f;
        }), 3).record();
        assertEquals(Refusal.ROUTE_SUPERSEDED, down.refusal());
    }

    @Test
    void engageNeedsTheFieldTheBubbleSpeedAndConfirmationInThatOrder() {
        WarpRecord ready = ready().record();
        assertEquals(Refusal.BUBBLE_FULL, machine.command(ready, Intent.ENGAGE, Actor.HELM, false, facts(f -> {
            f.bubbleFull = true;
            return f;
        }), 100).refusal());
        assertEquals(Refusal.TOO_FAST, machine.command(ready, Intent.ENGAGE, Actor.HELM, false, facts(f -> {
            f.speed = 41;
            return f;
        }), 100).refusal());
        assertEquals(Refusal.NOT_CONFIRMED, machine.command(ready, Intent.ENGAGE, Actor.HELM, false, good(), 100)
                .refusal());
        assertEquals(Refusal.NOT_CHARGED, machine.command(arm(WarpRecord.idle(SHIP), good(), 1).record(),
                Intent.ENGAGE, Actor.HELM, false, good(), 2).refusal());
    }

    @Test
    void onlyEngineeringTheCaptainOrALoneHelmConfirms() {
        WarpRecord ready = ready().record();
        assertEquals(Refusal.NOT_AUTHORISED,
                machine.command(ready, Intent.CONFIRM, Actor.HELM, false, good(), 100).refusal());
        assertTrue(machine.command(ready, Intent.CONFIRM, Actor.HELM, true, good(), 100).accepted());
        assertTrue(machine.command(ready, Intent.CONFIRM, Actor.CAPTAIN, false, good(), 100).accepted());
        assertTrue(machine.command(ready, Intent.CONFIRM, Actor.ENGINEERING, false, good(), 100).accepted());
        assertEquals(Refusal.NOT_AUTHORISED,
                machine.command(ready, Intent.ENGAGE, Actor.CAPTAIN, false, good(), 100).refusal());
    }

    @Test
    void aDuplicateEngageCannotSpendTheFieldTwice() {
        At ready = ready();
        WarpRecord r = machine.command(ready.record(), Intent.CONFIRM, Actor.ENGINEERING, false, good(),
                ready.tick()).record();
        Step first = machine.command(r, Intent.ENGAGE, Actor.HELM, false, good(), ready.tick());
        Step second = machine.command(first.record(), Intent.ENGAGE, Actor.HELM, false, good(), ready.tick());
        assertFalse(second.accepted());
        assertEquals(Refusal.BUSY, second.refusal());
        assertEquals(first.record(), second.record());
        assertEquals(REQUIRED, second.record().spentWattTicks());
    }

    @Test
    void theCorridorMoveIsAskedForFromTheEndOfSpinUpUntilSheDeparts() {
        At ready = ready();
        WarpRecord r = machine.command(ready.record(), Intent.CONFIRM, Actor.ENGINEERING, false, good(),
                ready.tick()).record();
        r = machine.command(r, Intent.ENGAGE, Actor.HELM, false, good(), ready.tick()).record();
        long engaged = r.sinceTick();
        long first = -1;
        int moves = 0;
        for (long t = ready.tick() + 1; t < ready.tick() + 200; t++) {
            Step step = machine.tick(r, good(), t);
            int here = (int) step.effects().stream().filter(e -> e instanceof WarpEffect.MoveToCorridor).count();
            if (here > 0 && first < 0) {
                first = t;
            }
            moves += here;
            r = step.record();
        }
        // Asked for on every tick from the end of the spin-up, so a tick the runtime missed is not a spin-up stuck
        // for ever; the runtime queues it once.
        assertEquals(engaged + WarpTuning.standard().spinUpTicks(), first);
        assertEquals(ready.tick() + 200 - first, moves);
        assertEquals(State.ENGAGING, r.state(), "she stays engaging until the runtime reports the move");
        assertEquals(State.ENGAGING, machine.departed(r, r.request() + 1, 300).record().state(),
                "a report for another warp is ignored");
    }

    @Test
    void herCrewPicksTheWayBeforeSheArmsAndItIsKept() {
        Step picked = machine.command(WarpRecord.idle(SHIP), Intent.TRANSWARP, Actor.HELM, false, good(), 1);
        assertTrue(picked.accepted());
        assertEquals(Kind.TRANSWARP, picked.record().way());
        assertEquals(Refusal.NOT_AUTHORISED, machine.command(picked.record(), Intent.RIPTIDE, Actor.ENGINEERING,
                false, good(), 1).refusal());

        At ready = ready(picked.record());
        assertEquals(Kind.TRANSWARP, ready.record().way(), "kept through the arm and the charge");
        WarpRecord r = machine.command(ready.record(), Intent.CONFIRM, Actor.ENGINEERING, false, good(),
                ready.tick()).record();
        r = machine.command(r, Intent.ENGAGE, Actor.HELM, false, good(), ready.tick()).record();
        assertEquals(Refusal.TOO_LATE, machine.command(r, Intent.NORMAL, Actor.HELM, false, good(),
                ready.tick()).refusal());
        long due = r.sinceTick() + WarpTuning.standard().spinUpTicks(Kind.TRANSWARP);
        assertEquals(WarpTuning.standard().spinUpTicks() + 8, due - r.sinceTick());
        assertTrue(machine.tick(r, good(), due - 1).effects().isEmpty(), "the hole is still opening");
        assertEquals(1, machine.tick(r, good(), due).effects().size());

        WarpRecord idle = machine.command(WarpRecord.idle(SHIP), Intent.RIPTIDE, Actor.CAPTAIN, false, good(), 1)
                .record();
        assertEquals(Kind.RIPTIDE, machine.command(idle, Intent.ARM, Actor.HELM, false, good(), 2).record().way());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // ADR-0185: the drive cores and the factor

    private Step pick(WarpRecord record, Intent drive, WarpFacts facts) {
        return machine.command(record, drive, Actor.HELM, false, facts, 1);
    }

    private Step factor(WarpRecord record, int factor, WarpFacts facts, long tick) {
        return machine.factor(record, factor, Actor.HELM, facts, tick);
    }

    /** A record in transit by the given drive, armed with the given core (empty: a #1067 save, schema 3). */
    private static WarpRecord transitBy(Kind kind, Optional<ComponentGrade> coreAtArm) {
        WarpRecord.Builder b = WarpRecord.idle(SHIP).edit().to(State.TRANSIT, 10);
        b.request = 1;
        b.leg = Optional.of(LEG);
        b.transitStart = 10;
        b.transitTicks = TRANSIT;
        b.kind = kind;
        b.coreAtArm = coreAtArm;
        return b.build();
    }

    @Test
    void anEmergencyWarpThatLosesItsCoreInTheSpinUpGoesByWarpAndIsNotDroppedInTransit() {
        // ADR-0185 D4: an emergency warp goes by the chosen drive if its core works, else by Warp. In the spin-up she
        // is still in ordinary space, under fire: a core shot away there must not drop her out of her escape the
        // first tick of transit.
        WarpRecord.Builder b = WarpRecord.idle(SHIP).edit().to(State.ENGAGING, 10);
        b.request = 1;
        b.leg = Optional.of(LEG);
        b.charge = REQUIRED;
        b.served = REQUIRED;
        b.transitTicks = TRANSIT;
        b.emergency = true;
        b.kind = Kind.TRANSWARP;
        b.coreAtArm = Optional.of(ComponentGrade.CAPITAL);
        WarpRecord spinning = b.build();
        Builder gone = new Builder();
        gone.transwarp = Optional.empty();
        Step step = machine.tick(spinning, gone.build(), 11);
        assertEquals(State.ENGAGING, step.record().state(), () -> "she is still spinning up: " + step.record());
        assertEquals(Kind.NORMAL, step.record().way(), "her emergency warp now goes by Warp");
        assertEquals(Kind.TRANSWARP, step.record().kind(), "her crew's choice is kept for the next warp");
        // The next tick's facts are Warp's: her trip is timed by the drive she now goes by, not Transwarp's.
        gone.transit = 3 * TRANSIT;
        WarpRecord retimed = machine.tick(step.record(), gone.build(), 12).record();
        assertEquals(3 * TRANSIT, retimed.transitTicks(), "her transit is Warp's length");
        WarpRecord transit = machine.departed(retimed, 1, 20).record();
        assertEquals(State.TRANSIT, machine.tick(transit, gone.build(), 21).record().state(),
                "the core she no longer goes by cannot drop her");
    }

    @Test
    void transwarpIsRefusedWithoutACore() {
        Builder none = new Builder();
        none.transwarp = Optional.empty();
        Step step = pick(WarpRecord.idle(SHIP), Intent.TRANSWARP, none.build());
        assertEquals(Refusal.NO_DRIVE_CORE, step.refusal());
        assertEquals(Kind.NORMAL, step.record().kind(), "her choice is unchanged");
        assertTrue(pick(WarpRecord.idle(SHIP), Intent.RIPTIDE, none.build()).accepted(), "the other core is there");
        assertTrue(pick(WarpRecord.idle(SHIP), Intent.NORMAL, none.build()).accepted(), "Warp needs no core");
    }

    @Test
    void riptideIsAcceptedWithAWorkingCore() {
        Builder light = new Builder();
        light.riptide = Optional.of(ComponentGrade.LIGHT);
        Step step = pick(WarpRecord.idle(SHIP), Intent.RIPTIDE, light.build());
        assertTrue(step.accepted());
        assertEquals(Kind.RIPTIDE, step.record().kind());
    }

    @Test
    void theDriveCannotChangeOnceArmed() {
        WarpRecord validating = arm(WarpRecord.idle(SHIP), good(), 1).record();
        assertEquals(State.VALIDATING, validating.state());
        assertEquals(Refusal.BUSY, pick(validating, Intent.TRANSWARP, good()).refusal());
        WarpRecord charging = machine.tick(validating, good(), 2).record();
        assertEquals(State.CHARGING, charging.state());
        assertEquals(Refusal.BUSY, pick(charging, Intent.RIPTIDE, good()).refusal());
        assertEquals(Refusal.BUSY, pick(ready().record(), Intent.TRANSWARP, good()).refusal());
        assertTrue(pick(charging, Intent.NORMAL, good()).accepted(), "the drive she has is no change");

        assertTrue(pick(WarpRecord.idle(SHIP), Intent.TRANSWARP, good()).accepted());
        WarpRecord cooling = WarpRecord.idle(SHIP).edit().to(State.COOLDOWN, 5).build();
        assertTrue(pick(cooling, Intent.TRANSWARP, good()).accepted(), "between warps she may change it");
    }

    @Test
    void armRefusesAChosenDriveWhoseCoreIsGone() {
        WarpRecord chosen = pick(WarpRecord.idle(SHIP), Intent.TRANSWARP, good()).record();
        Builder gone = new Builder();
        gone.transwarp = Optional.empty();
        Step armed = arm(chosen, gone.build(), 2);
        assertEquals(Refusal.NO_DRIVE_CORE, armed.refusal());
        assertEquals(State.IDLE, armed.record().state());

        // A #1067 save holding transwarp, read on a ship that has no core: the same answer.
        WarpRecord older = new WarpRecord(SHIP, State.IDLE, 3, 0, Optional.empty(), 0, 0, 0, 0, false, 0, 0, 0,
                DropCause.NONE, Refusal.NONE, 0, Optional.empty(), false, Kind.TRANSWARP);
        assertEquals(Refusal.NO_DRIVE_CORE, arm(older, gone.build(), 2).refusal());
        WarpRecord.Builder dropped = older.edit();
        dropped.interrupted = Optional.of(LEG.resumedAt(500));
        assertEquals(Refusal.NO_DRIVE_CORE, machine.command(dropped.build(), Intent.RESUME, Actor.HELM, false,
                gone.build(), 2).refusal(), "resuming a lane by transwarp needs its core too");
    }

    @Test
    void armCapturesTheCoreClass() {
        WarpRecord chosen = pick(WarpRecord.idle(SHIP), Intent.TRANSWARP, good()).record();
        assertEquals(Optional.of(ComponentGrade.CAPITAL), arm(chosen, good(), 2).record().coreAtArm());
        assertEquals(Optional.empty(), arm(WarpRecord.idle(SHIP), good(), 2).record().coreAtArm(),
                "Warp has no core");
    }

    @Test
    void coreLostMidChargeStandsDown() {
        WarpRecord r = arm(pick(WarpRecord.idle(SHIP), Intent.RIPTIDE, good()).record(), good(), 1).record();
        for (long tick = 2; tick < 6; tick++) {
            r = machine.tick(r, good(), tick).record();
        }
        assertEquals(State.CHARGING, r.state());
        assertTrue(r.chargeWattTicks() > 0);
        Builder gone = new Builder();
        gone.riptide = Optional.empty();
        WarpRecord down = machine.tick(r, gone.build(), 6).record();
        assertEquals(State.IDLE, down.state());
        assertEquals(Refusal.NO_DRIVE_CORE, down.refusal());
        assertTrue(down.chargeWattTicks() <= r.chargeWattTicks(), "the field is vented, never refunded");
    }

    @Test
    void anUnpoweredCoreHoldsTheChargeUntilItIsServed() {
        WarpRecord r = arm(pick(WarpRecord.idle(SHIP), Intent.TRANSWARP, good()).record(), good(), 1).record();
        r = machine.tick(r, good(), 2).record();
        Builder dark = new Builder();
        dark.coreDemand = 240;
        dark.coreServed = 0;
        Step held = machine.tick(r, dark.build(), 3);
        assertEquals(State.CHARGING, held.record().state());
        assertEquals(Refusal.NO_DRIVE_CORE, held.record().refusal());
        assertFalse(held.effects().stream().anyMatch(e -> e instanceof WarpEffect.DemandPower),
                "a soft hold draws nothing for the coils");
        dark.coreServed = 240;
        Step lit = machine.tick(held.record(), dark.build(), 4);
        assertEquals(Refusal.NONE, lit.record().refusal());
        assertTrue(lit.effects().stream().anyMatch(e -> e instanceof WarpEffect.DemandPower));
    }

    @Test
    void coreLostMidTransitDropsOut() {
        Builder gone = new Builder();
        gone.transwarp = Optional.empty();
        Step step = machine.tick(transitBy(Kind.TRANSWARP, Optional.of(ComponentGrade.CAPITAL)), gone.build(), 50);
        assertEquals(State.DROPPING_OUT, step.record().state());
        assertEquals(DropCause.DRIVE_CORE_LOST, step.record().dropCause());
    }

    @Test
    void anOldSaveMidTransitIsNotDropped() {
        Builder gone = new Builder();
        gone.transwarp = Optional.empty();
        Step step = machine.tick(transitBy(Kind.TRANSWARP, Optional.empty()), gone.build(), 50);
        assertEquals(State.TRANSIT, step.record().state(), "a schema 3 transit had no core to lose");
    }

    @Test
    void anUnpoweredCoreInTransitIsShortPower() {
        Builder dark = new Builder();
        dark.served = SUSTAIN_WATTS;
        dark.coreDemand = 600;
        dark.coreServed = 0;
        WarpRecord r = transitBy(Kind.RIPTIDE, Optional.of(ComponentGrade.CAPITAL));
        long tick = 11;
        while (r.state() == State.TRANSIT && tick < 11 + WarpTuning.standard().lowPowerDropTicks() + 2) {
            r = machine.tick(r, dark.build(), tick++).record();
        }
        assertEquals(State.DROPPING_OUT, r.state());
        assertEquals(DropCause.POWER_LOST, r.dropCause());
    }

    @Test
    void factorSetBeforeEngageAndInTransit() {
        WarpRecord idle = factor(WarpRecord.idle(SHIP), 4, good(), 1).record();
        assertEquals(4, idle.factor());
        WarpRecord charging = machine.tick(arm(WarpRecord.idle(SHIP), good(), 1).record(), good(), 2).record();
        assertTrue(factor(charging, 4, good(), 3).accepted());
        assertEquals(4, factor(charging, 4, good(), 3).record().factor());
        WarpRecord transit = transitBy(Kind.NORMAL, Optional.empty());
        assertEquals(4, factor(transit, 4, good(), 20).record().factor());
        for (State late : List.of(State.ENGAGING, State.DROPPING_OUT, State.ARRIVING)) {
            WarpRecord r = transit.edit().to(late, 30).build();
            assertEquals(Refusal.TOO_LATE, factor(r, 4, good(), 31).refusal(), late.name());
        }
        assertEquals(Refusal.NOT_AUTHORISED, machine.factor(idle, 3, Actor.ENGINEERING, good(), 1).refusal());
        assertTrue(machine.factor(idle, 3, Actor.CAPTAIN, good(), 1).accepted());
    }

    @Test
    void aFactorChangedInTransitRescalesOnlyTheRest() {
        WarpRecord transit = transitBy(Kind.NORMAL, Optional.empty());
        long halfway = 10 + TRANSIT / 2;
        int before = WarpMachine.reachedAt(transit, halfway);
        WarpRecord slower = factor(transit, 5, good(), halfway).record();
        assertEquals(before, WarpMachine.reachedAt(slower, halfway), "her place on the lane is kept");
        assertEquals(Math.round(TRANSIT / 2.0 * WarpFactors.speed(7) / WarpFactors.speed(5)), slower.transitTicks(),
                "the rest at factor 5 instead of her top, 7");
    }

    @Test
    void factorAboveTopIsRefused() {
        Builder light = new Builder();
        light.coilTop = 3;
        assertEquals(Refusal.FACTOR_TOO_HIGH, factor(WarpRecord.idle(SHIP), 4, light.build(), 1).refusal());
        assertTrue(factor(WarpRecord.idle(SHIP), 3, light.build(), 1).accepted());

        Builder lightCore = new Builder();
        lightCore.transwarp = Optional.of(ComponentGrade.LIGHT);
        WarpRecord transwarp = pick(WarpRecord.idle(SHIP), Intent.TRANSWARP, lightCore.build()).record();
        assertEquals(Refusal.FACTOR_TOO_HIGH, factor(transwarp, 4, lightCore.build(), 1).refusal(),
                "a light core holds her to factor 3");
    }

    @Test
    void factorZeroMeansTop() {
        assertEquals(7, WarpMachine.effectiveFactor(WarpRecord.idle(SHIP), good()));
        assertEquals(0, WarpRecord.idle(SHIP).factor());
        WarpRecord.Builder b = WarpRecord.idle(SHIP).edit();
        b.factor = 9;
        assertEquals(7, WarpMachine.effectiveFactor(b.build(), good()), "never past her top");
        Builder lightCore = new Builder();
        lightCore.transwarp = Optional.of(ComponentGrade.LIGHT);
        b.kind = Kind.TRANSWARP;
        b.factor = 0;
        assertEquals(3, WarpMachine.effectiveFactor(b.build(), lightCore.build()));
    }

    @Test
    void emergencyKeepsAWorkingChosenDrive() {
        WarpRecord chosen = pick(WarpRecord.idle(SHIP), Intent.TRANSWARP, good()).record();
        Step emergency = machine.command(chosen, Intent.EMERGENCY, Actor.CAPTAIN, false, good(), 2);
        assertTrue(emergency.accepted(), () -> "refused: " + emergency.refusal());
        assertTrue(emergency.record().emergency());
        assertEquals(Kind.TRANSWARP, emergency.record().way());
    }

    @Test
    void emergencyFallsBackToWarpWithoutCore() {
        WarpRecord chosen = pick(WarpRecord.idle(SHIP), Intent.TRANSWARP, good()).record();
        Builder gone = new Builder();
        gone.transwarp = Optional.empty();
        Step emergency = machine.command(chosen, Intent.EMERGENCY, Actor.CAPTAIN, false, gone.build(), 2);
        assertTrue(emergency.accepted(), () -> "refused: " + emergency.refusal());
        assertEquals(Kind.NORMAL, emergency.record().way(), "an emergency warp goes by Warp without its core");
        assertEquals(Kind.TRANSWARP, emergency.record().kind(), "and her crew's choice is kept for the next");

        // A core lost while an emergency warp charges: she falls back to Warp rather than standing down.
        WarpRecord armed = machine.command(chosen, Intent.EMERGENCY, Actor.CAPTAIN, false, good(), 2).record();
        WarpRecord charging = machine.tick(armed, good(), 3).record();
        assertEquals(Kind.TRANSWARP, charging.way());
        WarpRecord fell = machine.tick(charging, gone.build(), 4).record();
        assertEquals(State.CHARGING, fell.state());
        assertEquals(Kind.NORMAL, fell.way());
    }

    @Test
    void abortBeforeTransitStandsDownAndDuringSpinUpVentsTheField() {
        At ready = ready();
        Step aborted = machine.command(ready.record(), Intent.ABORT, Actor.ENGINEERING, false, good(), ready.tick());
        assertTrue(aborted.accepted());
        assertEquals(State.IDLE, aborted.record().state());
        assertEquals(REQUIRED, aborted.record().chargeWattTicks(), "an unspent field is kept, to bleed");

        WarpRecord r = machine.command(ready.record(), Intent.CONFIRM, Actor.ENGINEERING, false, good(),
                ready.tick()).record();
        r = machine.command(r, Intent.ENGAGE, Actor.HELM, false, good(), ready.tick()).record();
        Step spinDown = machine.command(r, Intent.ABORT, Actor.HELM, false, good(), ready.tick() + 10);
        assertEquals(State.COOLDOWN, spinDown.record().state());
        assertEquals(0, spinDown.record().chargeWattTicks());
        assertEquals(REQUIRED, spinDown.record().spentWattTicks(), "spent, not refunded");
        assertEquals(Refusal.TOO_LATE, machine.command(r, Intent.ABORT, Actor.HELM, false, good(),
                ready.tick() + WarpTuning.standard().spinUpTicks()).refusal());
        assertEquals(Refusal.NOTHING_TO_ABORT, machine.command(WarpRecord.idle(SHIP), Intent.ABORT, Actor.HELM,
                false, good(), 1).refusal());
    }

    @Test
    void everyTransitFailureDropsHerOutWhereSheReached() {
        record Case(DropCause cause, UnaryOperator<Builder> edit, int ticks) { }
        List<Case> cases = List.of(
                new Case(DropCause.COIL_LOST, f -> { f.coils = 0; return f; }, 1),
                new Case(DropCause.CORE_LOST, f -> { f.scrammed = true; return f; }, 1),
                new Case(DropCause.CORE_LOST, f -> { f.producing = false; return f; }, 1),
                new Case(DropCause.POWER_LOST, f -> { f.served = 0; return f; }, 60),
                new Case(DropCause.COIL_OVERHEAT, f -> { f.heatAtRated = 2_000_000; return f; }, 1));
        for (Case c : cases) {
            At transit = inTransit();
            WarpRecord r = transit.record();
            long tick = transit.tick();
            for (int i = 0; i < 100; i++) {
                r = machine.tick(r, good(), ++tick).record();
            }
            Step step = null;
            for (int i = 0; i < c.ticks(); i++) {
                step = machine.tick(r, facts(c.edit()), ++tick);
                r = step.record();
            }
            assertEquals(State.DROPPING_OUT, r.state(), c.cause().name());
            assertEquals(c.cause(), r.dropCause());
            int reached = r.reachedPermille();
            assertTrue(reached > 200 && reached < 600, c.cause() + " reached " + reached);
            assertTrue(step.effects().contains(new WarpEffect.MoveToLanePoint(r.request(), reached, false,
                    c.cause())), c.cause().name());
            WarpRecord placed = machine.placed(r, r.request(), tick + 1).record();
            assertEquals(State.COOLDOWN, placed.state());
            assertEquals(Optional.of(LEG.resumedAt(reached)), placed.interrupted());
        }
    }

    private static final WarpRecord.Bubble BUBBLE = new WarpRecord.Bubble(new ShipKey(9), 3,
            BubbleSlots.Side.BEHIND, 0, 0, 0, 455);

    @Test
    void aGuestIsHeldInHerHostsFieldWhateverHerOwnDriveDoes() {
        // ADR-0187 C5: inside his bubble she rides his field. Her own coils, core and power going is nothing to her
        // transit; it ends when his does.
        record Case(String what, UnaryOperator<Builder> edit, int ticks) { }
        List<Case> cases = List.of(
                new Case("coils lost", f -> { f.coils = 0; return f; }, 1),
                new Case("core scrammed", f -> { f.scrammed = true; return f; }, 1),
                new Case("core not producing", f -> { f.producing = false; return f; }, 1),
                new Case("power lost", f -> { f.served = 0; return f; }, 60),
                new Case("coils overheated", f -> { f.heatAtRated = 2_000_000; return f; }, 1),
                new Case("drive core lost", f -> { f.transwarp = Optional.empty(); return f; }, 1));
        for (Case c : cases) {
            At transit = inTransit();
            WarpRecord r = SlipstreamJoin.adopted(transit.record(), BUBBLE);
            long tick = transit.tick();
            for (int i = 0; i < 100; i++) {
                r = machine.tick(r, good(), ++tick).record();
            }
            for (int i = 0; i < c.ticks(); i++) {
                Step step = machine.tick(r, facts(c.edit()), ++tick);
                r = step.record();
                assertTrue(step.effects().stream().noneMatch(WarpEffect.MoveToLanePoint.class::isInstance), c.what());
            }
            assertEquals(State.TRANSIT, r.state(), c.what());
            assertEquals(Optional.of(BUBBLE), r.bubble(), c.what());
        }
    }

    @Test
    void aGuestDropsOutWithHerHostWhereHeDropped() {
        At transit = inTransit();
        WarpRecord r = SlipstreamJoin.adopted(transit.record(), BUBBLE);
        Step step = machine.hostDropped(r, 470, transit.tick() + 5);
        assertEquals(State.DROPPING_OUT, step.record().state());
        assertEquals(DropCause.HOST_DROPPED, step.record().dropCause());
        assertEquals(470, step.record().reachedPermille(), "at his place, not hers");
        assertTrue(step.effects().contains(new WarpEffect.MoveToLanePoint(r.request(), 470, false,
                DropCause.HOST_DROPPED)), step.effects().toString());
        assertEquals(999, machine.hostDropped(r, 1000, transit.tick() + 5).record().reachedPermille(),
                "a drop is never an arrival");
        assertEquals(step.record(), machine.hostDropped(step.record(), 300, transit.tick() + 6).record(),
                "once only: out of transit, nothing changes");
        assertFalse(WarpMachine.describe(DropCause.HOST_DROPPED).isBlank());
    }

    @Test
    void aShipWithNoBubbleStillDropsForHerOwnDrive() {
        At transit = inTransit();
        WarpRecord r = machine.tick(transit.record(), facts(f -> { f.coils = 0; return f; }), transit.tick() + 1)
                .record();
        assertEquals(State.DROPPING_OUT, r.state(), "the hold is a guest's only");
    }

    @Test
    void shortPowerForFewerThanItsTicksDoesNotDropHerOut() {
        At transit = inTransit();
        WarpRecord r = transit.record();
        long tick = transit.tick();
        for (int i = 0; i < 59; i++) {
            r = machine.tick(r, facts(f -> {
                f.served = 0;
                return f;
            }), ++tick).record();
        }
        r = machine.tick(r, good(), ++tick).record();
        assertEquals(State.TRANSIT, r.state());
        assertEquals(0, r.lowPowerTicks());
    }

    @Test
    void abortInTransitDropsOutAndResumeAndReturnFlyTheRestOfTheSameLane() {
        At transit = inTransit();
        WarpRecord r = transit.record();
        long tick = transit.tick() + TRANSIT / 4;
        Step aborted = machine.command(r, Intent.ABORT, Actor.CAPTAIN, false, good(), tick);
        assertTrue(aborted.accepted());
        r = aborted.record();
        assertEquals(State.DROPPING_OUT, r.state());
        assertEquals(DropCause.ABORTED, r.dropCause());
        assertEquals(Refusal.TOO_LATE, machine.command(r, Intent.ABORT, Actor.HELM, false, good(), tick).refusal());
        int reached = r.reachedPermille();
        r = machine.placed(r, r.request(), tick + 1).record();
        while (r.state() == State.COOLDOWN) {
            r = machine.tick(r, good(), ++tick).record();
        }
        WarpRecord dropped = r;
        Step resumed = machine.command(dropped, Intent.RESUME, Actor.HELM, false, facts(f -> {
            f.route = WarpFacts.RouteFact.none();
            return f;
        }), tick);
        assertTrue(resumed.accepted(), "a mid-lane leg needs no route");
        assertEquals(reached, resumed.record().leg().orElseThrow().startPermille());
        assertEquals(CENTAURI, resumed.record().leg().orElseThrow().to());
        Step returned = machine.command(dropped, Intent.RETURN, Actor.HELM, false, good(), tick);
        assertTrue(returned.accepted());
        assertEquals(SOL, returned.record().leg().orElseThrow().to());
        assertEquals(1000 - reached, returned.record().leg().orElseThrow().startPermille());
        // A resumed leg flies on with no route at all.
        WarpRecord v = machine.tick(resumed.record(), facts(f -> {
            f.route = WarpFacts.RouteFact.none();
            return f;
        }), tick + 1).record();
        assertEquals(State.CHARGING, v.state());
        assertEquals(Refusal.NOTHING_TO_RESUME, machine.command(WarpRecord.idle(SHIP), Intent.RESUME, Actor.HELM,
                false, good(), 1).refusal());
    }

    @Test
    void progressIsAPureFunctionOfTheTransitStartSoARestartGivesTheSameFraction() {
        At transit = inTransit();
        WarpRecord r = transit.record();
        assertEquals(0, WarpMachine.reachedAt(r, transit.tick()));
        assertEquals(500, WarpMachine.reachedAt(r, transit.tick() + TRANSIT / 2));
        assertEquals(1000, WarpMachine.reachedAt(r, transit.tick() + TRANSIT));
        assertEquals(TRANSIT / 2, WarpMachine.ticksLeft(r, transit.tick() + TRANSIT / 2));
    }

    @Test
    void anUnavailableDestinationAtArrivalDropsHerJustShort() {
        At transit = inTransit();
        WarpRecord r = transit.record();
        Step step = machine.tick(r, facts(f -> {
            f.destination = false;
            return f;
        }), transit.tick() + TRANSIT);
        assertEquals(State.DROPPING_OUT, step.record().state());
        assertEquals(DropCause.DESTINATION_LOST, step.record().dropCause());
        assertEquals(999, step.record().reachedPermille());
    }

    @Test
    void anInterdictionPullsHerOutOnlyInTransit() {
        At transit = inTransit();
        Step pulled = machine.interdict(transit.record(), transit.tick() + TRANSIT / 2);
        assertEquals(State.DROPPING_OUT, pulled.record().state());
        assertEquals(DropCause.INTERDICTED, pulled.record().dropCause());
        assertEquals(500, pulled.record().reachedPermille());
        assertEquals(WarpRecord.idle(SHIP), machine.interdict(WarpRecord.idle(SHIP), 5).record());
    }

    @Test
    void coolingDownRefusesAnotherArmUntilTheCoilsAreCool() {
        At transit = inTransit();
        WarpRecord r = transit.record();
        long tick = transit.tick();
        while (r.state() == State.TRANSIT) {
            r = machine.tick(r, good(), ++tick).record();
        }
        r = machine.placed(r, r.request(), ++tick).record();
        assertEquals(State.COOLDOWN, r.state());
        assertEquals(Refusal.COOLDOWN, arm(r, good(), tick).refusal());
    }

    @Test
    void theChecklistReportsEachGuard() {
        WarpRecord ready = ready().record();
        var checks = machine.checklist(ready, facts(f -> {
            f.speed = 50;
            return f;
        }));
        assertTrue(checks.stream().anyMatch(c -> c.check() == Refusal.TOO_FAST && !c.passes()));
        assertTrue(checks.stream().anyMatch(c -> c.check() == Refusal.NOT_CHARGED && c.passes()));
        assertTrue(checks.stream().anyMatch(c -> c.check() == Refusal.NOT_CONFIRMED && !c.passes()));
        assertTrue(checks.size() <= dev.voidcraft.model.warp.Warp.Progress.MAX_CHECKS);
    }

    @Test
    void turbulenceHeatsTheCoilsAndPastTheirLimitDropsHerOut() {
        At transit = inTransit();
        WarpRecord r = machine.turbulence(transit.record(), 2 * WarpRecord.HEAT_LIMIT).record();
        assertEquals(WarpRecord.HEAT_CEILING, r.heatMicro(), "capped at the ceiling");
        Step next = machine.tick(r, good(), transit.tick() + 1);
        assertEquals(State.DROPPING_OUT, next.record().state());
        assertEquals(DropCause.COIL_OVERHEAT, next.record().dropCause());
    }

    @Test
    void dragLengthensTheRestOfTheTransitWithoutMovingHerBack() {
        At transit = inTransit();
        long halfway = transit.tick() + TRANSIT / 2;
        int before = WarpMachine.reachedAt(transit.record(), halfway);
        WarpRecord dragged = machine.drag(transit.record(), 50, halfway).record();
        assertEquals(before, WarpMachine.reachedAt(dragged, halfway), "her place on the lane is kept");
        assertEquals(TRANSIT / 2 * 3 / 2, dragged.transitTicks(), "the rest, half again as long");
        long tick = halfway;
        while (WarpMachine.reachedAt(dragged, tick) < 1000) {
            tick++;
        }
        assertEquals(TRANSIT / 2 * 3 / 2, tick - halfway, "the remaining half takes half again as long");
    }
}
