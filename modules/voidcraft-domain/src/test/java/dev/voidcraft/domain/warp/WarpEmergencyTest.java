package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpMachine.Actor;
import dev.voidcraft.domain.warp.WarpMachine.Authority;
import dev.voidcraft.domain.warp.WarpMachine.Step;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Intent;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * ADR-0171 Amendment 5: the emergency warp override. What it overrides (procedure: Engineering's confirmation, the
 * ship's condition, a mission kill, damaged coils, reactor heat warnings, the cooldown's threshold) and what it never
 * does (anything physical), who may order it, and that it runs the one lifecycle the ordinary warp runs.
 */
class WarpEmergencyTest {

    private static final ShipKey SHIP = new ShipKey(9);
    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");
    private static final CelestialKey CENTAURI = new CelestialKey("voidcraft", "centauri");
    private static final CelestialKey LANE = new CelestialKey("voidcraft", "lane/sol-centauri");
    private static final WarpLeg LEG = new WarpLeg(LANE, SOL, CENTAURI, 42L, 4.13e16, 0, "Sol", "Alpha Centauri");
    private static final long REQUIRED = 10_000;
    private static final long SUSTAIN_WATTS = 250;
    private static final long TRANSIT = 400;
    private static final Authority CREWED = new Authority(false, false);
    private static final Authority NO_CAPTAIN = new Authority(false, true);
    private static final Authority SINGLE_SEAT = new Authority(true, true);

    private final WarpMachine machine = new WarpMachine(WarpTuning.standard());

    /** A mutable fixture for the facts record; a battered ship is a few fields away from a healthy one. */
    static final class Builder {
        boolean enabled = true;
        WarpFacts.RouteFact route = new WarpFacts.RouteFact(WarpFacts.RouteStatus.CURRENT, Optional.of(LEG), true);
        int coils = 4;
        int damaged = 0;
        long chargeWatts = 1_000;
        long served = 1_000;
        long cooling = 600;
        long heatAtRated = 1_000;
        boolean producing = true;
        boolean overheated = false;
        boolean coolingFailed = false;
        boolean scrammed = false;
        boolean nav = true;
        boolean critical = false;
        boolean destroyed = false;
        boolean missionKilled = false;
        double speed = 5;
        boolean inSpace = true;
        boolean well = false;
        List<String> blockers = List.of();
        boolean policy = false;
        boolean destination = true;
        boolean bubbleFull = false;

        /** Under fire and badly hurt: critical, mission killed, a coil down, reactor running hot with cooling gone. */
        Builder battered() {
            critical = true;
            destroyed = true;
            missionKilled = true;
            damaged = 1;
            chargeWatts = 750;
            served = 750;
            overheated = true;
            coolingFailed = true;
            return this;
        }

        WarpFacts build() {
            return new WarpFacts(enabled, route, new WarpFacts.DriveFacts(coils, damaged, chargeWatts, SUSTAIN_WATTS,
                    served, cooling, heatAtRated, REQUIRED, TRANSIT),
                    new WarpFacts.CoreFacts(producing, overheated, coolingFailed, scrammed), nav, critical, destroyed,
                    speed, inSpace, well, blockers, policy, destination, bubbleFull, missionKilled);
        }
    }

    private static WarpFacts facts(UnaryOperator<Builder> edit) {
        return edit.apply(new Builder()).build();
    }

    private static WarpFacts good() {
        return facts(f -> f);
    }

    private static WarpFacts battered() {
        return facts(Builder::battered);
    }

    private Step cmd(WarpRecord r, Intent intent, Actor actor, Authority authority, WarpFacts facts, long tick) {
        return machine.command(r, intent, actor, authority, facts, tick);
    }

    private static boolean alarmed(Step step, ShipAlertKind kind) {
        return step.effects().contains(new WarpEffect.Alarm(kind));
    }

    private static boolean says(Step step, String words) {
        return step.effects().stream().anyMatch(e -> e instanceof WarpEffect.Alert a && a.text().contains(words));
    }

    private record At(WarpRecord record, long tick) { }

    /** Ticks a drive until it reaches a state, with the same facts each tick. */
    private At until(WarpRecord r, long tick, State state, WarpFacts facts) {
        while (r.state() != state) {
            r = machine.tick(r, facts, tick++).record();
            if (tick > 5_000) {
                throw new AssertionError("never reached " + state + ": " + r);
            }
        }
        return new At(r, tick);
    }

