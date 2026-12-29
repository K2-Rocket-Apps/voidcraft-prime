package dev.voidcraft.domain.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.helm.AutopilotRelease;
import dev.voidcraft.model.helm.AutopilotStatus;
import dev.voidcraft.model.helm.AutopilotTarget;
import dev.voidcraft.model.helm.AutopilotView;
import dev.voidcraft.model.helm.ControlToken;
import dev.voidcraft.model.helm.HelmFaultCode;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.helm.HelmThrottle;
import dev.voidcraft.model.helm.InterceptAim;
import dev.voidcraft.model.helm.NavFix;
import dev.voidcraft.model.power.PowerDistribution;
import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The Helm session's throttle and autopilot (Issue #283, ADR-0077): who may set them, what the
 * autopilot flies, and every way it lets go of the stick.
 */
class HelmAutopilotTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final ActorKey PILOT = new ActorKey(7);
    private static final ActorKey INTRUDER = new ActorKey(8);
    private static final WorldPoint HERE = new WorldPoint(1000, 70, 2000);
    private static final AutopilotTarget CONTACT =
            new AutopilotTarget(new ObserverId(44L), new ContactToken(3L));

    private final ComponentRegistry registry = new ComponentRegistry(ThrusterTypes.catalog());
    private final PropulsionSystem propulsion = new PropulsionSystem(registry);
    private final ShipKey key = new ShipKey(1);
    private final ShipHandle ship = new ShipHandle(key, ShipEpoch.INITIAL);
    private final Stub state = new Stub(ship);
    private Optional<NavFix> believed = Optional.empty();
    private Optional<InterceptAim> intercept = Optional.empty();
    private final HelmSystem helm = new HelmSystem(propulsion, new PropulsionCommands(propulsion, registry),
            Optional.empty(), new AutopilotTargetFixes() {
                @Override
                public Optional<NavFix> fixOf(AutopilotTarget target, TickStamp now) {
                    return target.equals(CONTACT) ? believed : Optional.empty();
                }

                @Override
                public Optional<InterceptAim> interceptOf(ShipKey of, TickStamp now) {
                    return of.equals(key) ? intercept : Optional.empty();
                }
            });
    private final HelmCommands commands = new HelmCommands(helm);
    private TickStamp tick = new TickStamp(400);
    private long sequence;

    HelmAutopilotTest() {
        registry.addListener(propulsion);
        bind();
    }

    private void bind() {
        helm.bindActiveShips(state, state);
        propulsion.bindActiveShips(state, state);
    }

    private ControlToken grant(long lease) {
        return commands.grant(HelmCommandOrigin.SERVER, ship, PILOT, lease, tick).orElseThrow();
    }

    private HelmIntent key(ModelVector translation, boolean emergencyStop) {
        return new HelmIntent(translation, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.HOVER, emergencyStop);
    }

    private void press(ControlToken token, HelmIntent intent) {
        commands.submitIntent(HelmCommandOrigin.SERVER, ship, PILOT, token.id(), ++sequence, intent, tick)
                .orElseThrow();
    }

    private void order(ControlToken token, AutopilotOrder order, Optional<AutopilotTarget> target) {
        commands.orderAutopilot(HelmCommandOrigin.SERVER, ship, PILOT, token.id(), order, target, tick)
                .orElseThrow();
    }

    private AccelerationRequest solve() {
        tick = tick.next();
        bind();
        return helm.solveOne(ship, tick).orElseThrow();
    }

    @Test
    @DisplayName("a client origin can neither move the throttle nor order the autopilot")
    void clientOriginIsRefused() {
        ControlToken token = grant(1L);
        assertEquals(HelmFaultCode.UNAUTHORIZED_ORIGIN, commands.setThrottle(
                HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), new HelmThrottle(500), tick)
                .fault().orElseThrow().code());
        assertEquals(HelmFaultCode.UNAUTHORIZED_ORIGIN, commands.orderAutopilot(
                HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), AutopilotOrder.HOLD, Optional.empty(), tick)
                .fault().orElseThrow().code());
        assertEquals(HelmThrottle.FULL, helm.throttleOf(key));
        assertFalse(helm.autopilotOf(key).engaged());
    }

    @Test
    @DisplayName("only the holder of the live control token may move the throttle or order the autopilot")
    void onlyTheLeaseholder() {
        assertEquals(HelmFaultCode.NO_CONTROL_TOKEN, commands.setThrottle(
                HelmCommandOrigin.SERVER, ship, PILOT, 1L, new HelmThrottle(500), tick)
                .fault().orElseThrow().code());
        ControlToken token = grant(1L);
        assertEquals(HelmFaultCode.NOT_TOKEN_HOLDER, commands.setThrottle(
                HelmCommandOrigin.SERVER, ship, INTRUDER, token.id(), new HelmThrottle(500), tick)
                .fault().orElseThrow().code());
        assertEquals(HelmFaultCode.TOKEN_MISMATCH, commands.orderAutopilot(
                HelmCommandOrigin.SERVER, ship, PILOT, token.id() + 1, AutopilotOrder.HOLD, Optional.empty(), tick)
                .fault().orElseThrow().code());
        assertEquals(HelmFaultCode.NOT_TOKEN_HOLDER, commands.orderAutopilot(
                HelmCommandOrigin.SERVER, ship, INTRUDER, token.id(), AutopilotOrder.HOLD, Optional.empty(), tick)
                .fault().orElseThrow().code());
        assertEquals(HelmThrottle.FULL, helm.throttleOf(key));
        assertFalse(helm.autopilotOf(key).engaged());
        assertEquals(500, commands.setThrottle(
                HelmCommandOrigin.SERVER, ship, PILOT, token.id(), new HelmThrottle(500), tick)
                .orElseThrow().permille());
    }

    @Test
    @DisplayName("the throttle scales the stick on its way to the allocator, and survives a change of pilot")
    void throttleScalesTheDemand() {
        ControlToken token = grant(1L);
        press(token, key(new ModelVector(0, 0, 1), false));
        double full = solve().linearMetresPerSecondSquared().z();
        assertEquals(AssistGains.STANDARD.stickLinearMetresPerSecondSquared(), full, 1e-9);
        commands.setThrottle(HelmCommandOrigin.SERVER, ship, PILOT, token.id(), new HelmThrottle(100), tick)
                .orElseThrow();
        assertEquals(0.1 * full, solve().linearMetresPerSecondSquared().z(), 1e-9);
        // A lever stays where it was left: a relieving pilot finds it at ten per cent.
        grant(2L);
        assertEquals(new HelmThrottle(100), helm.throttleOf(key));
    }

    @Test
    @DisplayName("ADR-0098: engines below their balanced share scale the stick, as the throttle does; above it they"
            + " do not, and the share stays with the Helm across pilots")
    void enginesShareScalesTheStick() {
        ControlToken token = grant(1L);
        press(token, key(new ModelVector(0, 0, 1), false));
        double full = solve().linearMetresPerSecondSquared().z();
        commands.setPowerDistribution(HelmCommandOrigin.SERVER, ship, PILOT, token.id(),
                new PowerDistribution(2, 8, 2), tick).orElseThrow();
        assertEquals(0.5 * full, solve().linearMetresPerSecondSquared().z(), 1e-9, "two pips: half the stick");
        commands.setThrottle(HelmCommandOrigin.SERVER, ship, PILOT, token.id(), new HelmThrottle(500), tick)
                .orElseThrow();
        assertEquals(0.25 * full, solve().linearMetresPerSecondSquared().z(), 1e-9, "and half of half the lever");
        commands.setThrottle(HelmCommandOrigin.SERVER, ship, PILOT, token.id(), HelmThrottle.FULL, tick)
                .orElseThrow();
        commands.setPowerDistribution(HelmCommandOrigin.SERVER, ship, PILOT, token.id(),
                new PowerDistribution(8, 2, 2), tick).orElseThrow();
        assertEquals(full, solve().linearMetresPerSecondSquared().z(), 1e-9,
                "eight pips do not ask more of the stick: they rate the thrusters higher (PropulsionSystem)");
        assertEquals(HelmFaultCode.UNAUTHORIZED_ORIGIN, commands.setPowerDistribution(HelmCommandOrigin.CLIENT,
                ship, PILOT, token.id(), PowerDistribution.BALANCED, tick).fault().orElseThrow().code());
        assertEquals(HelmFaultCode.NOT_TOKEN_HOLDER, commands.setPowerDistribution(HelmCommandOrigin.SERVER,
                ship, INTRUDER, token.id(), PowerDistribution.BALANCED, tick).fault().orElseThrow().code());
        grant(2L);
        assertEquals(new PowerDistribution(8, 2, 2), helm.distributionOf(key), "a lever stays where it was left");
    }

    @Test
    @DisplayName("GO TO flies the same stick a pilot would toward the waypoint, with weight support armed")
    void goToMovesTheStick() {
        ControlToken token = grant(1L);
        order(token, AutopilotOrder.goTo(new WorldPoint(1000, 70, 2060)), Optional.empty());
        AccelerationRequest demand = solve();
        HelmIntent flown = helm.intentOf(key);
        assertTrue(flown.translation().z() > 0.0, "forward toward a waypoint dead ahead: " + flown);
        assertTrue(flown.assists().hover(), "weight carried");
        assertEquals(0.0, flown.translation().x(), 1e-9);
        assertTrue(demand.linearMetresPerSecondSquared().z() > 0.0, "and the controller made a demand of it");
        AutopilotView view = helm.autopilotOf(key);
        assertEquals(AutopilotMode.GOTO, view.mode());
        assertEquals(AutopilotStatus.EN_ROUTE, view.status());
        assertEquals(60.0, view.distanceMetres().orElseThrow(), 1e-9);
        assertEquals(0.0, view.bearingDegrees().orElseThrow(), 1e-9);
        assertEquals(new WorldPoint(1000, 70, 2060), view.destination().orElseThrow());
    }

    @Test
    @DisplayName("a manual maneuver takes the stick back, and the release says so")
    void manualKeyDisengages() {
        ControlToken token = grant(1L);
        order(token, AutopilotOrder.goTo(new WorldPoint(1000, 70, 2060)), Optional.empty());
        solve();
        press(token, key(new ModelVector(1, 0, 0), false));
        AutopilotView view = helm.autopilotOf(key);
        assertFalse(view.engaged());
        assertEquals(Optional.of(AutopilotRelease.MANUAL_INPUT), view.lastRelease());
        solve();
        assertEquals(new ModelVector(1, 0, 0), helm.intentOf(key).translation(), "the pilot's own key is flown");
    }

    @Test
    @DisplayName("All Stop and Emergency Stop each disengage it, named apart")
    void allStopAndEmergencyStopDisengage() {
        ControlToken token = grant(1L);
        order(token, AutopilotOrder.HOLD, Optional.empty());
        solve();
        press(token, key(ModelVector.ZERO, false));
        assertEquals(Optional.of(AutopilotRelease.ALL_STOP), helm.autopilotOf(key).lastRelease());
        order(token, AutopilotOrder.HOLD, Optional.empty());
        solve();
        assertTrue(helm.autopilotOf(key).engaged());
        press(token, key(ModelVector.ZERO, true));
        assertEquals(Optional.of(AutopilotRelease.EMERGENCY_STOP), helm.autopilotOf(key).lastRelease());
        assertTrue(helm.intentOf(key).emergencyStop(), "and the stop itself is flown");
    }

    @Test
    @DisplayName("the lease ending releases it, and a hull that was flying holds station")
    void controlLostReleases() {
        ControlToken token = grant(1L);
        order(token, AutopilotOrder.goTo(new WorldPoint(1100, 80, 2000)), Optional.empty());
        solve();
        commands.revoke(HelmCommandOrigin.SERVER, ship, tick).orElseThrow();
        assertEquals(Optional.of(AutopilotRelease.CONTROL_LOST), helm.autopilotOf(key).lastRelease());
        assertEquals(HelmIntent.HOLD, helm.intentOf(key), "held, not dropped");
    }

    @Test
    @DisplayName("OFF hands back a centred stick with her weight carried; OFF when off is not a refusal")
    void offCentresTheStick() {
        ControlToken token = grant(1L);
        order(token, AutopilotOrder.OFF, Optional.empty());
        assertTrue(helm.autopilotOf(key).lastRelease().isEmpty(), "nothing to release");
        order(token, AutopilotOrder.goTo(new WorldPoint(1100, 80, 2000)), Optional.empty());
        solve();
        order(token, AutopilotOrder.OFF, Optional.empty());
        assertEquals(Optional.of(AutopilotRelease.COMMANDED_OFF), helm.autopilotOf(key).lastRelease());
        HelmIntent centred = helm.intentOf(key);
        assertEquals(ModelVector.ZERO, centred.translation());
        assertEquals(ModelVector.ZERO, centred.rotation());
        assertTrue(centred.assists().hover());
    }

    @Test
    @DisplayName("HOLD holds where she was when it engaged, not where she drifts to")
    void holdLatchesThePoint() {
        ControlToken token = grant(1L);
        order(token, AutopilotOrder.HOLD, Optional.empty());
        solve();
        assertEquals(HERE, helm.autopilotOf(key).destination().orElseThrow());
        state.at = new WorldPoint(1010, 70, 2000);
        solve();
        assertEquals(HERE, helm.autopilotOf(key).destination().orElseThrow());
        assertTrue(helm.intentOf(key).translation().x() < 0.0, "pushed back toward it: " + helm.intentOf(key));
        assertEquals(AutopilotStatus.HOLDING, helm.autopilotOf(key).status());
    }

    @Test
    @DisplayName("APPROACH stands off from the believed target, faces it, and holds when it is lost")
    void approachAndLose() {
        ControlToken token = grant(1L);
        assertEquals(HelmFaultCode.INVALID_INTENT, commands.orderAutopilot(HelmCommandOrigin.SERVER, ship, PILOT,
                token.id(), AutopilotOrder.approach(60), Optional.empty(), tick).fault().orElseThrow().code(),
                "an approach names what it approaches");
        believed = Optional.of(new NavFix(new WorldPoint(1000, 70, 2300), WorldVector.ZERO));
        order(token, AutopilotOrder.approach(60), Optional.of(CONTACT));
        solve();
        AutopilotView view = helm.autopilotOf(key);
        assertEquals(new WorldPoint(1000, 70, 2240), view.destination().orElseThrow(), "sixty metres short");
        assertEquals(AutopilotStatus.EN_ROUTE, view.status());
        believed = Optional.empty();
        solve();
        assertEquals(AutopilotStatus.TARGET_LOST, helm.autopilotOf(key).status());
        assertEquals(HERE, helm.autopilotOf(key).destination().orElseThrow(), "holding where she lost it");
    }

    @Test
    @DisplayName("FOLLOW matches the believed velocity and faces the target")
    void followFacesTheTarget() {
        ControlToken token = grant(1L);
        // Off her port beam (ship +X is port, and the frame is unrotated), moving away at 5 m/s.
        believed = Optional.of(new NavFix(new WorldPoint(1300, 70, 2000), new WorldVector(5, 0, 0)));
        order(token, AutopilotOrder.follow(50), Optional.of(CONTACT));
        solve();
        HelmIntent flown = helm.intentOf(key);
        assertTrue(flown.translation().x() > 0.0, "closing to port: " + flown);
        assertTrue(flown.rotation().y() > 0.0, "and turning her bow to port, onto it: " + flown);
        assertEquals(new WorldPoint(1250, 70, 2000), helm.autopilotOf(key).destination().orElseThrow());
    }

    @Test
    @DisplayName("FOLLOW at an aspect holds the target off her bow rather than facing it (ADR-0087)")
    void followAtAnAspectPresentsABroadside() {
        ControlToken token = grant(1L);
        // Off her port beam already: a broadside to port asks for no turn at all.
        believed = Optional.of(new NavFix(new WorldPoint(1300, 70, 2000), WorldVector.ZERO));
        order(token, AutopilotOrder.follow(50, 90.0), Optional.of(CONTACT));
        solve();
        HelmIntent broadside = helm.intentOf(key);
        assertTrue(broadside.translation().x() > 0.0, "still closing to port: " + broadside);
        assertEquals(0.0, broadside.rotation().y(), 1e-9, "and holding her heading, the target abeam: " + broadside);
        // Dead ahead instead, and the same order turns her bow away to starboard to put it on her port beam.
        believed = Optional.of(new NavFix(new WorldPoint(1000, 70, 2300), WorldVector.ZERO));
        order(token, AutopilotOrder.follow(50, 90.0), Optional.of(CONTACT));
        solve();
        assertTrue(helm.intentOf(key).rotation().y() < 0.0, "turning to starboard: " + helm.intentOf(key));
    }

    @Test
    @DisplayName("ADR-0181 review: a slipped crossing resumes under whoever holds the Helm now (the course keeper's"
            + " handover changes the token), and not at all while nobody holds it")
    void aSlippedCrossingResumesUnderTheLiveToken() {
        ControlToken first = grant(1L);
        intercept = Optional.of(new InterceptAim(new WorldPoint(1000, 70, 2600), 100.0));
        order(first, AutopilotOrder.INTERCEPT, Optional.empty());
        solve();
        commands.revoke(HelmCommandOrigin.SERVER, ship, tick).orElseThrow();
        assertEquals(Optional.of(AutopilotRelease.CONTROL_LOST), helm.autopilotOf(key).lastRelease());
        assertFalse(helm.resumeIntercept(key, first.id(), tick), "nobody holds her Helm: nothing to fly it under");
        ControlToken keeper = grant(2L);
        assertTrue(helm.resumeIntercept(key, first.id(), tick), "the keeper's new lease flies it on");
        solve();
        assertEquals(AutopilotMode.INTERCEPT, helm.autopilotOf(key).mode());
        assertEquals(AutopilotStatus.EN_ROUTE, helm.autopilotOf(key).status());
        press(keeper, key(new ModelVector(0, 0, 1), false));
        solve();
        assertFalse(helm.resumeIntercept(key, keeper.id(), tick), "a pilot who took the stick keeps it");
    }

    /** One ship, always active, at a position the test moves. */
    @Test
    @DisplayName("ADR-0181: INTERCEPT flies the planet runtime's aim at its cruise, holds with no aim, and a manual key"
            + " or the end of the entry lets go; a resume re-engages only when the entry was not let go of")
    void interceptFliesTheSolvedAimAndLetsGo() {
        ControlToken token = grant(1L);
        intercept = Optional.of(new InterceptAim(new WorldPoint(1000, 70, 2600), 100.0));
        order(token, AutopilotOrder.INTERCEPT, Optional.empty());
        solve();
        AutopilotView view = helm.autopilotOf(key);
        assertEquals(AutopilotMode.INTERCEPT, view.mode());
        assertEquals(AutopilotStatus.EN_ROUTE, view.status());
        assertEquals(new WorldPoint(1000, 70, 2600), view.destination().orElseThrow());
        assertTrue(helm.intentOf(key).translation().z() > 0.0, "forward toward an aim dead ahead");

        intercept = Optional.empty();
        solve();
        assertEquals(AutopilotStatus.TARGET_LOST, helm.autopilotOf(key).status(), "no solution: she holds");

        assertTrue(helm.releaseIntercept(key, tick));
        assertFalse(helm.autopilotOf(key).engaged());
        assertFalse(helm.releaseIntercept(key, tick), "nothing left to release");
        assertFalse(helm.resumeIntercept(key, token.id(), tick), "an entry the runtime ended is not taken up again");
        order(token, AutopilotOrder.INTERCEPT, Optional.empty());
        assertEquals(AutopilotMode.INTERCEPT, helm.autopilotOf(key).mode());

        press(token, key(new ModelVector(0, 0, 1), false));
        solve();
        assertFalse(helm.autopilotOf(key).engaged(), "the stick takes it back");
        assertEquals(Optional.of(AutopilotRelease.MANUAL_INPUT), helm.autopilotOf(key).lastRelease());
        order(token, AutopilotOrder.goTo(new WorldPoint(1000, 70, 2060)), Optional.empty());
        assertFalse(helm.releaseIntercept(key, tick), "another mode is left alone");
        assertEquals(AutopilotMode.GOTO, helm.autopilotOf(key).mode());
    }

    private static final class Stub implements ShipStatePort, ShipDirectory {
        private final ShipHandle ship;
        WorldPoint at = HERE;

        private Stub(ShipHandle ship) {
            this.ship = ship;
        }

        private ShipFrame frame() {
            return new ShipFrame(OVERWORLD, new ModelPoint(8, 8, 8), at, Rotation.IDENTITY, 1.0);
        }

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle handle) {
            return ShipResult.of(frame());
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle handle) {
            return ShipResult.of(new ShipKinematics(ship, frame(),
                    new MassProperties(1000.0, new ModelPoint(8.5, 8.5, 8.5)),
                    new InertiaTensor(1000, 0, 0, 0, 1000, 0, 0, 0, 1000),
                    WorldVector.ZERO, WorldVector.ZERO, new TickStamp(99), 5L));
        }

        @Override
        public ShipResult<ShipHandle> resolve(ShipKey key) {
            return key.equals(ship.ship())
                    ? ShipResult.of(ship)
                    : ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN));
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey key) {
            return ShipResult.of(ShipLifecycleState.ACTIVE);
        }

        @Override
        public Set<ShipHandle> activeShips() {
            return Set.of(ship);
        }
    }
}
