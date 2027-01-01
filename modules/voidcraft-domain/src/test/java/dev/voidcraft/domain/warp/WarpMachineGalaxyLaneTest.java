package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.warp.WarpMachine.Actor;
import dev.voidcraft.domain.warp.WarpMachine.Step;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Intent;
import dev.voidcraft.model.warp.Warp.Kind;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.util.Optional;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * ADR-0194: the warp drive flies a lane that needs Transwarp only by Transwarp, with a working core, at every order
 * that could start or carry on a warp along it: ARM, RESUME, RETURN, the emergency override and every tick in hand.
 */
class WarpMachineGalaxyLaneTest {

    private static final ShipKey SHIP = new ShipKey(7);
    private static final CelestialKey VAEL = new CelestialKey("voidcraft", "vael");
    private static final CelestialKey ILITH = new CelestialKey("voidcraft", "ilith");
    private static final CelestialKey GATED = new CelestialKey("voidcraft", "lane/vael-ilith");
    private static final WarpLeg LEG = new WarpLeg(GATED, VAEL, ILITH, 42L, 3.784e17, 0, "Vael", "Ilith");
    private static final WarpFacts.LaneRules RULES = lane -> lane.equals(GATED) ? Optional.of(Kind.TRANSWARP)
            : Optional.empty();

    private final WarpMachine machine = new WarpMachine(WarpTuning.standard());

    private static WarpFacts facts(UnaryOperator<WarpMachineTest.Builder> edit) {
        WarpMachineTest.Builder b = new WarpMachineTest.Builder();
        b.route = new WarpFacts.RouteFact(WarpFacts.RouteStatus.CURRENT, Optional.of(LEG), true);
        return edit.apply(b).build().withLaneRules(RULES);
    }

    private static WarpFacts good() {
        return facts(f -> f);
    }

    private static WarpFacts noTranswarpCore() {
        return facts(f -> {
            f.transwarp = Optional.empty();
            return f;
        });
    }

    private Step order(WarpRecord record, Intent intent, WarpFacts facts, long tick) {
        Actor actor = switch (intent) {
            case CONFIRM -> Actor.ENGINEERING;
            case EMERGENCY -> Actor.CAPTAIN;
            default -> Actor.HELM;
        };
        return machine.command(record, intent, actor, false, facts, tick);
    }

    private WarpRecord chosen(Kind kind) {
        Intent intent = switch (kind) {
            case NORMAL -> Intent.NORMAL;
            case TRANSWARP -> Intent.TRANSWARP;
            case RIPTIDE -> Intent.RIPTIDE;
        };
        WarpRecord idle = WarpRecord.idle(SHIP);
        return kind == Kind.NORMAL ? idle : order(idle, intent, good(), 1).record();
    }

    @Test
    void warpAndRiptideAreRefusedAtArmInWords() {
        for (Kind kind : new Kind[] {Kind.NORMAL, Kind.RIPTIDE}) {
            Step step = order(chosen(kind), Intent.ARM, good(), 2);
            assertEquals(Refusal.NEEDS_TRANSWARP, step.refusal(), kind.name());
            assertEquals(State.IDLE, step.record().state());
        }
        assertTrue(Refusal.NEEDS_TRANSWARP.text().contains("Transwarp"));
        assertFalse(Refusal.NEEDS_TRANSWARP.fix().isEmpty());
        assertFalse(Refusal.NEEDS_TRANSWARP.overridable(), "a lane's drive is physical: no emergency overrides it");
        assertTrue(order(WarpRecord.idle(SHIP), Intent.ARM, good().withLaneRules(WarpFacts.LaneRules.NONE), 2)
                .accepted(), "the same leg with no lane rule arms as before");
    }

    @Test
    void theChecklistNamesTheLanesDrive() {
        assertTrue(machine.checklist(chosen(Kind.NORMAL), good()).stream()
                .anyMatch(check -> check.check() == Refusal.NEEDS_TRANSWARP && !check.passes()));
        assertTrue(machine.checklist(chosen(Kind.TRANSWARP), good()).stream()
                .anyMatch(check -> check.check() == Refusal.NEEDS_TRANSWARP && check.passes()));
        assertTrue(machine.checklist(chosen(Kind.NORMAL), good().withLaneRules(WarpFacts.LaneRules.NONE)).stream()
                .noneMatch(check -> check.check() == Refusal.NEEDS_TRANSWARP), "an ordinary lane has no such line");
    }