    /** The Captain authorises from IDLE on these facts and the drive charges to READY. */
    private At emergencyReady(WarpFacts facts) {
        Step authorised = cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED, facts, 1);
        assertTrue(authorised.accepted(), () -> "refused: " + authorised.refusal());
        return until(authorised.record(), 2, State.READY, facts);
    }

    /** Engages a READY emergency drive from the Helm and carries it through the spin-up into transit. */
    private At emergencyTransit(At ready, WarpFacts facts) {
        Step engaged = cmd(ready.record(), Intent.ENGAGE, Actor.HELM, CREWED, facts, ready.tick());
        assertTrue(engaged.accepted(), () -> "engage refused: " + engaged.refusal());
        WarpRecord r = engaged.record();
        long tick = ready.tick() + 1;
        boolean moved = false;
        while (!moved) {
            Step step = machine.tick(r, facts, tick);
            moved = step.effects().stream().anyMatch(e -> e instanceof WarpEffect.MoveToCorridor);
            r = step.record();
            tick++;
        }
        r = machine.departed(r, r.request(), tick).record();
        assertEquals(State.TRANSIT, r.state());
        return new At(r, tick);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The ordinary warp is unchanged.

    @Test
    void theOrdinaryWarpStillHoldsForEveryProceduralRestriction() {
        record Case(Refusal expected, UnaryOperator<Builder> edit) { }
        List<Case> cases = List.of(
                new Case(Refusal.COIL_DAMAGED, f -> { f.damaged = 1; return f; }),
                new Case(Refusal.UNSAFE_CONDITION, f -> { f.critical = true; return f; }),
                new Case(Refusal.CORE_OVERHEATED, f -> { f.overheated = true; return f; }),
                new Case(Refusal.COOLING_FAILED, f -> { f.coolingFailed = true; return f; }));
        for (Case c : cases) {
            WarpRecord armed = cmd(WarpRecord.idle(SHIP), Intent.ARM, Actor.HELM, CREWED, facts(c.edit()), 1)
                    .record();
            assertFalse(armed.emergency());
            Step validated = machine.tick(armed, facts(c.edit()), 2);
            assertEquals(State.IDLE, validated.record().state(), c.expected().name());
            assertEquals(c.expected(), validated.record().refusal());
            assertTrue(validated.effects().stream().noneMatch(e -> e instanceof WarpEffect.Alarm),
                    "an ordinary warp raises no emergency alarm");
        }
        // A mission kill stands an ordinary warp down, now named for what it is.
        WarpRecord armed = cmd(WarpRecord.idle(SHIP), Intent.ARM, Actor.HELM, CREWED, facts(f -> {
            f.destroyed = true;
            f.missionKilled = true;
            return f;
        }), 1).record();
        assertEquals(Refusal.MISSION_KILLED, machine.tick(armed, facts(f -> {
            f.destroyed = true;
            f.missionKilled = true;
            return f;
        }), 2).record().refusal());
    }

    @Test
    void theOrdinaryWarpStillNeedsEngineeringAndTheHelmAlone() {
        WarpRecord r = cmd(WarpRecord.idle(SHIP), Intent.ARM, Actor.HELM, CREWED, good(), 1).record();
        At ready = until(r, 2, State.READY, good());
        assertEquals(Refusal.NOT_CONFIRMED, cmd(ready.record(), Intent.ENGAGE, Actor.HELM, CREWED, good(),
                ready.tick()).refusal());
        assertEquals(Refusal.NOT_AUTHORISED, cmd(ready.record(), Intent.ENGAGE, Actor.CAPTAIN, CREWED, good(),
                ready.tick()).refusal(), "the Captain engages only an emergency warp");
        assertEquals(Refusal.NOT_AUTHORISED, cmd(ready.record(), Intent.CONFIRM, Actor.HELM, CREWED, good(),
                ready.tick()).refusal());
        // The old boolean entry point is the same as the authority it stands for.
        assertEquals(Refusal.NOT_AUTHORISED, machine.command(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.HELM,
                false, good(), 1).refusal());
        assertTrue(machine.command(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.HELM, true, good(), 1)
                .accepted());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // A battered ship escapes.

    @Test
    void aCriticalMissionKilledShipUnderFireEscapesWithoutEngineering() {
        WarpFacts facts = battered();
        Step authorised = cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED, facts, 1);
        assertTrue(authorised.accepted());
        assertTrue(authorised.record().emergency());
        assertEquals(State.VALIDATING, authorised.record().state());
        assertTrue(alarmed(authorised, ShipAlertKind.EMERGENCY_WARP_AUTHORIZED));
        assertTrue(alarmed(authorised, ShipAlertKind.ENGINEERING_CONFIRMATION_OVERRIDDEN));
        assertTrue(says(authorised, "WARNING: EMERGENCY WARP AUTHORIZED."));
        assertTrue(says(authorised, "ENGINEERING CONFIRMATION OVERRIDDEN."));
        assertTrue(says(authorised, "Overriding: "));

        Step validated = machine.tick(authorised.record(), facts, 2);
        assertEquals(State.CHARGING, validated.record().state());
        assertTrue(alarmed(validated, ShipAlertKind.EMERGENCY_WARP_CHARGING));
        assertTrue(says(validated, "EMERGENCY WARP FIELD CHARGING on 3 of 4 coils."));
        assertTrue(validated.effects().contains(new WarpEffect.DemandPower(750)), "only the working coils draw");

        At ready = until(validated.record(), 3, State.READY, facts);
        assertFalse(ready.record().confirmed(), "nobody at Engineering confirmed");
        Step engaged = cmd(ready.record(), Intent.ENGAGE, Actor.HELM, CREWED, facts, ready.tick());
        assertTrue(engaged.accepted(), () -> "refused: " + engaged.refusal());
        assertTrue(alarmed(engaged, ShipAlertKind.EMERGENCY_WARP_ENGAGING));
        assertTrue(says(engaged, "ENGAGING EMERGENCY WARP."));

        At transit = emergencyTransit(ready, facts);
        WarpRecord t = transit.record();
        long tick = transit.tick();
        while (t.state() == State.TRANSIT) {
            t = machine.tick(t, facts, ++tick).record();
        }
        assertEquals(State.ARRIVING, t.state());
        WarpRecord placed = machine.placed(t, t.request(), tick + 1).record();
        assertEquals(State.COOLDOWN, placed.state());
        assertFalse(placed.emergency(), "the authorisation is for one attempt");
    }

    @Test
    void theOverriddenListNamesEveryProceduralRestrictionAndNothingPhysical() {
        WarpRecord cooling = WarpRecord.idle(SHIP).edit().to(State.COOLDOWN, 1).build();
        List<Refusal> overridden = WarpMachine.overridden(cooling, battered());
        assertEquals(List.of(Refusal.NOT_CONFIRMED, Refusal.UNSAFE_CONDITION, Refusal.MISSION_KILLED,
                Refusal.COIL_DAMAGED, Refusal.CORE_OVERHEATED, Refusal.COOLING_FAILED, Refusal.COOLDOWN), overridden);
        assertTrue(overridden.stream().allMatch(Refusal::overridable));
        assertEquals(List.of(Refusal.NOT_CONFIRMED), WarpMachine.overridden(WarpRecord.idle(SHIP), good()));
        // A ship that is really destroyed is not "mission killed" and nothing overrides it.
        assertFalse(WarpMachine.overridden(WarpRecord.idle(SHIP), facts(f -> {
            f.destroyed = true;
            return f;
        })).contains(Refusal.MISSION_KILLED));
    }

    @Test
    void everyRefusalIsClassifiedAndThePhysicalOnesAreMandatory() {
        Set<Refusal> overridable = EnumSet.of(Refusal.NOT_CONFIRMED, Refusal.UNSAFE_CONDITION,
                Refusal.MISSION_KILLED, Refusal.COIL_DAMAGED, Refusal.CORE_OVERHEATED, Refusal.COOLING_FAILED,
                Refusal.COOLDOWN);
        for (Refusal r : Refusal.values()) {
            assertEquals(overridable.contains(r), r.overridable(), r.name());
        }
        for (Refusal r : List.of(Refusal.DESTROYED, Refusal.NO_FUNCTIONAL_COIL, Refusal.NO_DRIVE,
                Refusal.CORE_OFFLINE, Refusal.INSUFFICIENT_POWER, Refusal.NAVIGATION_LOST, Refusal.NO_ROUTE,
                Refusal.DESTINATION_UNAVAILABLE, Refusal.IN_GRAVITY_WELL, Refusal.BLOCKED, Refusal.BUBBLE_FULL,
                Refusal.TOO_FAST, Refusal.NOT_CHARGED, Refusal.COIL_OVERHEATED, Refusal.POLICY, Refusal.DISABLED,
                Refusal.NOT_IN_SPACE, Refusal.NOT_AUTHORISED)) {
            assertFalse(r.overridable(), r.name());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Coils.

    @Test
    void itRunsOnTheWorkingCoilsAlone() {
        WarpFacts facts = facts(f -> {
            f.damaged = 3;
            f.chargeWatts = 250;
            f.served = 250;
            return f;
        });
        Step authorised = cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED, facts, 1);
        assertTrue(authorised.accepted());
        assertTrue(says(authorised, Refusal.COIL_DAMAGED.text()));
        Step validated = machine.tick(authorised.record(), facts, 2);
        assertTrue(says(validated, "on 1 of 4 coils"));
        At ready = until(validated.record(), 3, State.READY, facts);
        assertEquals(REQUIRED, ready.record().chargeWattTicks());
        assertTrue(cmd(ready.record(), Intent.ENGAGE, Actor.HELM, CREWED, facts, ready.tick()).accepted());
    }

    @Test
    void noWorkingCoilIsRefusedWhateverTheMinimumsSay() {
        WarpFacts allDamaged = facts(f -> {
            f.damaged = 4;
            f.chargeWatts = 0;
            f.served = 0;
            return f;
        });
        assertEquals(Refusal.NO_FUNCTIONAL_COIL, cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED,
                allDamaged, 1).refusal());
        // A drive whose counts say a coil works but which draws nothing is no drive either: the minimum field of one
        // watt-tick must not let it through.
        WarpFacts noDraw = facts(f -> {
            f.chargeWatts = 0;
            return f;
        });
        assertEquals(Refusal.NO_FUNCTIONAL_COIL, cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED,
                noDraw, 1).refusal());
        WarpFacts noCoils = facts(f -> {
            f.coils = 0;
            f.chargeWatts = 0;
            return f;
        });
        assertEquals(Refusal.NO_DRIVE, cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED,
                noCoils, 1).refusal());
        assertEquals(Refusal.NO_FUNCTIONAL_COIL, machine.emergencyBlock(WarpRecord.idle(SHIP), allDamaged));
    }

    @Test
    void losingTheLastWorkingCoilWhileChargingHoldsItAndInTransitDropsHerOut() {
        At ready = emergencyReady(good());
        WarpFacts allDamaged = facts(f -> {
            f.damaged = 4;
            f.chargeWatts = 0;
            f.served = 0;
            return f;
        });
        WarpRecord held = machine.tick(ready.record(), allDamaged, ready.tick()).record();
        assertEquals(Refusal.NO_FUNCTIONAL_COIL, held.refusal());
        assertTrue(held.emergency(), "a hold does not cancel the authorisation");

        At transit = emergencyTransit(emergencyReady(good()), good());
        Step dropped = machine.tick(transit.record(), allDamaged, transit.tick() + 10);
        assertEquals(State.DROPPING_OUT, dropped.record().state());
        assertEquals(DropCause.COIL_LOST, dropped.record().dropCause());
        assertTrue(alarmed(dropped, ShipAlertKind.EMERGENCY_WARP_FAILED));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Power.

    @Test
    void aStarvedFieldIsNamedInsufficientPowerAndNeverCharges() {
        WarpFacts starved = facts(f -> {
            f.served = 0;
            return f;
        });
        Step authorised = cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED, starved, 1);
        WarpRecord r = machine.tick(authorised.record(), starved, 2).record();
        assertEquals(State.CHARGING, r.state());
        boolean told = false;
        for (long tick = 3; tick < 300; tick++) {
            Step step = machine.tick(r, starved, tick);
            told |= says(step, "INSUFFICIENT POWER");
            r = step.record();
        }
        assertTrue(told);
        assertEquals(State.CHARGING, r.state());
        assertEquals(Refusal.INSUFFICIENT_POWER, r.refusal());
        assertEquals(0, r.chargeWattTicks());
        assertEquals(Refusal.NOT_CHARGED, cmd(r, Intent.ENGAGE, Actor.HELM, CREWED, starved, 300).refusal());
        // Power back: the name clears and the field charges.
        WarpRecord back = machine.tick(r, good(), 301).record();
        assertEquals(Refusal.NONE, back.refusal());
        assertTrue(back.chargeWattTicks() > 0);
    }

    @Test
    void aReactorThatProducesNothingRefusesAndFailingInValidationRaisesThePowerAlarm() {
        WarpFacts dark = facts(f -> {
            f.producing = false;
            return f;
        });
        assertEquals(Refusal.CORE_OFFLINE, cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED, dark,
                1).refusal());
        WarpRecord authorised = cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED, good(), 1)
                .record();
        Step failed = machine.tick(authorised, dark, 2);
        assertEquals(State.IDLE, failed.record().state());
        assertEquals(Refusal.CORE_OFFLINE, failed.record().refusal());
        assertFalse(failed.record().emergency());
        assertTrue(alarmed(failed, ShipAlertKind.EMERGENCY_WARP_POWER_FAILED));
        assertTrue(says(failed, "EMERGENCY WARP FAILED: INSUFFICIENT POWER."));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Physical limits.

    @Test
    void everyPhysicalLimitStillStopsIt() {
        record Case(Refusal expected, UnaryOperator<Builder> edit) { }
        List<Case> cases = List.of(
                new Case(Refusal.DESTROYED, f -> { f.destroyed = true; return f; }),
                new Case(Refusal.DISABLED, f -> { f.enabled = false; return f; }),
                new Case(Refusal.POLICY, f -> { f.policy = true; return f; }),
                new Case(Refusal.NOT_IN_SPACE, f -> { f.inSpace = false; return f; }),
                new Case(Refusal.NAVIGATION_LOST, f -> { f.nav = false; return f; }),
                new Case(Refusal.BLOCKED, f -> { f.blockers = List.of("a tractor beam holds her"); return f; }),
                new Case(Refusal.IN_GRAVITY_WELL, f -> { f.well = true; return f; }),
                new Case(Refusal.DESTINATION_UNAVAILABLE, f -> { f.destination = false; return f; }),
                new Case(Refusal.NO_ROUTE, f -> { f.route = WarpFacts.RouteFact.none(); return f; }));
        for (Case c : cases) {
            Step refused = cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED, facts(c.edit()), 1);
            assertEquals(c.expected(), refused.refusal(), c.expected().name());
            assertEquals(WarpRecord.idle(SHIP), refused.record());
            assertFalse(c.expected().overridable());
            assertEquals(c.expected(), machine.emergencyBlock(WarpRecord.idle(SHIP), facts(c.edit())),
                    c.expected().name());
        }
        assertEquals(Refusal.NONE, machine.emergencyBlock(WarpRecord.idle(SHIP), battered()));
    }

    @Test
    void engagingStillNeedsTheFieldTheBubbleAndASafeSpeed() {
        At ready = emergencyReady(good());
        assertEquals(Refusal.BUBBLE_FULL, cmd(ready.record(), Intent.ENGAGE, Actor.HELM, CREWED, facts(f -> {
            f.bubbleFull = true;
            return f;
        }), ready.tick()).refusal());
        assertEquals(Refusal.TOO_FAST, cmd(ready.record(), Intent.ENGAGE, Actor.HELM, CREWED, facts(f -> {
            f.speed = 400;
            return f;
        }), ready.tick()).refusal());
        assertEquals(Refusal.IN_GRAVITY_WELL, cmd(ready.record(), Intent.ENGAGE, Actor.HELM, CREWED, facts(f -> {
            f.well = true;
            return f;
        }), ready.tick()).refusal());
        WarpRecord charging = cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED, good(), 1)
                .record();
        assertEquals(Refusal.NOT_CHARGED, cmd(charging, Intent.ENGAGE, Actor.HELM, CREWED, good(), 1).refusal());
    }

    @Test
    void aDestroyedShipCannotGoButAMissionKilledOneCan() {
        assertEquals(Refusal.DESTROYED, cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED,
                facts(f -> {
                    f.destroyed = true;
                    return f;
                }), 1).refusal());
        WarpFacts killed = facts(f -> {
            f.destroyed = true;
            f.missionKilled = true;
            return f;
        });
        assertTrue(cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED, killed, 1).accepted());
        // Destroyed while charging: the emergency stands down, as it would for an ordinary warp.
        At ready = emergencyReady(killed);
        Step wrecked = machine.tick(ready.record(), facts(f -> {
            f.destroyed = true;
            return f;
        }), ready.tick());
        assertEquals(State.IDLE, wrecked.record().state());
        assertEquals(Refusal.DESTROYED, wrecked.record().refusal());
        assertTrue(alarmed(wrecked, ShipAlertKind.EMERGENCY_WARP_FAILED));
        assertThrows(IllegalArgumentException.class, () -> new WarpFacts(true, WarpFacts.RouteFact.none(),
                WarpFacts.DriveFacts.none(), new WarpFacts.CoreFacts(true, false, false, false), true, false, false,
                0, true, false, List.of(), false, true, false, true), "a mission kill is a kind of destroyed");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Authority.

    @Test
    void onlyTheCaptainOrAHelmWithNobodyInTheChairMayAuthorise() {
        WarpRecord idle = WarpRecord.idle(SHIP);
        assertEquals(Refusal.NOT_AUTHORISED, cmd(idle, Intent.EMERGENCY, Actor.ENGINEERING, SINGLE_SEAT, good(), 1)
                .refusal(), "Engineering's sign-off is the thing overridden");
        assertEquals(Refusal.NOT_AUTHORISED, cmd(idle, Intent.EMERGENCY, Actor.HELM, CREWED, good(), 1).refusal(),
                "a Helm with the Captain in the chair cannot");
        assertTrue(cmd(idle, Intent.EMERGENCY, Actor.CAPTAIN, CREWED, good(), 1).accepted());
        assertTrue(cmd(idle, Intent.EMERGENCY, Actor.HELM, NO_CAPTAIN, good(), 1).accepted());
        assertTrue(cmd(idle, Intent.EMERGENCY, Actor.HELM, SINGLE_SEAT, good(), 1).accepted());
        assertTrue(cmd(idle, Intent.EMERGENCY, Actor.SERVER, CREWED, good(), 1).accepted());
        assertThrows(IllegalArgumentException.class, () -> new Authority(true, false));
    }

    @Test
    void theHelmOrTheCaptainMayEngageAnAuthorisedEmergencyAndEngineeringMayNot() {
        At ready = emergencyReady(good());
        assertEquals(Refusal.NOT_AUTHORISED, cmd(ready.record(), Intent.ENGAGE, Actor.ENGINEERING, CREWED, good(),
                ready.tick()).refusal());
        assertTrue(cmd(ready.record(), Intent.ENGAGE, Actor.CAPTAIN, CREWED, good(), ready.tick()).accepted());
        assertTrue(cmd(ready.record(), Intent.ENGAGE, Actor.HELM, CREWED, good(), ready.tick()).accepted());
    }

    @Test
    void aSingleSeatShipGoesFromTheHelmAlone() {
        WarpFacts facts = battered();
        Step authorised = cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.HELM, SINGLE_SEAT, facts, 1);
        assertTrue(authorised.accepted());
        At ready = until(authorised.record(), 2, State.READY, facts);
        assertTrue(cmd(ready.record(), Intent.ENGAGE, Actor.HELM, SINGLE_SEAT, facts, ready.tick()).accepted());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Switching an ordinary warp, and the authorisation's life.

    @Test
    void switchingAnOrdinaryWarpKeepsItsCharge() {
        WarpRecord armed = cmd(WarpRecord.idle(SHIP), Intent.ARM, Actor.HELM, CREWED, good(), 1).record();
        WarpRecord r = armed;
        for (long tick = 2; tick < 6; tick++) {
            r = machine.tick(r, good(), tick).record();
        }
        assertEquals(State.CHARGING, r.state());
        long charge = r.chargeWattTicks();
        assertTrue(charge > 0);
        Step switched = cmd(r, Intent.EMERGENCY, Actor.CAPTAIN, CREWED, good(), 6);
        assertTrue(switched.accepted());
        assertEquals(State.CHARGING, switched.record().state());
        assertEquals(charge, switched.record().chargeWattTicks());
        assertEquals(r.request(), switched.record().request(), "the same attempt");
        assertTrue(alarmed(switched, ShipAlertKind.EMERGENCY_WARP_CHARGING));

        // From READY too, and a confirmed field is not "overridden".
        At ready = until(armed, 2, State.READY, good());
        WarpRecord confirmed = cmd(ready.record(), Intent.CONFIRM, Actor.ENGINEERING, CREWED, good(), ready.tick())
                .record();
        Step fromReady = cmd(confirmed, Intent.EMERGENCY, Actor.CAPTAIN, CREWED, good(), ready.tick());
        assertEquals(State.READY, fromReady.record().state());
        assertEquals(REQUIRED, fromReady.record().chargeWattTicks());
        assertFalse(alarmed(fromReady, ShipAlertKind.ENGINEERING_CONFIRMATION_OVERRIDDEN));

        // A held ordinary warp is released by the switch: the hold was procedural.
        WarpRecord held = machine.tick(r, facts(f -> {
            f.critical = true;
            return f;
        }), 6).record();
        assertEquals(Refusal.UNSAFE_CONDITION, held.refusal());
        WarpRecord released = cmd(held, Intent.EMERGENCY, Actor.CAPTAIN, CREWED, facts(f -> {
            f.critical = true;
            return f;
        }), 7).record();
        assertEquals(Refusal.NONE, released.refusal());
        WarpRecord charging = machine.tick(released, facts(f -> {
            f.critical = true;
            return f;
        }), 8).record();
        assertTrue(charging.chargeWattTicks() > held.chargeWattTicks());
    }

    @Test
    void aSecondAuthorisationChangesNothingAndRepeatsNoAlarm() {
        WarpRecord authorised = cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED, good(), 1)
                .record();
        Step again = cmd(authorised, Intent.EMERGENCY, Actor.CAPTAIN, CREWED, good(), 2);
        assertTrue(again.accepted());
        assertEquals(authorised, again.record());
        assertTrue(again.effects().isEmpty());
    }

    @Test
    void damageWhileChargingDoesNotCancelTheAuthorisation() {
        WarpRecord r = cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED, good(), 1).record();
        r = machine.tick(r, good(), 2).record();
        long before = r.chargeWattTicks();
        Step hit = machine.tick(r, battered(), 3);
        assertTrue(hit.record().emergency());
        assertEquals(State.CHARGING, hit.record().state());
        assertEquals(Refusal.NONE, hit.record().refusal());
        assertTrue(hit.record().chargeWattTicks() > before);
    }

    @Test
    void aFailureInTheSpinUpVentsTheFieldBeforeAnyMove() {
        At ready = emergencyReady(good());
        WarpRecord engaging = cmd(ready.record(), Intent.ENGAGE, Actor.HELM, CREWED, good(), ready.tick()).record();
        Step lost = machine.tick(engaging, facts(f -> {
            f.scrammed = true;
            return f;
        }), ready.tick() + 5);
        assertEquals(State.COOLDOWN, lost.record().state());
        assertEquals(Refusal.CORE_OFFLINE, lost.record().refusal());
        assertFalse(lost.record().emergency());
        assertTrue(lost.effects().stream().noneMatch(e -> e instanceof WarpEffect.MoveToCorridor));
        assertTrue(alarmed(lost, ShipAlertKind.EMERGENCY_WARP_POWER_FAILED));
        // Ordinary damage in the spin-up does not stop it.
        Step battered = machine.tick(engaging, battered(), ready.tick() + 5);
        assertEquals(State.ENGAGING, battered.record().state());
        // Once the move is named nothing in the spin-up undoes it.
        Step late = machine.tick(engaging, facts(f -> {
            f.scrammed = true;
            return f;
        }), ready.tick() + WarpTuning.standard().spinUpTicks());
        assertTrue(late.effects().contains(new WarpEffect.MoveToCorridor(engaging.request())));
    }

    @Test
    void aDropOutInTransitIsTheSameEmergencyDropOutAndRaisesTheFailure() {
        record Case(DropCause cause, UnaryOperator<Builder> edit, int ticks, ShipAlertKind alarm) { }
        List<Case> cases = List.of(
                new Case(DropCause.CORE_LOST, f -> { f.scrammed = true; return f; }, 1,
                        ShipAlertKind.EMERGENCY_WARP_POWER_FAILED),
                new Case(DropCause.POWER_LOST, f -> { f.served = 0; return f; }, 60,
                        ShipAlertKind.EMERGENCY_WARP_POWER_FAILED),
                new Case(DropCause.COIL_OVERHEAT, f -> { f.heatAtRated = 2_000_000; return f; }, 1,
                        ShipAlertKind.EMERGENCY_WARP_FAILED));
        for (Case c : cases) {
            At transit = emergencyTransit(emergencyReady(good()), good());
            WarpRecord r = transit.record();
            long tick = transit.tick();
            Step step = null;
            for (int i = 0; i < c.ticks(); i++) {
                step = machine.tick(r, facts(c.edit()), ++tick);
                r = step.record();
            }
            assertEquals(State.DROPPING_OUT, r.state(), c.cause().name());
            assertEquals(c.cause(), r.dropCause());
            assertTrue(alarmed(step, c.alarm()), c.cause().name());
            WarpRecord placed = machine.placed(r, r.request(), tick + 1).record();
            assertEquals(State.COOLDOWN, placed.state());
            assertFalse(placed.emergency());
        }
        // An interdiction and a lost destination are the same drop-outs.
        At transit = emergencyTransit(emergencyReady(good()), good());
        Step pulled = machine.interdict(transit.record(), transit.tick() + TRANSIT / 2);
        assertEquals(DropCause.INTERDICTED, pulled.record().dropCause());
        Step lost = machine.tick(transit.record(), facts(f -> {
            f.destination = false;
            return f;
        }), transit.tick() + TRANSIT);
        assertEquals(DropCause.DESTINATION_LOST, lost.record().dropCause());
        // An abort is the crew's choice, not a failure.
        Step aborted = cmd(transit.record(), Intent.ABORT, Actor.CAPTAIN, CREWED, good(), transit.tick() + 2);
        assertEquals(DropCause.ABORTED, aborted.record().dropCause());
        assertFalse(alarmed(aborted, ShipAlertKind.EMERGENCY_WARP_FAILED));
    }

    @Test
    void anAbortClearsTheAuthorisationAndTheNextArmIsOrdinary() {
        WarpRecord authorised = cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED, good(), 1)
                .record();
        WarpRecord aborted = cmd(authorised, Intent.ABORT, Actor.HELM, CREWED, good(), 2).record();
        assertFalse(aborted.emergency());
        WarpRecord rearmed = cmd(aborted, Intent.ARM, Actor.HELM, CREWED, good(), 3).record();
        assertFalse(rearmed.emergency());
        // Aborted in the spin-up: the field vents and the authorisation goes with it.
        At ready = emergencyReady(good());
        WarpRecord engaging = cmd(ready.record(), Intent.ENGAGE, Actor.HELM, CREWED, good(), ready.tick()).record();
        WarpRecord vented = cmd(engaging, Intent.ABORT, Actor.HELM, CREWED, good(), ready.tick() + 1).record();
        assertEquals(State.COOLDOWN, vented.state());
        assertFalse(vented.emergency());
    }

    @Test
    void aRouteChangedToAnotherLaneStandsTheEmergencyDown() {
        WarpRecord r = cmd(WarpRecord.idle(SHIP), Intent.EMERGENCY, Actor.CAPTAIN, CREWED, good(), 1).record();
        r = machine.tick(r, good(), 2).record();
        CelestialKey other = new CelestialKey("voidcraft", "lane/sol-barnard");
        WarpLeg elsewhere = new WarpLeg(other, SOL, new CelestialKey("voidcraft", "barnard"), 43L, 5.6e16, 0, "Sol",
                "Barnard's Star");
        Step changed = machine.tick(r, facts(f -> {
            f.route = new WarpFacts.RouteFact(WarpFacts.RouteStatus.CURRENT, Optional.of(elsewhere), true);
            return f;
        }), 3);
        assertEquals(State.IDLE, changed.record().state());
        assertEquals(Refusal.ROUTE_SUPERSEDED, changed.record().refusal());
        assertFalse(changed.record().emergency());
    }

    @Test
    void theCooldownThresholdIsOverriddenButTheCoilsHeatLimitIsNot() {
        At transit = emergencyTransit(emergencyReady(good()), good());
        WarpRecord t = transit.record();
        long tick = transit.tick();
        while (t.state() == State.TRANSIT) {
            t = machine.tick(t, good(), ++tick).record();
        }
        WarpRecord cooling = machine.placed(t, t.request(), tick + 1).record();
        assertEquals(State.COOLDOWN, cooling.state());
        assertEquals(Refusal.COOLDOWN, cmd(cooling, Intent.ARM, Actor.HELM, CREWED, good(), tick + 2).refusal());
        Step again = cmd(cooling, Intent.EMERGENCY, Actor.CAPTAIN, CREWED, good(), tick + 2);
        assertTrue(again.accepted(), () -> "refused: " + again.refusal());
        assertTrue(again.record().emergency());
        WarpRecord.Builder hot = cooling.edit();
        hot.heat = WarpRecord.HEAT_LIMIT;
        WarpRecord tooHot = hot.build();
        assertEquals(Refusal.COIL_OVERHEATED, cmd(tooHot, Intent.EMERGENCY, Actor.CAPTAIN, CREWED, good(),
                tick + 2).refusal());
    }

    @Test
    void anEmergencyIsRefusedOnceTheDriveIsUnderWay() {
        At ready = emergencyReady(good());
        WarpRecord engaging = cmd(ready.record(), Intent.ENGAGE, Actor.HELM, CREWED, good(), ready.tick()).record();
        assertEquals(Refusal.BUSY, cmd(engaging, Intent.EMERGENCY, Actor.CAPTAIN, CREWED, good(), ready.tick())
                .refusal());
        At transit = emergencyTransit(emergencyReady(good()), good());
        assertEquals(Refusal.BUSY, machine.emergencyBlock(transit.record(), good()));
    }

    @Test
    void aRecordOnlyCarriesTheAuthorisationWithALegInHand() {
        assertThrows(IllegalArgumentException.class, () -> {
            WarpRecord.Builder b = WarpRecord.idle(SHIP).edit();
            b.emergency = true;
            b.build();
        });
    }
}
