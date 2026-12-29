package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpMachine.Actor;
import dev.voidcraft.domain.warp.WarpMachine.Step;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Intent;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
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

        WarpFacts build() {
            return new WarpFacts(enabled, route, new WarpFacts.DriveFacts(coils, damaged, CHARGE_WATTS, SUSTAIN_WATTS,
                    served, cooling, heatAtRated, REQUIRED, TRANSIT),
                    new WarpFacts.CoreFacts(producing, overheated, coolingFailed, scrammed), nav, critical, destroyed,
                    speed, inSpace, well, blockers, policy, destination, bubbleFull, false, linedUp);
        }
    }

    private Step arm(WarpRecord record, WarpFacts facts, long tick) {
        return machine.command(record, Intent.ARM, Actor.HELM, false, facts, tick);
    }

    /** Arms, validates and charges a ship to READY; returns the record and the tick reached. */
    private record At(WarpRecord record, long tick) { }

    private At ready() {
        WarpRecord r = arm(WarpRecord.idle(SHIP), good(), 1).record();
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
    void herCrewPicksTheWayUntilSheSpinsUpAndItIsKept() {
        At ready = ready();
        Step picked = machine.command(ready.record(), Intent.TRANSWARP, Actor.HELM, false, good(), ready.tick());
        assertTrue(picked.accepted());
        assertEquals(State.READY, picked.record().state(), "the field she holds serves any way");
        assertEquals(Warp.Kind.TRANSWARP, picked.record().way());
        assertEquals(Refusal.NOT_AUTHORISED, machine.command(ready.record(), Intent.RIPTIDE, Actor.ENGINEERING, false,
                good(), ready.tick()).refusal());

        WarpRecord r = machine.command(picked.record(), Intent.CONFIRM, Actor.ENGINEERING, false, good(),
                ready.tick()).record();
        r = machine.command(r, Intent.ENGAGE, Actor.HELM, false, good(), ready.tick()).record();
        assertEquals(Refusal.TOO_LATE, machine.command(r, Intent.NORMAL, Actor.HELM, false, good(),
                ready.tick()).refusal());
        long due = r.sinceTick() + WarpTuning.standard().spinUpTicks(Warp.Kind.TRANSWARP);
        assertEquals(WarpTuning.standard().spinUpTicks() + 8, due - r.sinceTick());
        assertTrue(machine.tick(r, good(), due - 1).effects().isEmpty(), "the hole is still opening");
        assertEquals(1, machine.tick(r, good(), due).effects().size());

        WarpRecord idle = machine.command(WarpRecord.idle(SHIP), Intent.RIPTIDE, Actor.CAPTAIN, false, good(), 1)
                .record();
        assertEquals(Warp.Kind.RIPTIDE, machine.command(idle, Intent.ARM, Actor.HELM, false, good(), 2).record().way());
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