    /** Transwarp arms, charges, engages and arrives on the gated lane. */
    @Test
    void transwarpCrosses() {
        WarpRecord r = order(chosen(Kind.TRANSWARP), Intent.ARM, good(), 2).record();
        assertEquals(State.VALIDATING, r.state());
        long tick = 3;
        while (r.state() != State.READY) {
            r = machine.tick(r, good(), tick++).record();
            assertTrue(tick < 2_000, "never charged");
        }
        r = order(r, Intent.CONFIRM, good(), tick).record();
        Step engaged = order(r, Intent.ENGAGE, good(), tick);
        assertTrue(engaged.accepted(), () -> "engage refused: " + engaged.refusal());
        r = engaged.record();
        boolean moved = false;
        while (!moved) {
            Step step = machine.tick(r, good(), ++tick);
            moved = step.effects().stream().anyMatch(e -> e instanceof WarpEffect.MoveToCorridor);
            r = step.record();
        }
        r = machine.departed(r, r.request(), ++tick).record();
        assertEquals(State.TRANSIT, r.state());
        while (r.state() == State.TRANSIT) {
            r = machine.tick(r, good(), ++tick).record();
        }
        assertEquals(State.ARRIVING, r.state());
        assertEquals(DropCause.NONE, r.dropCause());
        assertEquals(1000, r.reachedPermille());
    }

    @Test
    void aCoreLostInTheVoidDropsHerAndNoOtherDriveTakesHerOnUntilItIsRepaired() {
        WarpRecord.Builder b = chosen(Kind.TRANSWARP).edit().to(State.TRANSIT, 10);
        b.request = 1;
        b.leg = Optional.of(LEG);
        b.transitStart = 10;
        b.transitTicks = 400;
        b.coreAtArm = good().driveCores().grade(Kind.TRANSWARP);
        Step lost = machine.tick(b.build(), noTranswarpCore(), 210);
        assertEquals(State.DROPPING_OUT, lost.record().state());
        assertEquals(DropCause.DRIVE_CORE_LOST, lost.record().dropCause());
        WarpRecord r = machine.placed(lost.record(), lost.record().request(), 211).record();
        long tick = 212;
        while (r.state() == State.COOLDOWN) {
            r = machine.tick(r, noTranswarpCore(), tick++).record();
        }
        assertEquals(State.IDLE, r.state());
        assertTrue(r.interrupted().isPresent(), "she is out between the galaxies, with the rest of her lane");
        WarpFacts noRoute = noTranswarpCore().withRoute(WarpFacts.RouteFact.none());
        assertEquals(Refusal.NO_DRIVE_CORE, order(r, Intent.RESUME, noRoute, tick).refusal());
        assertEquals(Refusal.NO_DRIVE_CORE, order(r, Intent.RETURN, noRoute, tick).refusal());
        WarpRecord byWarp = order(r, Intent.NORMAL, noRoute, tick).record();
        assertEquals(Kind.NORMAL, byWarp.kind(), "between warps she may choose Warp");
        assertEquals(Refusal.NEEDS_TRANSWARP, order(byWarp, Intent.RESUME, noRoute, tick).refusal());
        assertEquals(Refusal.NEEDS_TRANSWARP, order(byWarp, Intent.RETURN, noRoute, tick).refusal());
        assertEquals(Refusal.NO_ROUTE, order(byWarp, Intent.EMERGENCY, noRoute, tick).refusal(),
                "an emergency warp arms the route's leg, never the rest of a lane");
        assertEquals(Refusal.NEEDS_TRANSWARP, order(byWarp, Intent.EMERGENCY, noTranswarpCore(), tick).refusal(),
                "and on a route along the lane it does not cross by Warp");
        WarpFacts repaired = good().withRoute(WarpFacts.RouteFact.none());
        Step home = order(r, Intent.RETURN, repaired, tick);
        assertTrue(home.accepted(), () -> "a repaired core takes her home: " + home.refusal());
        assertEquals(VAEL, home.record().leg().orElseThrow().to());
        assertTrue(order(r, Intent.RESUME, repaired, tick).accepted());
    }

    @Test
    void anEmergencyWarpDoesNotFallBackToWarpOnTheGatedLane() {
        assertEquals(Refusal.NEEDS_TRANSWARP, order(chosen(Kind.NORMAL), Intent.EMERGENCY, good(), 2).refusal());
        WarpRecord charging = order(chosen(Kind.TRANSWARP), Intent.ARM, good(), 2).record();
        charging = machine.tick(charging, good(), 3).record();
        assertEquals(State.CHARGING, charging.state());
        Step step = order(charging, Intent.EMERGENCY, noTranswarpCore(), 4);
        assertEquals(Refusal.NEEDS_TRANSWARP, step.refusal());
        assertTrue(step.record().coreAtArm().isPresent(), "she is not switched to Warp");
        assertTrue(order(charging, Intent.EMERGENCY, good(), 4).accepted(), "with her core it is authorised");
    }

    @Test
    void aCoreLostWhileChargingStandsHerDown() {
        WarpRecord r = order(chosen(Kind.TRANSWARP), Intent.ARM, good(), 2).record();
        for (long tick = 3; tick < 7; tick++) {
            r = machine.tick(r, good(), tick).record();
        }
        assertEquals(State.CHARGING, r.state());
        WarpRecord down = machine.tick(r, noTranswarpCore(), 7).record();
        assertEquals(State.IDLE, down.state());
        assertEquals(Refusal.NO_DRIVE_CORE, down.refusal());
    }
}
